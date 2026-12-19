package de.scooter.stunlock.firmware.patches;

import de.scooter.stunlock.firmware.FirmwareContainer;
import de.scooter.stunlock.firmware.Patch;

/**
 * Dashboard (T2202) patch: "Hidden settings menu for every region".
 *
 * Reverse-engineered and verified by disassembling
 * firmware/dashboard_stock_00030001.bin (Realtek RTL8762C, ARM Cortex-M4F /
 * Thumb-2) with Capstone.
 *
 * Stock firmware already has a hidden settings menu, entered by a physical
 * gesture on the scooter itself (6 short power-button presses while the
 * throttle is pulled above a fixed threshold, with the scooter unlocked;
 * confirmed in the main button-click handler at file offset 0xc5be). That
 * menu's actual save routine, however, bails out unless the dashboard's own
 * region/product-type fields say "US" or a specific CN/RU variant:
 *
 *   file 0x13d4e  cmp r0, #6         ; country_code == US?
 *   file 0x13d50  beq #0x13d5a
 *   file 0x13d56  cmp r0, #7         ; country_code == CN/RU?
 *   file 0x13d58  bne #0x13d72       ; else: bail out                 [GATE 1]
 *   file 0x13d5a  cmp r4, #4 / #5 / #6   ; product_type in {4,5,6}?
 *   file 0x13d64  bne #0x13d72       ; else: bail out                 [GATE 2]
 *   file 0x13d66  ... actually write the setting
 *
 * Both 2-byte conditional branches ("bne #0x13d72", Thumb16 encoding 1101
 * 0001 iiiiiiii) are replaced with a 2-byte NOP (0xBF00), so the function
 * always falls through to writing the setting regardless of the dashboard's
 * region or product-type fields. The gesture itself, the settings menu's UI
 * logic and every other region-specific behaviour are left untouched.
 */
public final class DashboardMenuUnlockPatch implements Patch {

    private static final int[] SITE_OFFSETS = {0x13d58, 0x13d64};
    private static final byte[][] ORIGINAL = {
            {0x0b, (byte) 0xd1},
            {0x05, (byte) 0xd1},
    };
    private static final byte[] NOP = {0x00, (byte) 0xbf};

    // Full function body from entry to the first bail-out, used as the
    // exact-match signature.
    private static final int CTX_START = 0x13d24;
    private static final byte[] CTX = hex(
            "70b50c46054603460a4679a14ff00450e6f73cd80320f9f7cdfc2046fcf7d8fb"
                    + "f6f7dcff0446f6f7dcff062803d0f6f7d8ff07280bd1042c03d0052c01d0062c05d1");

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    @Override
    public String id() {
        return "dashboard_menu_unlock";
    }

    @Override
    public String title() {
        return "Unlock hidden settings menu for every region";
    }

    @Override
    public String description() {
        return "Removes the US/CN-only region and product-type gate on the dashboard's "
                + "existing hidden settings menu (entered on the scooter itself: 6 short "
                + "power-button presses while holding the throttle, unlocked). After this "
                + "patch the same physical gesture also works on EU/DE dashboards. The "
                + "gesture itself and the menu's behaviour are unchanged - only the region "
                + "check that used to refuse to save is removed.";
    }

    @Override
    public FirmwareContainer.Kind targetKind() {
        return FirmwareContainer.Kind.DASHBOARD_T2202;
    }

    private boolean contextMatches(byte[] data) {
        if (CTX_START + CTX.length > data.length) return false;
        for (int i = 0; i < CTX.length; i++) {
            if (data[CTX_START + i] != CTX[i]) return false;
        }
        return true;
    }

    @Override
    public boolean isAvailable(byte[] data) {
        return contextMatches(data);
    }

    @Override
    public boolean isAlreadyApplied(byte[] data) {
        for (int i = 0; i < SITE_OFFSETS.length; i++) {
            int off = SITE_OFFSETS[i];
            if (off + 2 > data.length) return false;
            if (data[off] != NOP[0] || data[off + 1] != NOP[1]) return false;
        }
        return true;
    }

    @Override
    public void apply(byte[] data) {
        if (!isAvailable(data)) {
            throw new IllegalStateException(
                    "dashboard_menu_unlock: verified byte signature not found - refusing to patch "
                            + "(this firmware build differs from the analyzed 00030001 image)");
        }
        for (int i = 0; i < SITE_OFFSETS.length; i++) {
            int off = SITE_OFFSETS[i];
            data[off] = NOP[0];
            data[off + 1] = NOP[1];
        }
    }
}
