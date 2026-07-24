package com.johnnyasantos.fnswitcher

import android.app.Activity
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Invisible intermediary that Android launches on USB_DEVICE_ATTACHED (via the manifest
 * intent-filter). Its only job is to stay in the foreground long enough to start
 * [FnLockService] — Android 14 forbids starting a foreground service from a backgrounded
 * app, so the launching activity must remain foreground until the service calls
 * startForeground(). Once the timer fires, this activity finishes and the notification
 * persists on its own.
 */
class UsbAttachActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d(TAG, "UsbAttachActivity created")

        val usbManager = getSystemService(USB_SERVICE) as UsbManager

        // First try the intent (real USB_DEVICE_ATTACHED broadcast includes EXTRA_DEVICE).
        // Fall back to scanning the device list for a K400+ (covers synthetic launches).
        val device: UsbDevice? = intent?.let { extractDevice(it) }
            ?: usbManager.deviceList.values.firstOrNull { HidCommandHelper.isK400Plus(it) }

        if (device == null) {
            Log.d(TAG, "No K400+ device found — finishing")
            finish()
            return
        }

        Log.d(TAG, "Found K400+ device: ${device.deviceName} — starting foreground service")
        val serviceIntent = android.content.Intent(this, FnLockService::class.java).apply {
            action = FnLockService.ACTION_START
            putExtra(FnLockService.EXTRA_DEVICE, device)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        // Stay foreground long enough for the service to call startForeground(), then finish.
        handler.postDelayed({ finish() }, FINISH_DELAY_MS)
    }

    @Suppress("DEPRECATION")
    private fun extractDevice(intent: android.content.Intent): UsbDevice? {
        val dev: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
        return if (dev != null && HidCommandHelper.isK400Plus(dev)) dev else null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "UsbAttachActivity"
        private const val FINISH_DELAY_MS = 1500L
    }
}
