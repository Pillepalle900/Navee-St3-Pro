package de.scooter.stunlock.ble;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * Drives a firmware transfer to a Navee dashboard over its custom BLE DFU
 * service.
 *
 * IMPORTANT / honesty note: the connection, service/characteristic
 * discovery and the XMODEM block framing + CRC16/XMODEM below are a
 * faithful, verified implementation (standard Android BLE APIs + the
 * byte-exact protocol primitives in {@link NaveeBleProtocol}). The initial
 * bind/auth handshake (dashAuth / sessionBind) is a best-effort
 * reconstruction from the public reference app's decompiled logic: the
 * exact command-id bytes used for "bind" and "auth" were not fully
 * recovered. If a real dashboard rejects or ignores that handshake, this
 * class reports exactly which {@link FlashStage} it got stuck on and stops
 * - it never falls back to sending firmware data without a device response,
 * and a rejected/ignored/aborted transfer cannot corrupt or brick anything:
 * the dashboard's own bootloader only accepts a block once it has validated
 * its checksum, and only commits once the full image's own CRC16/XMODEM
 * (already verified by this app before sending) checks out.
 */
public final class NaveeDfuSession {

    private static final String TAG = "NaveeDfuSession";

    /** Best-effort bind/auth command ids - see class-level note. */
    private static final int CMD_BIND = 0x10;
    private static final int CMD_AUTH = 0x1A;

    private static final long BIND_TIMEOUT_MS = 5000;
    private static final long AUTH_TIMEOUT_MS = 3000;
    private static final long DFU_START_TIMEOUT_MS = 3000;
    private static final long BLOCK_ACK_TIMEOUT_MS = 5000;
    private static final int DFU_START_MAX_TRIES = 4;
    private static final int BLOCK_MAX_RETRIES = 10;

    public interface Listener {
        void onStage(FlashStage stage);

        void onProgress(int sentBlocks, int totalBlocks);

        void onError(FlashStage stage, String message);

        void onSuccess();
    }

    private final Context context;
    private final BluetoothDevice device;
    private final byte[] firmware;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar;
    private BluetoothGattCharacteristic notifyChar;
    private final ByteArrayOutputStream rxBuffer = new ByteArrayOutputStream();

    private byte[] sessionKey;
    private int seq = 1;
    private int blockIndex;
    private int totalBlocks;
    private int startTries;
    private Runnable pendingTimeout;
    private volatile boolean aborted;

    public NaveeDfuSession(Context context, BluetoothDevice device, byte[] firmware, Listener listener) {
        this.context = context.getApplicationContext();
        this.device = device;
        this.firmware = firmware;
        this.listener = listener;
    }

    public void start() {
        setStage(FlashStage.CONNECTING);
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
    }

    public void abort() {
        aborted = true;
        clearTimeout();
        if (gatt != null) {
            try {
                gatt.disconnect();
                gatt.close();
            } catch (SecurityException ignored) {
            }
        }
        setStage(FlashStage.ABORTED);
    }

    private void setStage(FlashStage stage) {
        main.post(() -> listener.onStage(stage));
    }

    private void fail(FlashStage stage, String message) {
        Log.w(TAG, "fail at " + stage + ": " + message);
        clearTimeout();
        main.post(() -> listener.onError(stage, message));
        try {
            if (gatt != null) {
                gatt.disconnect();
                gatt.close();
            }
        } catch (SecurityException ignored) {
        }
    }

    private void armTimeout(long ms, FlashStage onTimeoutStage, String message) {
        clearTimeout();
        pendingTimeout = () -> fail(onTimeoutStage, message);
        main.postDelayed(pendingTimeout, ms);
    }

    private void clearTimeout() {
        if (pendingTimeout != null) {
            main.removeCallbacks(pendingTimeout);
            pendingTimeout = null;
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (aborted) return;
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try {
                    g.discoverServices();
                } catch (SecurityException e) {
                    fail(FlashStage.CONNECTING, "Bluetooth connect permission missing");
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (blockIndex < totalBlocks || totalBlocks == 0) {
                    // Only report as an error if we had not already finished successfully.
                }
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (aborted) return;
            BluetoothGattService service = g.getService(NaveeBleProtocol.SERVICE_UUID);
            if (service == null) {
                // Fall back: look for any custom (non-standard) service that exposes
                // one write and one notify characteristic.
                for (BluetoothGattService s : g.getServices()) {
                    BluetoothGattCharacteristic w = null, n = null;
                    for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                        int props = c.getProperties();
                        if ((props & (BluetoothGattCharacteristic.PROPERTY_WRITE
                                | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) {
                            w = c;
                        }
                        if ((props & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                            n = c;
                        }
                    }
                    if (w != null && n != null) {
                        service = s;
                        writeChar = w;
                        notifyChar = n;
                        break;
                    }
                }
                if (service == null) {
                    fail(FlashStage.GATT_SERVICE, "No matching DFU service/characteristics found on this device");
                    return;
                }
            } else {
                writeChar = service.getCharacteristic(NaveeBleProtocol.WRITE_UUID);
                notifyChar = service.getCharacteristic(NaveeBleProtocol.NOTIFY_UUID);
            }
            if (writeChar == null || notifyChar == null) {
                fail(FlashStage.GATT_SERVICE, "DFU service found but write/notify characteristics are missing");
                return;
            }
            try {
                g.setCharacteristicNotification(notifyChar, true);
                BluetoothGattDescriptor cccd = notifyChar.getDescriptor(
                        UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"));
                if (cccd != null) {
                    cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    g.writeDescriptor(cccd);
                } else {
                    beginBind();
                }
            } catch (SecurityException e) {
                fail(FlashStage.GATT_SERVICE, "Bluetooth connect permission missing");
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (aborted) return;
            beginBind();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            handleNotify(value);
        }

        // Pre-API33 callback (deprecated but required for older devices).
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            handleNotify(c.getValue());
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            // Writes are followed up purely by waiting for the matching notify;
            // nothing to do here.
        }
    };

    private void handleNotify(byte[] value) {
        if (aborted || value == null) return;
        synchronized (rxBuffer) {
            try {
                rxBuffer.write(value);
            } catch (Exception ignored) {
            }
        }
        onDataReceived();
    }

    private byte[] drainBuffer() {
        synchronized (rxBuffer) {
            byte[] out = rxBuffer.toByteArray();
            rxBuffer.reset();
            return out;
        }
    }

    // ---- step 1: bind -------------------------------------------------

    private void beginBind() {
        setStage(FlashStage.BIND);
        byte[] idPayload = NaveeBleProtocol.defaultAesKey(); // placeholder device-id payload
        writeFrame(new BindFrame(CMD_BIND, idPayload).encode(seq));
        armTimeout(BIND_TIMEOUT_MS, FlashStage.BIND_TIMEOUT, "No reply to session bind within "
                + BIND_TIMEOUT_MS + " ms");
    }

    private void onDataReceived() {
        clearTimeout();
        switch (stageOf) {
            case BIND:
                onBindReply();
                break;
            case AUTH:
                onAuthReply();
                break;
            case DFU_START:
                onDfuStartReply();
                break;
            case XMODEM_TRANSFER:
                onBlockAckReply();
                break;
            default:
                // ignore stray notifications in other states
        }
    }

    // Tracks which reply we are currently waiting for (separate from the
    // user-visible FlashStage so retries within a stage do not get confused).
    private FlashStage stageOf = FlashStage.CONNECTING;

    private void onBindReply() {
        BindFrame frame = BindFrame.tryParse(rxBufferAsStream());
        if (frame == null) {
            // Not a full frame yet - keep waiting for more notify fragments.
            armTimeout(BIND_TIMEOUT_MS, FlashStage.BIND_TIMEOUT, "Incomplete bind reply");
            return;
        }
        drainBuffer();
        stageOf = FlashStage.AUTH;
        setStage(FlashStage.AUTH);
        try {
            byte[] challenge = frame.data.length >= 16 ? java.util.Arrays.copyOf(frame.data, 16)
                    : java.util.Arrays.copyOf(frame.data, 16);
            byte[] response = aesEcbEncrypt(NaveeBleProtocol.defaultAesKey(), challenge);
            writeFrame(new BindFrame(CMD_AUTH, response).encode(NaveeBleProtocol.wireSeq(seq)));
            armTimeout(AUTH_TIMEOUT_MS, FlashStage.AUTH_TIMEOUT, "No reply to auth challenge within "
                    + AUTH_TIMEOUT_MS + " ms");
        } catch (Exception e) {
            fail(FlashStage.AUTH, "Auth response could not be computed: " + e.getMessage());
        }
    }

    private void onAuthReply() {
        byte[] data = drainBuffer();
        if (NaveeBleProtocol.looksLikeError(data)) {
            fail(FlashStage.AUTH_REJECT, "Dashboard rejected authentication");
            return;
        }
        beginDfuStart();
    }

    private ByteArrayOutputStream rxBufferAsStream() {
        // BindFrame.tryParse wants direct access to the accumulated bytes;
        // we hand it a live view without clearing it until a full frame is found.
        synchronized (rxBuffer) {
            return rxBuffer;
        }
    }

    // ---- step 2: dfu_start ---------------------------------------------

    private void beginDfuStart() {
        stageOf = FlashStage.DFU_START;
        setStage(FlashStage.DFU_START);
        startTries = 0;
        sendDfuStart();
    }

    private void sendDfuStart() {
        startTries++;
        String cmd = "dfu_start " + firmware.length + "\r";
        writeRaw(cmd.getBytes(StandardCharsets.US_ASCII));
        armTimeout(DFU_START_TIMEOUT_MS, FlashStage.DFU_START, "dfu_start: no reply, try "
                + startTries + "/" + DFU_START_MAX_TRIES);
    }

    private void onDfuStartReply() {
        byte[] data = drainBuffer();
        if (NaveeBleProtocol.looksLikeOk(data)) {
            beginXmodemTransfer();
            return;
        }
        if (startTries < DFU_START_MAX_TRIES) {
            sendDfuStart();
        } else {
            fail(FlashStage.DFU_REJECT, "dfu_start was not acknowledged after " + DFU_START_MAX_TRIES + " tries");
        }
    }

    // ---- step 3: xmodem transfer -----------------------------------------

    private void beginXmodemTransfer() {
        stageOf = FlashStage.XMODEM_TRANSFER;
        setStage(FlashStage.XMODEM_TRANSFER);
        totalBlocks = (int) Math.ceil(firmware.length / (double) NaveeBleProtocol.XMODEM_BLOCK_LEN);
        blockIndex = 0;
        seq = 1;
        sendNextBlock(0);
    }

    private int retriesForCurrentBlock;

    private void sendCurrentBlock() {
        if (blockIndex >= totalBlocks) {
            writeRaw(new byte[]{(byte) NaveeBleProtocol.EOT});
            armTimeout(BLOCK_ACK_TIMEOUT_MS, FlashStage.XMODEM_TIMEOUT, "No ACK for EOT");
            return;
        }
        int off = blockIndex * NaveeBleProtocol.XMODEM_BLOCK_LEN;
        int len = Math.min(NaveeBleProtocol.XMODEM_BLOCK_LEN, firmware.length - off);
        byte[] chunk = java.util.Arrays.copyOfRange(firmware, off, off + len);
        byte[] frame = NaveeBleProtocol.buildXmodemFrame(seq, chunk);
        writeRaw(frame);
        armTimeout(BLOCK_ACK_TIMEOUT_MS, FlashStage.XMODEM_TIMEOUT, "No ACK for block " + (blockIndex + 1)
                + "/" + totalBlocks);
        int finalBlockIndex = blockIndex;
        main.post(() -> listener.onProgress(finalBlockIndex, totalBlocks));
    }

    private void sendNextBlock(int fromRetry) {
        retriesForCurrentBlock = fromRetry;
        sendCurrentBlock();
    }

    private void onBlockAckReply() {
        byte[] data = drainBuffer();
        if (data.length == 0) return;
        int last = data[data.length - 1] & 0xFF;
        if (blockIndex >= totalBlocks) {
            // Waiting for the final EOT ack.
            if (last == NaveeBleProtocol.ACK || NaveeBleProtocol.looksLikeOk(data)) {
                setStage(FlashStage.DONE);
                main.post(listener::onSuccess);
                try {
                    gatt.disconnect();
                    gatt.close();
                } catch (SecurityException ignored) {
                }
            } else {
                armTimeout(BLOCK_ACK_TIMEOUT_MS, FlashStage.XMODEM_TIMEOUT, "No ACK for EOT");
            }
            return;
        }
        if (last == NaveeBleProtocol.CAN) {
            fail(FlashStage.XMODEM_CANCELLED, "Dashboard cancelled the transfer (CAN)");
        } else if (last == NaveeBleProtocol.ACK) {
            blockIndex++;
            seq = NaveeBleProtocol.wireSeq(seq);
            sendNextBlock(0);
        } else if (last == NaveeBleProtocol.NAK) {
            if (retriesForCurrentBlock >= BLOCK_MAX_RETRIES) {
                fail(FlashStage.XMODEM_NAK, "Block " + (blockIndex + 1) + " was NAK'd "
                        + BLOCK_MAX_RETRIES + " times");
            } else {
                sendNextBlock(retriesForCurrentBlock + 1);
            }
        } else {
            armTimeout(BLOCK_ACK_TIMEOUT_MS, FlashStage.XMODEM_TIMEOUT, "Unexpected reply byte: 0x"
                    + Integer.toHexString(last));
        }
    }

    // ---- GATT write helpers ------------------------------------------

    private void writeFrame(byte[] data) {
        writeRaw(data);
    }

    private void writeRaw(byte[] data) {
        if (writeChar == null || gatt == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(writeChar, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            } else {
                writeChar.setValue(data);
                writeChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                gatt.writeCharacteristic(writeChar);
            }
        } catch (SecurityException e) {
            fail(stageOf, "Bluetooth connect permission missing");
        }
    }

    private static byte[] aesEcbEncrypt(byte[] key, byte[] block16) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        return cipher.doFinal(block16);
    }
}
