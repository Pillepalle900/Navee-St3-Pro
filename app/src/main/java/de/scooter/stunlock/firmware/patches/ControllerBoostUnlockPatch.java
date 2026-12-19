package de.scooter.stunlock.firmware.patches;

import de.scooter.stunlock.firmware.FirmwareContainer;
import de.scooter.stunlock.firmware.Patch;

/**
 * Controller (T2324 / ESC) patch: "Speed unlock 22 -> 40 km/h".
 *
 * Reverse-engineered and verified by disassembling firmware/controller_stock_V0020.bin
 * (ARM Cortex-M0/M0+, Thumb) with Capstone. The firmware's ride-mode dispatcher
 * always resolves "Boost" mode (power-state nibble 4) to the firmware's own
 * absolute hard cap of 0x0362 = 866 raw (= 40.0 km/h, the same ceiling US/CN
 * units already ship at) - but a region table lookup right after that can clamp
 * the result back down to the much lower regional S_SPEED if a per-region flag
 * (checked for DE, NL and, on this build, AT) is set:
 *
 *   file 0x3ed4  ldr  r0, [pc, #imm]   ; &flagDE
 *   file 0x3ed6  ldrb r0, [r0]
 *   file 0x3ed8  cmp  r0, #1
 *   file 0x3eda  beq  #0x3f0a          ; -> apply S_SPEED clamp          [PATCH 1]
 *   file 0x3edc  ldr  r0, [pc, #imm]   ; &flagNL
 *   file 0x3ede  ldrb r0, [r0]
 *   file 0x3ee0  cmp  r0, #1
 *   file 0x3ee2  beq  #0x3f0a          ; -> apply S_SPEED clamp          [PATCH 2]
 *   file 0x3ee4  ldr  r0, [pc, #imm]   ; &flagAT
 *   file 0x3ee6  ldrb r0, [r0]
 *   file 0x3ee8  cmp  r0, #1
 *   file 0x3eea  beq  #0x3f0a          ; -> apply S_SPEED clamp          [PATCH 3]
 *   file 0x3eec  b    #0x3f18          ; no clamp for any other region
 *
 * Each of the three 2-byte "beq #0x3f0a" instructions (Thumb16 conditional
 * branch, encoding 1101 0000 iiiiiiii) is replaced with a 2-byte NOP
 * (0xBF00). This does not touch, remove or weaken anything else: the
 * absolute firmware hard cap (40.0 km/h), the per-mode dispatch, current/
 * temperature/SOC derating and the app speed-limit clamp are all left
 * exactly as-is - only the DE/NL/AT-specific "clamp Boost back down to
 * S_SPEED" step is skipped, every region's S_SPEED and D_SPEED speed table
 * is unmodified.
 */
public final class ControllerBoostUnlockPatch implements Patch {

    private static final int[] SITE_OFFSETS = {0x3eda, 0x3ee2, 0x3eea};

    // Exact bytes of "beq #0x3f0a" at each site, verified against
    // firmware/controller_stock_V0020.bin.
    private static final byte[][] ORIGINAL = {
            {0x16, (byte) 0xd0},
            {0x12, (byte) 0xd0},
            {0x0e, (byte) 0xd0},
    };

    private static final byte[] NOP = {0x00, (byte) 0xbf};

    // Full surrounding context for each site (18 bytes: ldr+ldrb+cmp+beq),
    // used as the exact-match signature so this patch only ever applies to
    // the exact firmware build it was reverse engineered from.
    private static final int[] CTX_START = {0x3ed4, 0x3edc, 0x3ee4};
    private static final byte[][] CTX = {
            hex("9d480078012816d0"),
            hex("9c480078012812d0"),
            hex("9b48007801280ed0"),
    };

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    @Override
    public String id() {
        return "controller_boost_unlock";
    }

    @Override
    public String title() {
        return "Speed unlock: Boost reaches 40 km/h in every region";
    }

    @Override
    public String description() {
        return "Removes the DE/NL/AT-only clamp that pulls Boost mode (power state 4) back "
                + "down to the regional S-mode limit (e.g. 22 km/h). Boost then reaches the "
                + "firmware's own absolute hard cap of 40.0 km/h, same as US/CN units already "
                + "ship at. Nothing else changes: ECO/D/S speeds, current, temperature and "
                + "battery derating stay exactly as in the stock firmware.";
    }

    @Override
    public FirmwareContainer.Kind targetKind() {
        return FirmwareContainer.Kind.CONTROLLER_T2324;
    }

    private State state(byte[] data) {
        for (int i = 0; i < SITE_OFFSETS.length; i++) {
            int ctxOff = CTX_START[i];
            byte[] expectCtx = CTX[i];
            if (ctxOff + expectCtx.length > data.length) return State.NOT_FOUND;
            for (int b = 0; b < expectCtx.length; b++) {
                if (data[ctxOff + b] != expectCtx[b]) return State.NOT_FOUND;
            }
        }
        return State.ORIGINAL;
    }

    private enum State {NOT_FOUND, ORIGINAL}

    @Override
    public boolean isAvailable(byte[] data) {
        return state(data) == State.ORIGINAL;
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
                    "controller_boost_unlock: verified byte signature not found - refusing to patch "
                            + "(this firmware build differs from the analyzed V0020 image)");
        }
        for (int i = 0; i < SITE_OFFSETS.length; i++) {
            int off = SITE_OFFSETS[i];
            data[off] = NOP[0];
            data[off + 1] = NOP[1];
        }
    }
}
