package com.example.k400fnswitcher

import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var usbManager: UsbManager
    private lateinit var filter: IntentFilter
    private lateinit var usbReceiver: BroadcastReceiver
    private lateinit var device: UsbHidDevice
    private lateinit var sharedPreferences: SharedPreferences
    private val CHANNEL_ID = "FnLockNotificationChannel"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        sharedPreferences = getSharedPreferences("FnLockPrefs", Context.MODE_PRIVATE)

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }

        usbReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action
                if (UsbManager.ACTION_USB_DEVICE_ATTACHED == action) {
                    val device: UsbDevice? = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    device?.let { requestPermission(it) }
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED == action) {
                    Toast.makeText(context, "Device Detached", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val toggleSwitch: Switch = findViewById(R.id.toggleSwitch)
        val isFnLockEnabled = sharedPreferences.getBoolean("fnLockState", false)
        toggleSwitch.isChecked = isFnLockEnabled

        toggleSwitch.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit().putBoolean("fnLockState", isChecked).apply()
        }
    }

    private fun onUsbHidDeviceConnected() {
        Toast.makeText(this, "Connected", Toast.LENGTH_SHORT).show()
        val isFnLockEnabled = sharedPreferences.getBoolean("fnLockState", false)
        val isFnLockEnabled = sharedPreferences.getBoolean("fnLockState", false)
        val command = if (isFnLockEnabled) {
            // F-keys on
            byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00)
        } else {
            // F-keys off
            byteArrayOf(0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00)
        }
        device.write(command)
        sendNotification(isFnLockEnabled)
        device.close()
    }

    private fun sendNotification(isFnLockEnabled: Boolean) {
        val notificationManager = NotificationManagerCompat.from(this)
        val title = "K400+ Fn-Lock Set"
        val text = if (isFnLockEnabled) "Fn-lock enabled for media keys." else "Fn-lock disabled for media keys."

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            // TODO: Replace with your notification icon
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        notificationManager.notify(1, builder.build())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Fn Lock Notifications"
            val descriptionText = "Notifications for Fn Lock status"
            val importance = NotificationManager.IMPORTANCE_DEFAULT
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager: NotificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onResume() {
        super.onResume()
        registerReceiver(usbReceiver, filter)
        checkConnectedDevices()
        createNotificationChannel()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(usbReceiver)
    }

    private fun checkConnectedDevices() {
        val deviceList = usbManager.deviceList
        for (device in deviceList.values) {
            if (device.vendorId == 0x046d && device.productId == 0xc52b) {
                requestPermission(device)
            }
        }
    }

    private fun requestPermission(device: UsbDevice) {
        val permissionIntent = PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERMISSION), 0)
        usbManager.requestPermission(device, permissionIntent)
        Toast.makeText(this, "Device Attached, Awaiting Permission", Toast.LENGTH_SHORT).show()
    }

    private fun onUsbHidDeviceConnectFailed() {
        Toast.makeText(this, "Connection Error", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.example.k400fnswitcher.USB_PERMISSION"
    }
}
