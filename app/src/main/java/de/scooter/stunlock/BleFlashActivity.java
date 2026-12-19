package de.scooter.stunlock;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import de.scooter.stunlock.ble.FlashStage;
import de.scooter.stunlock.ble.NaveeDfuSession;

/**
 * Experimental BLE flasher. See {@link NaveeDfuSession} for exactly which
 * parts of the protocol are byte-exact ports vs. best-effort reconstruction.
 * A failure here is always safe: it just means nothing got flashed.
 */
public final class BleFlashActivity extends Activity {

    public static final String EXTRA_FIRMWARE_PATH = "firmware_path";
    public static final String EXTRA_FIRMWARE_KIND = "firmware_kind";

    private static final int REQ_PERMISSIONS = 10;

    private final Map<String, BluetoothDevice> devicesByKey = new LinkedHashMap<>();
    private ArrayAdapter<String> adapter;
    private ListView deviceList;
    private Button btnScan;
    private Button btnConnectFlash;
    private Button btnAbort;
    private ProgressBar progressBar;
    private TextView logText;

    private BluetoothLeScanner scanner;
    private boolean scanning;
    private BluetoothDevice selectedDevice;
    private NaveeDfuSession session;
    private byte[] firmwareBytes;

    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ble_flash);

        deviceList = findViewById(R.id.deviceList);
        btnScan = findViewById(R.id.btnScan);
        btnConnectFlash = findViewById(R.id.btnConnectFlash);
        btnAbort = findViewById(R.id.btnAbort);
        progressBar = findViewById(R.id.progressBar);
        logText = findViewById(R.id.logText);

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice,
                new ArrayList<>());
        deviceList.setAdapter(adapter);
        deviceList.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        deviceList.setOnItemClickListener((parent, view, position, id) -> {
            String key = (String) parent.getItemAtPosition(position);
            selectedDevice = devicesByKey.get(key);
            btnConnectFlash.setEnabled(selectedDevice != null);
        });

        btnScan.setOnClickListener(v -> toggleScan());
        btnConnectFlash.setOnClickListener(v -> startFlash());
        btnAbort.setOnClickListener(v -> abortFlash());

        try {
            String path = getIntent().getStringExtra(EXTRA_FIRMWARE_PATH);
            firmwareBytes = readFile(new File(path));
            log("Firmware geladen: " + firmwareBytes.length + " Bytes ("
                    + getIntent().getStringExtra(EXTRA_FIRMWARE_KIND) + ")");
        } catch (Exception e) {
            log("Firmware konnte nicht geladen werden: " + e.getMessage());
            btnConnectFlash.setEnabled(false);
        }
    }

    private static byte[] readFile(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) != -1) off += n;
            return buf;
        }
    }

    private String[] requiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean hasPermissions() {
        for (String p : requiredPermissions()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    private void toggleScan() {
        if (!hasPermissions()) {
            requestPermissions(requiredPermissions(), REQ_PERMISSIONS);
            return;
        }
        if (scanning) {
            stopScan();
        } else {
            startScan();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS && hasPermissions()) {
            startScan();
        } else {
            Toast.makeText(this, "Bluetooth-Berechtigung wird für Scan/Verbindung benötigt.", Toast.LENGTH_LONG).show();
        }
    }

    private void startScan() {
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter adapterBt = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapterBt == null || !adapterBt.isEnabled()) {
            Toast.makeText(this, "Bluetooth ist aus.", Toast.LENGTH_LONG).show();
            return;
        }
        scanner = adapterBt.getBluetoothLeScanner();
        if (scanner == null) return;
        devicesByKey.clear();
        adapter.clear();
        try {
            scanner.startScan(scanCallback);
            scanning = true;
            btnScan.setText(R.string.btn_stop_scan);
            log("Scanne nach BLE-Geräten …");
        } catch (SecurityException e) {
            log("Scan-Berechtigung fehlt.");
        }
    }

    private void stopScan() {
        if (scanner != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (SecurityException ignored) {
            }
        }
        scanning = false;
        btnScan.setText(R.string.btn_scan);
        if (devicesByKey.isEmpty()) {
            Toast.makeText(this, R.string.no_devices_found, Toast.LENGTH_LONG).show();
        }
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice device = result.getDevice();
            String name;
            try {
                name = device.getName();
            } catch (SecurityException e) {
                name = null;
            }
            if (name == null) name = "(unbenannt)";
            String key = name + "  " + device.getAddress() + "   RSSI " + result.getRssi();
            if (!devicesByKey.containsKey(key)) {
                devicesByKey.put(key, device);
                main.post(() -> adapter.add(key));
            }
        }
    };

    private void startFlash() {
        if (selectedDevice == null || firmwareBytes == null) return;
        if (!hasPermissions()) {
            requestPermissions(requiredPermissions(), REQ_PERMISSIONS);
            return;
        }
        stopScan();
        btnConnectFlash.setEnabled(false);
        btnAbort.setEnabled(true);
        progressBar.setProgress(0);
        log("Verbinde mit " + safeDeviceLabel(selectedDevice) + " …");

        session = new NaveeDfuSession(this, selectedDevice, firmwareBytes, new NaveeDfuSession.Listener() {
            @Override
            public void onStage(FlashStage stage) {
                log("Status: " + stage);
            }

            @Override
            public void onProgress(int sentBlocks, int totalBlocks) {
                if (totalBlocks > 0) {
                    progressBar.setProgress((int) (100.0 * sentBlocks / totalBlocks));
                }
            }

            @Override
            public void onError(FlashStage stage, String message) {
                log("FEHLER (" + stage + "): " + message);
                log("Die Firmware-Datei wurde unter diesem Pfad trotzdem gespeichert; sie kann mit "
                        + "jedem kompatiblen Flash-Tool genutzt werden.");
                btnConnectFlash.setEnabled(true);
                btnAbort.setEnabled(false);
            }

            @Override
            public void onSuccess() {
                log("Fertig: Firmware wurde vollständig übertragen.");
                progressBar.setProgress(100);
                btnConnectFlash.setEnabled(true);
                btnAbort.setEnabled(false);
            }
        });
        session.start();
    }

    private void abortFlash() {
        if (session != null) session.abort();
        btnConnectFlash.setEnabled(true);
        btnAbort.setEnabled(false);
        log("Abgebrochen.");
    }

    private String safeDeviceLabel(BluetoothDevice device) {
        try {
            return device.getName() + " (" + device.getAddress() + ")";
        } catch (SecurityException e) {
            return device.getAddress();
        }
    }

    private void log(String line) {
        main.post(() -> logText.append(line + "\n"));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (session != null) session.abort();
        stopScan();
    }
}
