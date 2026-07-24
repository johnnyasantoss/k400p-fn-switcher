package com.johnnyasantos.fnswitcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log

/**
 * Manifest-declared receiver that catches USB permission grant/deny results.
 * When permission is granted, starts FnLockService so it can send the command.
 */
class UsbPermissionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "UsbPermissionReceiver"
        const val ACTION_USB_PERMISSION = "com.johnnyasantos.fnswitcher.USB_PERMISSION"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_USB_PERMISSION) return

        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
        Log.d(TAG, "USB permission result: granted=$granted, device=${device?.deviceName}")

        if (granted && device != null && HidCommandHelper.isK400Plus(device)) {
            Log.d(TAG, "Permission granted for K400+ — starting service to send command")
            val serviceIntent = Intent(context, FnLockService::class.java).apply {
                action = FnLockService.ACTION_START
                putExtra(FnLockService.EXTRA_DEVICE, device)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        }
    }
}
