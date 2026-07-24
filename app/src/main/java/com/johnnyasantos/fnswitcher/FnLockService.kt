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
 * Permission flow: UsbPermissionReceiver (manifest-declared) handles USB permission
 * grants and starts this service with the device. This service only needs to handle
 * the "already have permission" and "toggle" cases.
 */
class FnLockService : Service() {

    private lateinit var usbManager: UsbManager
    private lateinit var prefs: SharedPreferences

    private var usbDeviceReceiver: BroadcastReceiver? = null
    private var toggleReceiver: BroadcastReceiver? = null

    private var latestUsbDevice: UsbDevice? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    companion object {
        private const val TAG = "FnLockService"
        private const val CHANNEL_ID = "FnLockPersistentChannel"
        private const val CHANNEL_FEEDBACK_ID = "FnLockFeedbackChannel"
        private const val NOTIFICATION_ID = 42
        private const val NOTIFICATION_FEEDBACK_ID = 43
        private const val ACTION_TOGGLE = "com.johnnyasantos.fnswitcher.TOGGLE"
        const val ACTION_START = "com.johnnyasantos.fnswitcher.START_SERVICE"
        const val EXTRA_DEVICE = "extra_device"
        const val PREF_MEDIA_KEYS_ENABLED = "mediaKeysEnabled"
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

        // Promote to foreground immediately
        startForeground(NOTIFICATION_ID, buildNotification())

        // If launched with a USB device extra, process it
        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DEVICE)
        }

        device?.let {
            handleDeviceAttached(it)
        } ?: run {
            // No device in intent — scan for a connected K400+
            val found = usbManager.deviceList.values.firstOrNull { HidCommandHelper.isK400Plus(it) }
            found?.let { handleDeviceAttached(it) }
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.d(TAG, "Service onDestroy")
        handler.removeCallbacksAndMessages(null)
        usbDeviceReceiver?.let { unregisterReceiver(it) }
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
        Log.d(TAG, "K400+ attached: ${device.deviceName}, hasPermission=${usbManager.hasPermission(device)}")
        latestUsbDevice = device

        if (usbManager.hasPermission(device)) {
            sendCommandToDevice(device)
        } else {
            Log.d(TAG, "No USB permission — requesting")
            requestPermission(device)
            updateNotification()
        }
    }

    private fun handleDeviceDetached() {
        Log.d(TAG, "K400+ detached — stopping service")
        latestUsbDevice = null
        stopSelf()
    }

    private fun requestPermission(device: UsbDevice) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val permissionIntent = Intent(UsbPermissionReceiver.ACTION_USB_PERMISSION).apply {
            putExtra(UsbManager.EXTRA_DEVICE, device)
            setPackage(packageName)
        }
        val pendingIntent = PendingIntent.getBroadcast(this, 0, permissionIntent, flags)
        usbManager.requestPermission(device, pendingIntent)
    }

    /**
     * Reads the persisted preference and sends the corresponding HID command.
     */
    private fun sendCommandToDevice(device: UsbDevice) {
        val mediaKeysEnabled = prefs.getBoolean(PREF_MEDIA_KEYS_ENABLED, false)
        val command = if (mediaKeysEnabled) HidCommandHelper.COMMAND_MEDIA_DEFAULT else HidCommandHelper.COMMAND_FKEYS_DEFAULT
        val commandName = if (mediaKeysEnabled) "Media keys mode" else "F-keys mode"

        val connection = usbManager.openDevice(device)
        if (connection == null) {
            Log.e(TAG, "Failed to open device connection")
            showFeedback("Fn-Lock: failed to connect")
            return
        }

        val hidInterfaces = HidCommandHelper.getAllHidInterfaces(device)
        val winningInterface = HidCommandHelper.sendFnLockCommand(connection, hidInterfaces, command)
        connection.close()

        if (winningInterface >= 0) {
            Log.i(TAG, "Command SUCCESS on interface $winningInterface: $commandName")
            showFeedback("Fn-Lock set to $commandName")
        } else {
            Log.e(TAG, "Command FAILED on all interfaces")
            showFeedback("Fn-Lock: command failed")
        }
    }

    private fun flipPreferenceAndSend() {
        val current = prefs.getBoolean(PREF_MEDIA_KEYS_ENABLED, false)
        val newVal = !current
        prefs.edit().putBoolean(PREF_MEDIA_KEYS_ENABLED, newVal).commit()
        val commandName = if (newVal) "Media keys mode" else "F-keys mode"
        Log.d(TAG, "Toggled preference: $current -> $newVal")

        latestUsbDevice?.let { dev ->
            if (usbManager.hasPermission(dev)) {
                sendCommandToDevice(dev)
            } else {
                showFeedback("Fn-Lock: permission needed")
            }
        } ?: run {
            showFeedback("Fn-Lock set to $commandName")
        }
    }

    // -------------------------------------------------------------------------
    //  Notification
    // -------------------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val mainChannel = NotificationChannel(
                CHANNEL_ID,
                "Fn Lock Control",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent toggle for K400+ Fn-lock"
                setShowBadge(false)
            }
            nm.createNotificationChannel(mainChannel)
            val feedbackChannel = NotificationChannel(
                CHANNEL_FEEDBACK_ID,
                "Fn Lock Status",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Confirmation when Fn-Lock mode changes"
            }
            nm.createNotificationChannel(feedbackChannel)
        }
    }

    private fun buildNotification(): Notification {
        val mediaKeysEnabled = prefs.getBoolean(PREF_MEDIA_KEYS_ENABLED, false)
        val deviceConnected = latestUsbDevice != null

        val stateText = if (mediaKeysEnabled) "Media keys are default" else "F-keys are default"
        val connectionText = if (deviceConnected) "K400+ connected" else "K400+ not connected"

        val toggleIntent = Intent(ACTION_TOGGLE).setPackage(packageName)
        val toggleFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val togglePendingIntent = PendingIntent.getBroadcast(this, 1, toggleIntent, toggleFlags)

        val toggleLabel = if (mediaKeysEnabled) "Switch to F-keys" else "Switch to Media"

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

    private fun showFeedback(message: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val mediaKeysEnabled = prefs.getBoolean(PREF_MEDIA_KEYS_ENABLED, false)
        val stateText = if (mediaKeysEnabled) "Media keys are default" else "F-keys are default"

        val feedbackNotification = NotificationCompat.Builder(this, CHANNEL_FEEDBACK_ID)
            .setSmallIcon(R.drawable.ic_keyboard_settings)
            .setContentTitle(message)
            .setContentText("Fn-Lock: $stateText")
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        nm.notify(NOTIFICATION_FEEDBACK_ID, feedbackNotification)

        handler.postDelayed({ nm.cancel(NOTIFICATION_FEEDBACK_ID) }, 3000)

        // Toast backup
        handler.post {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
