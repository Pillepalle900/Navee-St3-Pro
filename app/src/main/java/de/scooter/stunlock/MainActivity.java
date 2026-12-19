package de.scooter.stunlock;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import de.scooter.stunlock.firmware.FirmwareContainer;
import de.scooter.stunlock.firmware.Patch;
import de.scooter.stunlock.firmware.PatchCatalog;

/**
 * Firmware builder: load a stock firmware (.bin), see exactly which
 * reverse-engineered, signature-verified patches apply to it, build a
 * patched copy with recomputed checksums, and either save it or hand it off
 * to the (experimental) BLE flasher.
 */
public final class MainActivity extends Activity {

    private static final int REQ_OPEN_FILE = 1;
    private static final int REQ_SAVE_FILE = 2;

    private TextView firmwareInfoText;
    private LinearLayout patchesContainer;
    private Button btnSavePatched;
    private Button btnFlashBle;

    private byte[] loadedBytes;
    private FirmwareContainer firmware;
    private String suggestedFileName = "firmware_patched.bin";
    private final Set<String> selectedPatchIds = new HashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        firmwareInfoText = findViewById(R.id.firmwareInfoText);
        patchesContainer = findViewById(R.id.patchesContainer);
        btnSavePatched = findViewById(R.id.btnSavePatched);
        btnFlashBle = findViewById(R.id.btnFlashBle);

        findViewById(R.id.btnOpenFile).setOnClickListener(v -> openFilePicker());
        findViewById(R.id.btnLoadStockController).setOnClickListener(
                v -> loadFromAsset("firmware/controller_stock_V0020.bin", "controller_V0020_patched.bin"));
        findViewById(R.id.btnLoadStockDashboard).setOnClickListener(
                v -> loadFromAsset("firmware/dashboard_stock_00030001.bin", "dashboard_00030001_patched.bin"));
        btnSavePatched.setOnClickListener(v -> buildAndSave());
        btnFlashBle.setOnClickListener(v -> buildAndFlash());
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_OPEN_FILE);
    }

    private void loadFromAsset(String assetPath, String suggestedName) {
        try (InputStream in = getAssets().open(assetPath)) {
            byte[] data = readAll(in);
            suggestedFileName = suggestedName;
            onFirmwareLoaded(data);
        } catch (IOException e) {
            Toast.makeText(this, "Konnte Asset nicht laden: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        if (requestCode == REQ_OPEN_FILE) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                byte[] bytes = readAll(in);
                suggestedFileName = queryDisplayName(uri, "firmware_patched.bin");
                onFirmwareLoaded(bytes);
            } catch (Exception e) {
                Toast.makeText(this, "Datei konnte nicht gelesen werden: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_SAVE_FILE) {
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                byte[] patched = buildPatchedBytes();
                out.write(patched);
                Toast.makeText(this, "Gespeichert.", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Speichern fehlgeschlagen: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    private String queryDisplayName(Uri uri, String fallback) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = c.getString(idx);
                    if (name != null && !name.isEmpty()) {
                        return name.endsWith(".bin") ? "patched_" + name : name + "_patched.bin";
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private void onFirmwareLoaded(byte[] bytes) {
        this.loadedBytes = bytes;
        try {
            this.firmware = FirmwareContainer.parse(bytes);
        } catch (Exception e) {
            firmwareInfoText.setText("Konnte Datei nicht als Navee-Firmware erkennen:\n" + e.getMessage());
            patchesContainer.removeAllViews();
            btnSavePatched.setEnabled(false);
            btnFlashBle.setEnabled(false);
            this.firmware = null;
            return;
        }
        renderFirmwareInfo();
        renderPatchList();
        btnSavePatched.setEnabled(firmware.kind != FirmwareContainer.Kind.UNKNOWN);
        btnFlashBle.setEnabled(firmware.kind != FirmwareContainer.Kind.UNKNOWN);
    }

    private void renderFirmwareInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append("Datei: ").append(loadedBytes.length).append(" Bytes\n");
        sb.append("Modell: ").append(firmware.model).append("  (Typ 0x")
                .append(Integer.toHexString(firmware.componentId)).append(")\n");
        sb.append("Erkannt als: ").append(kindLabel(firmware.kind)).append("\n");
        sb.append("Version: ").append(firmware.version).append("\n");
        if (firmware.kind == FirmwareContainer.Kind.CONTROLLER_T2324) {
            sb.append("HW-Teilenummer: ").append(firmware.hwPartNumber()).append("\n");
        }
        boolean checksumOk = false;
        try {
            checksumOk = firmware.verifyChecksums();
        } catch (Exception ignored) {
        }
        sb.append("Checksumme: ").append(checksumOk ? "gültig ✓" : "ungültig / nicht prüfbar ✗");
        firmwareInfoText.setText(sb.toString());
    }

    private String kindLabel(FirmwareContainer.Kind kind) {
        switch (kind) {
            case CONTROLLER_T2324:
                return "Controller / ESC (T2324)";
            case DASHBOARD_T2202:
                return "Dashboard (T2202)";
            default:
                return "unbekannt – es werden keine Patches angeboten";
        }
    }

    private void renderPatchList() {
        patchesContainer.removeAllViews();
        selectedPatchIds.clear();
        List<Patch> patches = PatchCatalog.forKind(firmware.kind);
        if (patches.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(getString(R.string.patches_none));
            patchesContainer.addView(tv);
            return;
        }
        for (Patch p : patches) {
            boolean available = p.isAvailable(loadedBytes);
            boolean already = p.isAlreadyApplied(loadedBytes);

            CheckBox cb = new CheckBox(this);
            cb.setText(p.title());
            cb.setEnabled(available && !already);
            cb.setChecked(already);
            if (already) {
                cb.setText(p.title() + "  (bereits angewendet)");
            } else if (!available) {
                cb.setText(p.title() + "  (nicht möglich – Signatur passt nicht zu dieser Datei)");
            }
            String id = p.id();
            cb.setOnCheckedChangeListener((btn, checked) -> {
                if (checked) selectedPatchIds.add(id);
                else selectedPatchIds.remove(id);
            });
            patchesContainer.addView(cb);

            TextView desc = new TextView(this);
            desc.setText(p.description());
            desc.setTextSize(12);
            desc.setPadding(dp(32), 0, dp(8), dp(12));
            patchesContainer.addView(desc);
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private byte[] buildPatchedBytes() {
        byte[] data = loadedBytes.clone();
        for (Patch p : PatchCatalog.forKind(firmware.kind)) {
            if (selectedPatchIds.contains(p.id()) && p.isAvailable(data)) {
                p.apply(data);
            }
        }
        FirmwareContainer result = FirmwareContainer.parse(data);
        result.recomputeChecksums();
        return result.toBytes();
    }

    private void buildAndSave() {
        if (firmware == null) return;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/octet-stream");
        intent.putExtra(Intent.EXTRA_TITLE, suggestedFileName);
        startActivityForResult(intent, REQ_SAVE_FILE);
    }

    private void buildAndFlash() {
        if (firmware == null) return;
        try {
            byte[] patched = buildPatchedBytes();
            File tmp = new File(getCacheDir(), "flash_payload.bin");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(patched);
            }
            Intent intent = new Intent(this, BleFlashActivity.class);
            intent.putExtra(BleFlashActivity.EXTRA_FIRMWARE_PATH, tmp.getAbsolutePath());
            intent.putExtra(BleFlashActivity.EXTRA_FIRMWARE_KIND, firmware.kind.name());
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Konnte Firmware nicht vorbereiten: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
