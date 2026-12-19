package de.scooter.stunlock.ble;

import java.io.ByteArrayOutputStream;

/**
 * Codec for the bind/auth control frames exchanged with the dashboard before
 * a DFU transfer starts: [0x55, 0xAA, seq, cmd, len, ...payload..., sum8, 0xFE, 0xFD].
 *
 * The two-byte start-of-frame (0x55, 0xAA) and end-of-frame (0xFE, 0xFD)
 * markers and the single-byte additive checksum are a direct port of the
 * reference app's popBindFrame()/buildBindFrame() constants, decompiled from
 * its Hermes bytecode bundle. This is purely local link framing between the
 * phone and the dashboard's own BLE service - no cloud/account data is
 * involved.
 */
public final class BindFrame {

    private static final int SOF1 = 0x55;
    private static final int SOF2 = 0xAA;
    private static final int EOF1 = 0xFE;
    private static final int EOF2 = 0xFD;

    public final int cmd;
    public final byte[] data;

    public BindFrame(int cmd, byte[] data) {
        this.cmd = cmd;
        this.data = data;
    }

    public byte[] encode(int seq) {
        byte[] out = new byte[5 + data.length + 3];
        out[0] = (byte) SOF1;
        out[1] = (byte) SOF2;
        out[2] = (byte) (seq & 0xFF);
        out[3] = (byte) (cmd & 0xFF);
        out[4] = (byte) (data.length & 0xFF);
        System.arraycopy(data, 0, out, 5, data.length);
        int sum = 0;
        for (int i = 0; i < 5 + data.length; i++) sum += (out[i] & 0xFF);
        out[5 + data.length] = (byte) (sum & 0xFF);
        out[5 + data.length + 1] = (byte) EOF1;
        out[5 + data.length + 2] = (byte) EOF2;
        return out;
    }

    /**
     * Scans {@code buf} for one complete, checksum-valid frame starting at
     * the SOF marker pair; returns null if none is present yet (caller
     * should keep buffering notify payloads and retry).
     */
    public static BindFrame tryParse(ByteArrayOutputStream buf) {
        byte[] b = buf.toByteArray();
        for (int i = 0; i + 1 < b.length; i++) {
            if ((b[i] & 0xFF) != SOF1 || (b[i + 1] & 0xFF) != SOF2) continue;
            if (i + 5 > b.length) return null; // need more data
            int len = b[i + 4] & 0xFF;
            int frameEnd = i + 5 + len + 3; // + sum + EOF1 + EOF2
            if (frameEnd > b.length) return null; // need more data
            if ((b[i + 5 + len + 1] & 0xFF) != EOF1 || (b[i + 5 + len + 2] & 0xFF) != EOF2) {
                continue; // not a real frame start, keep scanning
            }
            int sum = 0;
            for (int k = i; k < i + 5 + len; k++) sum += (b[k] & 0xFF);
            if ((sum & 0xFF) != (b[i + 5 + len] & 0xFF)) {
                continue; // checksum mismatch, keep scanning for a later SOF
            }
            int cmd = b[i + 3] & 0xFF;
            byte[] payload = new byte[len];
            System.arraycopy(b, i + 5, payload, 0, len);
            return new BindFrame(cmd, payload);
        }
        return null;
    }
}
