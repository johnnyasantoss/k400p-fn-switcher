package com.johnnyasantos.fnswitcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Foreground service that listens for K400+ plug/unplug, sends the Fn-lock HID
 * command based on the persisted preference, and shows a persistent notification
 * with a toggle action.
 *
 * The service survives Activity death, so plugging in the dongle while the app is
 * not in foreground still triggers the command send + notification update.
 */
class FnLockService : Service() {

    private lateinit var usbManager: UsbManager
    private lateinit var prefs: SharedPreferences

    private var usbDeviceReceiver: BroadcastReceiver? = null
    private var permissionReceiver: BroadcastReceiver? = null
    private var toggleReceiver: BroadcastReceiver? = null
    private var permissionPendingIntent: PendingIntent? = null

    private var latestUsbDevice: UsbDevice? = null

    companion object {
        private const val TAG = "FnLockService"
        private const val CHANNEL_ID = "FnLockPersistentChannel"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_USB_PERMISSION = "com.johnnyasantos.fnswitcher.USB_PERMISSION"
        private const val ACTION_TOGGLE = "com.johnnyasantos.fnswitcher.TOGGLE"
        const val ACTION_START = "com.johnnyasantos.fnswitcher.START_SERVICE"
        const val EXTRA_DEVICE = "extra_device"
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service onCreate")
        usbManager = getSystemService(USB_SERVICE) as UsbManager
        prefs = getSharedPreferences("FnLockPrefs", Context.MODE_PRIVATE)
        createNotificationChannel()
        registerReceivers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand: action=${intent?.action}")

        // Always promote to foreground immediately so we don't get killed
        startForeground(NOTIFICATION_ID, buildNotification())

        // If launched with a USB device extra, process it
        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DEVICE)
        }
        device?.let { handleDeviceAttached(it) }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.d(TAG, "Service onDestroy")
        permissionPendingIntent?.cancel()
        usbDeviceReceiver?.let { unregisterReceiver(it) }
        permissionReceiver?.let { unregisterReceiver(it) }
        toggleReceiver?.let { unregisterReceiver(it) }
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    //  Receivers
    // -------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun registerReceivers() {
        // USB device attach / detach
        usbDeviceReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action
                if (action == UsbManager.ACTION_USB_DEVICE_ATTACHED ||
                    action == UsbManager.ACTION_USB_DEVICE_DETACHED
                ) {
                    val dev: UsbDevice? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        } else {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        }
                    dev?.let {
                        if (HidCommandHelper.isK400Plus(it)) {
                            if (action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
                                handleDeviceAttached(it)
                            } else {
                                handleDeviceDetached()
                            }
                        }
                    }
                }
            }
        }
        val deviceFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbDeviceReceiver, deviceFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(usbDeviceReceiver, deviceFilter)
        }

        // USB permission result
        permissionReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == ACTION_USB_PERMISSION) {
                    synchronized(this) {
                        val dev: UsbDevice? =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                            } else {
                                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                            }
                        dev?.let {
                            if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) &&
                                HidCommandHelper.isK400Plus(it)
                            ) {
                                sendCommandToDevice(it)
                            }
                        }
                    }
                }
            }
        }
        val permFilter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(permissionReceiver, permFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(permissionReceiver, permFilter)
        }

        // Toggle action from notification
        toggleReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == ACTION_TOGGLE) {
                    flipPreferenceAndSend()
                }
            }
        }
        val toggleFilter = IntentFilter(ACTION_TOGGLE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(toggleReceiver, toggleFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(toggleReceiver, toggleFilter)
        }
    }

    // -------------------------------------------------------------------------
    //  Device handling
    // -------------------------------------------------------------------------

    private fun handleDeviceAttached(device: UsbDevice) {
        Log.d(TAG, "K400+ attached: ${device.deviceName}")
        latestUsbDevice = device

        val hasPerm = usbManager.hasPermission(device)
        if (hasPerm) {
            sendCommandToDevice(device)
        } else {
            requestPermission(device)
        }

        updateNotification()
    }

    private fun handleDeviceDetached() {
        Log.d(TAG, "K400+ detached")
        latestUsbDevice = null
        updateNotification()
    }

    private fun requestPermission(device: UsbDevice) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        permissionPendingIntent =
            PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERMISSION), flags)
        usbManager.requestPermission(device, permissionPendingIntent)
    }

    /**
     * Reads the persisted preference and sends the corresponding HID command.
     */
    private fun sendCommandToDevice(device: UsbDevice) {
        val isFnLockEnabled = prefs.getBoolean("fnLockState", false)
        val command = HidCommandHelper.getCommand(isFnLockEnabled)
        val commandName = if (isFnLockEnabled) "F-keys default" else "Media default"

        val connection = usbManager.openDevice(device)
        if (connection == null) {
            Log.e(TAG, "Failed to open device connection")
            return
        }

        val hidInterfaces = HidCommandHelper.getAllHidInterfaces(device)
        val winningInterface = HidCommandHelper.sendFnLockCommand(connection, hidInterfaces, command)
        connection.close()

        if (winningInterface >= 0) {
            Log.i(TAG, "Command SUCCESS on interface $winningInterface: $commandName")
        } else {
            Log.e(TAG, "Command FAILED on all interfaces")
        }

        updateNotification()
    }

    /**
     * Flips the persisted preference and, if a device is connected, sends the
     * new command. Called when the user taps the notification toggle.
     */
    private fun flipPreferenceAndSend() {
        val current = prefs.getBoolean("fnLockState", false)
        val newVal = !current
        prefs.edit().putBoolean("fnLockState", newVal).apply()
        Log.d(TAG, "Toggled preference: $current -> $newVal")

        // If device connected (and permission granted), send immediately
        latestUsbDevice?.let { dev ->
            if (usbManager.hasPermission(dev)) {
                sendCommandToDevice(dev)
            }
        }

        updateNotification()
    }

    // -------------------------------------------------------------------------
    //  Notification
    // -------------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Fn Lock Control",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Quick toggle for K400+ Fn-lock"
                setShowBadge(false)
            }
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val isFnLockEnabled = prefs.getBoolean("fnLockState", false)
        val deviceConnected = latestUsbDevice != null

        val stateText = if (isFnLockEnabled) "F-keys are default" else "Media keys are default"
        val connectionText = if (deviceConnected) "K400+ connected" else "K400+ not connected"

        // Toggle action
        val toggleIntent = Intent(ACTION_TOGGLE).setPackage(packageName)
        val toggleFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val togglePendingIntent = PendingIntent.getBroadcast(this, 1, toggleIntent, toggleFlags)

        val toggleLabel = if (isFnLockEnabled) "Switch to Media" else "Switch to F-keys"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_keyboard_settings)
            .setContentTitle("Fn-Lock: $stateText")
            .setContentText(connectionText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_done, toggleLabel, togglePendingIntent)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }
}
