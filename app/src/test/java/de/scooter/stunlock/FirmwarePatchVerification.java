package de.scooter.stunlock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import de.scooter.stunlock.firmware.FirmwareContainer;
import de.scooter.stunlock.firmware.Patch;
import de.scooter.stunlock.firmware.PatchCatalog;

/**
 * Plain, dependency-free verification program (no JUnit / no Android) that
 * exercises the firmware patch engine against the real stock firmware images
 * shipped in firmware/. Run with:
 *   javac -d out de/scooter/stunlock/firmware/**.java de/scooter/stunlock/FirmwarePatchVerification.java
 *   java -cp out de.scooter.stunlock.FirmwarePatchVerification <repoRoot>
 * Exits 0 and prints "ALL CHECKS PASSED" iff every assertion holds.
 */
public final class FirmwarePatchVerification {

    private static int failures = 0;

    public static void main(String[] args) throws IOException {
        Path repoRoot = args.length > 0 ? Paths.get(args[0]) : Paths.get(".");
        Path controllerPath = repoRoot.resolve("firmware/controller_stock_V0020.bin");
        Path dashboardPath = repoRoot.resolve("firmware/dashboard_stock_00030001.bin");

        checkController(Files.readAllBytes(controllerPath));
        checkDashboard(Files.readAllBytes(dashboardPath));
        checkCrcAlgorithmKnownVector();

        if (failures == 0) {
            System.out.println("ALL CHECKS PASSED");
        } else {
            System.out.println(failures + " CHECK(S) FAILED");
            System.exit(1);
        }
    }

    private static void checkController(byte[] stock) {
        System.out.println("== controller_stock_V0020.bin (" + stock.length + " bytes) ==");
        FirmwareContainer fw = FirmwareContainer.parse(stock);
        expect("kind == CONTROLLER_T2324", fw.kind == FirmwareContainer.Kind.CONTROLLER_T2324);
        expect("model == T2324", "T2324".equals(fw.model));
        expect("version == 00201010", "00201010".equals(fw.version));
        expect("hwPartNumber == SZMC-ES-ZM-02831", "SZMC-ES-ZM-02831".equals(fw.hwPartNumber()));
        expect("stock checksums verify", fw.verifyChecksums());

        List<Patch> patches = PatchCatalog.forKind(FirmwareContainer.Kind.CONTROLLER_T2324);
        expect("has at least one controller patch", !patches.isEmpty());
        for (Patch p : patches) {
            byte[] data = fw.toBytes();
            expect(p.id() + ": available on stock image", p.isAvailable(data));
            expect(p.id() + ": not already applied on stock image", !p.isAlreadyApplied(data));

            p.apply(data);
            expect(p.id() + ": already applied after apply()", p.isAlreadyApplied(data));
            expect(p.id() + ": no longer available after apply()", !p.isAvailable(data));

            FirmwareContainer patched = FirmwareContainer.parse(data);
            expect(p.id() + ": checksum now stale (must be recomputed)", !patched.verifyChecksums());
            patched.recomputeChecksums();
            expect(p.id() + ": checksum valid after recompute", patched.verifyChecksums());

            // Re-parsing from the recomputed bytes must show the same state.
            FirmwareContainer reparsed = FirmwareContainer.parse(patched.toBytes());
            expect(p.id() + ": still applied after round-trip", p.isAlreadyApplied(reparsed.bytes));
            expect(p.id() + ": header/model unaffected by patch", "T2324".equals(reparsed.model));

            // Applying a second time must refuse (defensive double-check).
            boolean threw = false;
            try {
                p.apply(reparsed.bytes);
            } catch (IllegalStateException e) {
                threw = true;
            }
            expect(p.id() + ": re-apply on already-patched bytes throws", threw);
        }

        // Applying every controller patch together, then re-checking the file is
        // still a structurally valid container of the same length.
        byte[] all = stock.clone();
        for (Patch p : patches) {
            p.apply(all);
        }
        FirmwareContainer allPatched = FirmwareContainer.parse(all);
        allPatched.recomputeChecksums();
        expect("combined patch: checksum valid", allPatched.verifyChecksums());
        expect("combined patch: same length as stock", allPatched.bytes.length == stock.length);
    }

    private static void checkDashboard(byte[] stock) {
        System.out.println("== dashboard_stock_00030001.bin (" + stock.length + " bytes) ==");
        FirmwareContainer fw = FirmwareContainer.parse(stock);
        expect("kind == DASHBOARD_T2202", fw.kind == FirmwareContainer.Kind.DASHBOARD_T2202);
        expect("model == T2202", "T2202".equals(fw.model));
        expect("version == 00030001", "00030001".equals(fw.version));
        expect("stock checksum verifies", fw.verifyChecksums());

        List<Patch> patches = PatchCatalog.forKind(FirmwareContainer.Kind.DASHBOARD_T2202);
        expect("has at least one dashboard patch", !patches.isEmpty());
        for (Patch p : patches) {
            byte[] data = fw.toBytes();
            expect(p.id() + ": available on stock image", p.isAvailable(data));
            expect(p.id() + ": not already applied on stock image", !p.isAlreadyApplied(data));

            p.apply(data);
            expect(p.id() + ": already applied after apply()", p.isAlreadyApplied(data));

            FirmwareContainer patched = FirmwareContainer.parse(data);
            expect(p.id() + ": checksum now stale (must be recomputed)", !patched.verifyChecksums());
            patched.recomputeChecksums();
            expect(p.id() + ": checksum valid after recompute", patched.verifyChecksums());
            expect(p.id() + ": same length as stock", patched.bytes.length == stock.length);
        }
    }

    private static void checkCrcAlgorithmKnownVector() {
        // "123456789" -> CRC16/XMODEM (poly 0x1021, init 0x0000) == 0x31C3, a
        // standard published test vector for this exact variant.
        byte[] ascii = "123456789".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        int crc = de.scooter.stunlock.firmware.Crc16Xmodem.compute(ascii);
        expect("CRC16/XMODEM(\"123456789\") == 0x31C3", crc == 0x31C3);
    }

    private static void expect(String label, boolean condition) {
        if (condition) {
            System.out.println("  [ok] " + label);
        } else {
            System.out.println("  [FAIL] " + label);
            failures++;
        }
    }
}
