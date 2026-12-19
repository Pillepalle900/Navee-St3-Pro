package de.scooter.stunlock.ble;

/**
 * Flash/transfer stages, named after the exact error-code identifiers used
 * by the public Navee Flasher reference app's own state machine (its
 * DFU_FLASH_ERR enum), so a failure here can be cross-referenced against
 * that app's behaviour on the same device.
 */
public enum FlashStage {
    CONNECTING,
    GATT_SERVICE,     // expected BLE service/characteristics not found
    BIND,             // session bind frame exchange
    BIND_TIMEOUT,
    BIND_AUTH_KEY,
    AUTH,             // dashAuth challenge/response
    AUTH_TIMEOUT,
    AUTH_REJECT,
    BLE_RAND,
    BLE_KEY,
    DFU_START,
    DFU_REJECT,
    XMODEM_TRANSFER,
    XMODEM_TIMEOUT,
    XMODEM_NAK,
    XMODEM_CANCELLED,
    DONE,
    ABORTED
}
