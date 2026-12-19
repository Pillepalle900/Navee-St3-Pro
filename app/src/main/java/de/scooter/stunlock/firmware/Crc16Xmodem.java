package de.scooter.stunlock.firmware;

/**
 * CRC16/XMODEM (init 0x0000, poly 0x1021, no reflect, no final xor).
 * Verified against the container checksums of both stock firmware images
 * shipped in this repository (controller_stock_V0020.bin, dashboard_stock_00030001.bin).
 */
public final class Crc16Xmodem {

    private Crc16Xmodem() {
    }

    public static int compute(byte[] data, int offset, int length) {
        int crc = 0x0000;
        for (int i = 0; i < length; i++) {
            crc ^= (data[offset + i] & 0xFF) << 8;
            for (int bit = 0; bit < 8; bit++) {
                if ((crc & 0x8000) != 0) {
                    crc = ((crc << 1) ^ 0x1021) & 0xFFFF;
                } else {
                    crc = (crc << 1) & 0xFFFF;
                }
            }
        }
        return crc & 0xFFFF;
    }

    public static int compute(byte[] data) {
        return compute(data, 0, data.length);
    }
}
