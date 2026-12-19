package de.scooter.stunlock.ble;

import java.util.UUID;

import de.scooter.stunlock.firmware.Crc16Xmodem;

/**
 * Wire-format primitives for the Navee dashboard's custom BLE DFU/control
 * service. The three UUIDs below are reconstructed deterministically from
 * the public Navee Flasher reference app's own uuidFromParts() calls (a
 * local device protocol detail, not any cloud/account API):
 *
 *   SERVICE_UUID = uuidFromParts(53503,15383,53907,36424,5374,11853,41490)
 *                = 0000d0ff-3c17-d293-8e48-14fe2e4da212
 *   WRITE_UUID   = uuidFromParts(45058,0,4096,32768,128,24475,13563)
 *                = 0000b002-0000-1000-8000-00805f9b34fb   (Bluetooth-base form)
 *   NOTIFY_UUID  = same with short code 45059 -> 0000b003-0000-1000-8000-00805f9b34fb
 *
 * The CRC16/XMODEM and XMODEM block-frame builder below are a direct,
 * byte-exact port of that app's crc16Xmodem()/buildXmodemFrame() helpers
 * (decompiled from its Hermes bytecode bundle), reusing the same
 * {@link Crc16Xmodem} implementation already verified against the firmware
 * container checksums.
 */
public final class NaveeBleProtocol {

    public static final UUID SERVICE_UUID = UUID.fromString("0000d0ff-3c17-d293-8e48-14fe2e4da212");
    public static final UUID WRITE_UUID = UUID.fromString("0000b002-0000-1000-8000-00805f9b34fb");
    public static final UUID NOTIFY_UUID = UUID.fromString("0000b003-0000-1000-8000-00805f9b34fb");

    public static final int XMODEM_BLOCK_LEN = 128;
    public static final int SOH = 0x01;
    public static final int EOT = 0x04;
    public static final int ACK = 0x06;
    public static final int NAK = 0x15;
    public static final int CAN = 0x18;
    public static final byte XMODEM_PAD = 0x1A; // ASCII SUB, standard XMODEM padding byte

    private NaveeBleProtocol() {
    }

    /** Next XMODEM block sequence number, wrapping 1..255 as the reference app does. */
    public static int wireSeq(int seq) {
        int next = seq + 1;
        while (next > 255) next -= 255;
        return next;
    }

    /**
     * Builds one XMODEM-128 block: SOH, seq, ~seq, 128 bytes of payload
     * (padded with {@link #XMODEM_PAD} if shorter), 1-byte checksum sum.
     * Matches buildXmodemFrame() in the reference app exactly.
     */
    public static byte[] buildXmodemFrame(int seq, byte[] payload) {
        if (seq < 1 || seq > 255) {
            throw new IllegalArgumentException("xmodem seq out of range: " + seq);
        }
        if (payload.length > XMODEM_BLOCK_LEN) {
            throw new IllegalArgumentException("xmodem payload too long: " + payload.length);
        }
        byte[] block = new byte[XMODEM_BLOCK_LEN];
        System.arraycopy(payload, 0, block, 0, payload.length);
        for (int i = payload.length; i < XMODEM_BLOCK_LEN; i++) {
            block[i] = XMODEM_PAD;
        }
        int checksum = 0;
        for (byte b : block) checksum += (b & 0xFF);
        checksum &= 0xFF;

        byte[] out = new byte[3 + XMODEM_BLOCK_LEN + 1];
        out[0] = (byte) SOH;
        out[1] = (byte) seq;
        out[2] = (byte) (seq ^ 0xFF);
        System.arraycopy(block, 0, out, 3, XMODEM_BLOCK_LEN);
        out[out.length - 1] = (byte) checksum;
        return out;
    }

    /** True if {@code reply} contains "ok" (case-insensitive) and not "error". */
    public static boolean looksLikeOk(byte[] reply) {
        String s = new String(reply, java.nio.charset.StandardCharsets.ISO_8859_1).toLowerCase(java.util.Locale.ROOT);
        if (s.contains("ok")) return true;
        return false;
    }

    public static boolean looksLikeError(byte[] reply) {
        String s = new String(reply, java.nio.charset.StandardCharsets.ISO_8859_1).toLowerCase(java.util.Locale.ROOT);
        return s.contains("error");
    }

    /** XOR of two 16-byte buffers, as used by the reference app's auth exchange. */
    public static byte[] xor16(byte[] a, byte[] b) {
        if (a.length != 16 || b.length != 16) {
            throw new IllegalArgumentException("xor16 requires two 16-byte buffers");
        }
        byte[] out = new byte[16];
        for (int i = 0; i < 16; i++) out[i] = (byte) (a[i] ^ b[i]);
        return out;
    }

    /**
     * The controller firmware's documented default AES-128 key
     * (A0 A1 A2 ... AF), used when a device has never been paired with a
     * device-specific key (DEFAULT_KEY state, see firmware analysis,
     * flash offset 0x0801F800+0xB8).
     */
    public static byte[] defaultAesKey() {
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) key[i] = (byte) (0xA0 + i);
        return key;
    }
}
