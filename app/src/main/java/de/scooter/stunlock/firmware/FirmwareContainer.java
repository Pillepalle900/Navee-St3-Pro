package de.scooter.stunlock.firmware;

import java.util.Arrays;

/**
 * Parser / writer for the Navee ST3 Pro firmware container format, as reverse
 * engineered and verified byte-for-byte against the stock images in firmware/:
 *
 * offset 0x000..0x005  model string (e.g. "T2324\0" / "T2202\0")
 * offset 0x006         component id (0x02 = controller ESC, 0x01 = dashboard)
 * offset 0x007..0x00E  version string, ASCII
 * offset 0x010..0x012  padded payload length, big-endian 24-bit (controller only)
 * offset 0x013..0x014  CRC16/XMODEM over file[0x80:], big-endian 16-bit
 * offset 0x084..0x087  exact (unpadded) payload length, big-endian 32-bit (controller only)
 * offset 0x090..0x09F  hardware part number, ASCII (controller only)
 * offset 0x0B0..0x0B1  CRC16/XMODEM over file[0x100 : 0x100+unpaddedLen], big-endian 16-bit (controller only)
 * offset 0x100..end    payload (ARM Cortex-M0/M0+ Thumb image for the controller;
 *                      Realtek RTL8762C image for the dashboard)
 *
 * The dashboard container is simpler: a single CRC16/XMODEM at 0x013 covers
 * file[0x0400 : 0x0400 + imageLen], where imageLen is the 24-bit BE value at 0x010.
 */
public final class FirmwareContainer {

    public enum Kind {
        CONTROLLER_T2324,
        DASHBOARD_T2202,
        UNKNOWN
    }

    public final byte[] bytes;
    public final Kind kind;
    public final String model;
    public final int componentId;
    public final String version;

    private FirmwareContainer(byte[] bytes, Kind kind, String model, int componentId, String version) {
        this.bytes = bytes;
        this.kind = kind;
        this.model = model;
        this.componentId = componentId;
        this.version = version;
    }

    public static FirmwareContainer parse(byte[] data) {
        if (data.length < 0x100) {
            throw new IllegalArgumentException("file too small to be a Navee firmware container (" + data.length + " bytes)");
        }
        String model = asciiZ(data, 0, 6);
        int componentId = data[0x06] & 0xFF;
        Kind kind;
        String version;
        if ("T2324".equals(model) && componentId == 0x02) {
            kind = Kind.CONTROLLER_T2324;
            version = asciiZ(data, 0x07, 8);
        } else if ("T2202".equals(model) && componentId == 0x01) {
            kind = Kind.DASHBOARD_T2202;
            version = asciiZ(data, 0x07, 9);
        } else {
            kind = Kind.UNKNOWN;
            version = asciiZ(data, 0x07, 8);
        }
        return new FirmwareContainer(data.clone(), kind, model, componentId, version);
    }

    private static String asciiZ(byte[] data, int offset, int maxLen) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxLen; i++) {
            int b = data[offset + i] & 0xFF;
            if (b == 0) break;
            if (b < 0x20 || b > 0x7E) break;
            sb.append((char) b);
        }
        return sb.toString();
    }

    public String hwPartNumber() {
        if (kind != Kind.CONTROLLER_T2324) return "";
        return asciiZ(bytes, 0x90, 16);
    }

    public int unpaddedPayloadLength() {
        if (kind != Kind.CONTROLLER_T2324) return -1;
        return be32(bytes, 0x84);
    }

    public int dashboardImageLength() {
        if (kind != Kind.DASHBOARD_T2202) return -1;
        return be24(bytes, 0x10);
    }

    private static int be24(byte[] d, int o) {
        return ((d[o] & 0xFF) << 16) | ((d[o + 1] & 0xFF) << 8) | (d[o + 2] & 0xFF);
    }

    private static int be32(byte[] d, int o) {
        return ((d[o] & 0xFF) << 24) | ((d[o + 1] & 0xFF) << 16) | ((d[o + 2] & 0xFF) << 8) | (d[o + 3] & 0xFF);
    }

    private static void putBe16(byte[] d, int o, int v) {
        d[o] = (byte) ((v >>> 8) & 0xFF);
        d[o + 1] = (byte) (v & 0xFF);
    }

    /** Recomputes and writes back every CRC16/XMODEM field this container format defines. */
    public void recomputeChecksums() {
        if (kind == Kind.CONTROLLER_T2324) {
            int unpaddedLen = unpaddedPayloadLength();
            int crcPayload = Crc16Xmodem.compute(bytes, 0x100, unpaddedLen);
            putBe16(bytes, 0xB0, crcPayload);
            int crcHeader = Crc16Xmodem.compute(bytes, 0x80, bytes.length - 0x80);
            putBe16(bytes, 0x13, crcHeader);
        } else if (kind == Kind.DASHBOARD_T2202) {
            int imageLen = dashboardImageLength();
            int crc = Crc16Xmodem.compute(bytes, 0x0400, imageLen);
            putBe16(bytes, 0x13, crc);
        } else {
            throw new IllegalStateException("unknown container kind, refusing to guess at checksum layout");
        }
    }

    /** Verifies every CRC16/XMODEM field against its current content (does not mutate). */
    public boolean verifyChecksums() {
        byte[] copy = bytes.clone();
        int storedHeaderCrc = kind == Kind.CONTROLLER_T2324 ? be16(bytes, 0x13) : be16(bytes, 0x13);
        int storedPayloadCrc = kind == Kind.CONTROLLER_T2324 ? be16(bytes, 0xB0) : -1;
        if (kind == Kind.CONTROLLER_T2324) {
            int unpaddedLen = unpaddedPayloadLength();
            if (unpaddedLen < 0 || 0x100 + unpaddedLen > bytes.length) return false;
            int crcPayload = Crc16Xmodem.compute(bytes, 0x100, unpaddedLen);
            int crcHeader = Crc16Xmodem.compute(bytes, 0x80, bytes.length - 0x80);
            return crcPayload == storedPayloadCrc && crcHeader == storedHeaderCrc;
        } else if (kind == Kind.DASHBOARD_T2202) {
            int imageLen = dashboardImageLength();
            if (imageLen < 0 || 0x0400 + imageLen > bytes.length) return false;
            int crc = Crc16Xmodem.compute(bytes, 0x0400, imageLen);
            return crc == storedHeaderCrc;
        }
        return false;
    }

    private static int be16(byte[] d, int o) {
        return ((d[o] & 0xFF) << 8) | (d[o + 1] & 0xFF);
    }

    public byte[] toBytes() {
        return bytes.clone();
    }
}
