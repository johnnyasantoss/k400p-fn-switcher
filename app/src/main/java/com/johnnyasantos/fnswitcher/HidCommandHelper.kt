package com.johnnyasantos.fnswitcher

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.util.Log

/**
 * Encapsulates HID command construction and USB control transfer for the Logitech K400+.
 *
 * Protocol (from C reference in reference/k400p-fn-lock-win/main.c):
 *  - VID=0x046d, PID=0xc52b
 *  - Matches by usage_page=0xFF00, usage=1 (vendor HID interface)
 *  - Android does not expose usage_page/usage, so we try ALL HID interfaces
 *
 * Working control transfer parameters (verified on physical hardware):
 *  - requestType = 0x21 (HOST-to-DEVICE | CLASS | INTERFACE)
 *  - request     = 0x09 (SET_REPORT)
 *  - wValue      = 0x0210 (report type 2 = Feature, report ID 0x10)
 *  - wIndex      = interface ID of target HID interface
 *  - buffer      = 7 bytes, full report INCLUDING report ID as first byte
 *  - timeout     = 5000ms
 *
 * Note: Linux hidraw strips the report ID from the buffer into wValue automatically;
 * Android's raw controlTransfer does NOT — so we encode it in wValue AND keep it in
 * the buffer (the device accepts this).
 */
object HidCommandHelper {

    private const val TAG = "HidCommandHelper"

    const val K400P_VENDOR_ID = 0x046d
    const val K400P_PRODUCT_ID = 0xc52b

    // Report ID for HID SET_REPORT (placed in low byte of wValue)
    private const val REPORT_ID = 0x10
    private const val REPORT_TYPE = 0x02

    // Control transfer parameters
    const val REQUEST_TYPE = 0x21
    const val REQUEST_SET_REPORT = 0x09
    const val W_VALUE = (REPORT_TYPE shl 8) or REPORT_ID  // 0x0210
    const val TIMEOUT_MS = 5000

    /**
     * 7-byte payload for Fn-Lock ON (F-keys default, need Fn for media keys).
     * Full report: {report_id=0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00}
     */
    val COMMAND_FKEYS_DEFAULT = byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00)

    /**
     * 7-byte payload for Fn-Lock OFF (Media keys default, need Fn for F-keys).
     * Full report: {report_id=0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00}
     */
    val COMMAND_MEDIA_DEFAULT = byteArrayOf(0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00)

    /** Returns true if the device is a Logitech K400+ */
    fun isK400Plus(device: UsbDevice): Boolean =
        device.vendorId == K400P_VENDOR_ID && device.productId == K400P_PRODUCT_ID

    /**
     * Returns the 7-byte command payload for the desired Fn-lock state.
     * @param fnLockEnabled true = F-keys default (Fn-lock ON), false = Media keys default (Fn-lock OFF)
     */
    fun getCommand(fnLockEnabled: Boolean): ByteArray =
        if (fnLockEnabled) COMMAND_FKEYS_DEFAULT else COMMAND_MEDIA_DEFAULT

    /**
     * Returns ALL HID interfaces on the device (class=3).
     */
    fun getAllHidInterfaces(device: UsbDevice): List<UsbInterface> {
        val result = mutableListOf<UsbInterface>()
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_HID) {
                result.add(intf)
            }
        }
        return result
    }

    /**
     * Sends the Fn-lock command via control transfer to the target interface.
     * Tries ALL HID interfaces until one succeeds.
     * @return the interface ID that succeeded, or -1 if none worked
     */
    fun sendFnLockCommand(
        connection: UsbDeviceConnection,
        interfaces: List<UsbInterface>,
        command: ByteArray
    ): Int {
        for (intf in interfaces) {
            if (!connection.claimInterface(intf, true)) {
                Log.w(TAG, "Could not claim interface ${intf.id}")
                continue
            }
            try {
                val bytesSent = connection.controlTransfer(
                    REQUEST_TYPE,
                    REQUEST_SET_REPORT,
                    W_VALUE,
                    intf.id,
                    command,
                    command.size,
                    TIMEOUT_MS
                )
                if (bytesSent >= 0) {
                    Log.d(TAG, "controlTransfer SUCCESS on interface ${intf.id}: sent $bytesSent bytes")
                    return intf.id
                } else {
                    Log.w(TAG, "controlTransfer on interface ${intf.id}: result=$bytesSent")
                }
            } finally {
                connection.releaseInterface(intf)
            }
        }
        return -1
    }
}
