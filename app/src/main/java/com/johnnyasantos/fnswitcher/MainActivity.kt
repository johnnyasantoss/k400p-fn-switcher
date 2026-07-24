package com.johnnyasantos.fnswitcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit

class MainActivity : ComponentActivity() {

    private lateinit var usbManager: UsbManager
    private lateinit var sharedPreferences: SharedPreferences
    private val channelId = "FnLockNotificationChannel"
    private var usbDeviceStateReceiver: BroadcastReceiver? = null
    private var usbPermissionReceiver: BroadcastReceiver? = null
    private var permissionPendingIntent: PendingIntent? = null

    companion object {
        private const val ACTION_USB_PERMISSION = "com.johnnyasantos.fnswitcher.USB_PERMISSION"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("FnSwitcher", "onCreate: Activity created.")
        sharedPreferences = getSharedPreferences("FnLockPrefs", MODE_PRIVATE)

        setContent {
            FnLockApp(sharedPreferences = sharedPreferences) { checked ->
                // This lambda is called when the switch state changes in FnLockApp
                sharedPreferences.edit { putBoolean("fnLockState", checked) }
                // Attempt to send command immediately if a device is connected and has permission
                val targetDevice = findTargetDevice()
                if (targetDevice != null) {
                    if (usbManager.hasPermission(targetDevice)) {
                        onUsbHidDeviceConnected(targetDevice)
                    } else {
                        // If no permission, the broadcast receiver for permission will handle it
                        // or if the user plugs it in again.
                        // Optionally, you could re-trigger requestPermission here if desired,
                        // but it might lead to repeated dialogs if the user previously denied.
                        Toast.makeText(
                            this,
                            "Keyboard connected, but permission pending.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    Toast.makeText(
                        this,
                        "Keyboard not connected to apply setting.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        usbManager = getSystemService(USB_SERVICE) as UsbManager
        setupUsbReceivers()
        createNotificationChannel() // Create channel on startup
        requestNotificationPermission() // Request perm on startup

        checkForConnectedDevice() // Check on startup
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun setupUsbReceivers() {
        usbDeviceStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                handleUsbDeviceStateChange(intent)
            }
        }
        val deviceFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbDeviceStateReceiver, deviceFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(usbDeviceStateReceiver, deviceFilter)
        }

        usbPermissionReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                handleUsbPermissionResult(intent)
            }
        }
        val permissionFilter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbPermissionReceiver, permissionFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(usbPermissionReceiver, permissionFilter)
        }
    }

    @Suppress("DEPRECATION")
    private fun handleUsbDeviceStateChange(intent: Intent?) {
        val action = intent?.action
        Log.d("FnSwitcher", "usbDeviceStateReceiver: Action: $action")
        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent?.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

        device?.let {
            if (HidCommandHelper.isK400Plus(it)) {
                if (UsbManager.ACTION_USB_DEVICE_ATTACHED == action) {
                    Log.d("FnSwitcher", "K400+ attached: ${it.deviceName}")
                    if (usbManager.hasPermission(it)) {
                        Log.d("FnSwitcher", "Permission already granted.")
                        onUsbHidDeviceConnected(it)
                    } else {
                        Log.d("FnSwitcher", "Requesting permission.")
                        requestUsbPermission(it)
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED == action) {
                    Log.d("FnSwitcher", "K400+ detached: ${it.deviceName}")
                    Toast.makeText(this, "K400+ Keyboard Detached", Toast.LENGTH_SHORT).show()
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED == action) {
                Log.d(
                    "FnSwitcher",
                    "Non-target USB device attached: ${device.deviceName} VID: ${device.vendorId} PID: ${device.productId}"
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun handleUsbPermissionResult(intent: Intent) {
        if (ACTION_USB_PERMISSION == intent.action) {
            synchronized(this) { // Good practice for broadcast receivers
                val device: UsbDevice? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                device?.let {
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        Log.d(
                            "FnSwitcher",
                            "Permission granted for ${it.deviceName} via broadcast."
                        )
                        if (HidCommandHelper.isK400Plus(it)) {
                            onUsbHidDeviceConnected(it)
                        }
                    } else {
                        Log.e("FnSwitcher", "Permission denied for ${it.deviceName}.")
                        Toast.makeText(this, "Permission denied for K400+", Toast.LENGTH_LONG)
                            .show()
                    }
                }
            }
        }
    }


    private fun requestUsbPermission(device: UsbDevice) {
        Log.d("FnSwitcher", "Requesting USB permission for: ${device.deviceName}")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        permissionPendingIntent =
            PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERMISSION).apply {
                // Optional: add the device to the intent if needed in the receiver,
                // though EXTRA_DEVICE is already added by the system for the permission broadcast.
                // putExtra(UsbManager.EXTRA_DEVICE, device)
            }, flags)
        usbManager.requestPermission(device, permissionPendingIntent)
    }

    private fun findTargetDevice(): UsbDevice? {
        val deviceList: HashMap<String, UsbDevice> = usbManager.deviceList
        return deviceList.values.find { device -> HidCommandHelper.isK400Plus(device) }
    }


    private fun checkForConnectedDevice() {
        Log.d("FnSwitcher", "Checking for currently connected K400+ devices...")
        val targetDevice = findTargetDevice()
        targetDevice?.let { device ->
            Log.d("FnSwitcher", "Found K400+ device: ${device.deviceName}")
            if (!usbManager.hasPermission(device)) {
                Log.d("FnSwitcher", "Device found but no permission. Requesting...")
                requestUsbPermission(device)
            } else {
                Log.d("FnSwitcher", "Device found, permission already granted. Not auto-sending (user can toggle).")
            }
        } ?: Log.d("FnSwitcher", "No K400+ device found connected on startup.")
    }


    private fun onUsbHidDeviceConnected(connectedDevice: UsbDevice) {
        Log.d("FnSwitcher", "onUsbHidDeviceConnected for: ${connectedDevice.deviceName}")
        Toast.makeText(this, "K400+ Connected", Toast.LENGTH_SHORT).show()

        val isFnLockEnabled = sharedPreferences.getBoolean("fnLockState", false)
        Log.d("FnSwitcher", "Current FnLock state from SharedPreferences: $isFnLockEnabled")

        val command = HidCommandHelper.getCommand(isFnLockEnabled)
        val commandName = if (isFnLockEnabled) "Function Keys (Fn-Lock ON)" else "Media Keys (Fn-Lock OFF)"
        Log.d("FnSwitcher", "Preparing command for $commandName: ${command.joinToString { "0x${(it.toInt() and 0xFF).toString(16).padStart(2, '0')}" }}")

        val connection: UsbDeviceConnection? = usbManager.openDevice(connectedDevice)
        if (connection == null) {
            Log.e("FnSwitcher", "Failed to open device connection.")
            Toast.makeText(this, "Failed to open K400+ connection", Toast.LENGTH_SHORT).show()
            return
        }
        Log.d("FnSwitcher", "Device connection opened.")

        val hidInterfaces = HidCommandHelper.getAllHidInterfaces(connectedDevice)
        if (hidInterfaces.isEmpty()) {
            Log.e("FnSwitcher", "No HID interfaces found on device.")
            Toast.makeText(this, "K400+: no HID interface found", Toast.LENGTH_LONG).show()
            connection.close()
            return
        }

        val winningInterface = HidCommandHelper.sendFnLockCommand(connection, hidInterfaces, command)

        connection.close()
        Log.d("FnSwitcher", "Device connection closed.")

        if (winningInterface >= 0) {
            Log.i("FnSwitcher", "Control transfer SUCCESS on interface $winningInterface. $commandName")
            Toast.makeText(this, "K400+ Fn-Lock set to $commandName (iface $winningInterface)", Toast.LENGTH_LONG).show()
            sendNotification(isFnLockEnabled)
        } else {
            Log.e("FnSwitcher", "Failed to send command to ANY HID interface.")
            Toast.makeText(this, "K400+: command failed on all interfaces", Toast.LENGTH_LONG).show()
        }
    }


    private fun sendNotification(isFnLockEnabled: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.d("FnSwitcher", "Notification permission not granted for Android 13+.")
            // Optionally, prompt user again or guide them to settings
            return
        }

        val notificationManager = NotificationManagerCompat.from(this)
        val title = "K400+ Fn-Lock Updated"
        val text =
            if (isFnLockEnabled) "Media keys are now default." else "Standard F-keys are now default."

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_keyboard_settings)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVibrate(longArrayOf(0, 300, 100, 300))
            .setAutoCancel(true)

        try {
            notificationManager.notify(1, builder.build())
            Log.d("FnSwitcher", "Notification sent.")
        } catch (e: Exception) {
            Log.e("FnSwitcher", "Error sending notification", e)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Fn Lock Status" // More descriptive
            val descriptionText = "Notifications for Logitech K400+ Fn Lock status changes"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(channelId, name, importance).apply {
                description = descriptionText
            }
            val notificationManager: NotificationManager =
                getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
            Log.d("FnSwitcher", "Notification channel created/ensured.")
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.d("FnSwitcher", "Requesting POST_NOTIFICATIONS permission.")
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                ) // Use a unique request code
            } else {
                Log.d("FnSwitcher", "POST_NOTIFICATIONS permission already granted.")
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101) { // Check for notification permission request
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Log.d("FnSwitcher", "POST_NOTIFICATIONS permission granted by user.")
                // You could re-send a pending notification if appropriate, or just log
            } else {
                Log.d("FnSwitcher", "POST_NOTIFICATIONS permission denied by user.")
                Toast.makeText(
                    this,
                    "Notifications disabled. Fn-Lock status updates won't be shown.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }


    override fun onResume() {
        super.onResume()
        Log.d("FnSwitcher", "onResume: (Re)Checking for devices and ensuring permissions.")
        // Receivers are registered in onCreate now
        // If you were registering them here, you'd also unregister in onPause
        checkForConnectedDevice() // Good to check again on resume
    }

    override fun onPause() {
        super.onPause()
        Log.d("FnSwitcher", "onPause.")
        // If receivers were registered in onResume, unregister here.
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d("FnSwitcher", "onDestroy: Unregistering receivers and canceling PendingIntent.")
        permissionPendingIntent?.cancel()
        usbDeviceStateReceiver?.let { unregisterReceiver(it) }
        usbPermissionReceiver?.let { unregisterReceiver(it) }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FnLockApp(sharedPreferences: SharedPreferences, onToggleChanged: (Boolean) -> Unit) {
    var isFnLockEnabled by remember {
        mutableStateOf(sharedPreferences.getBoolean("fnLockState", false))
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(id = R.string.app_name)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            Icon(
                painter = painterResource(id = R.drawable.ic_keyboard_settings),
                contentDescription = stringResource(R.string.app_icon_description),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.height(64.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.app_title_long),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.app_description_main),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(32.dp))

            ElevatedCard(
                modifier = Modifier.padding(horizontal = 16.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.fn_lock_toggle_label),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Switch(
                        checked = isFnLockEnabled,
                        onCheckedChange = { checked ->
                            isFnLockEnabled = checked
                            sharedPreferences.edit { putBoolean("fnLockState", checked) }
                            onToggleChanged(checked)
                        },
                        thumbContent = if (isFnLockEnabled) {
                            {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_done),
                                    contentDescription = stringResource(R.string.fn_lock_enabled_desc),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else {
                            null
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = if (isFnLockEnabled) stringResource(R.string.fn_lock_status_enabled)
                else stringResource(R.string.fn_lock_status_disabled),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}


@Preview(showBackground = true)
@Composable
fun DefaultPreview() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val previewSharedPreferences = remember {
        context.getSharedPreferences("PreviewFnLockPrefs", Context.MODE_PRIVATE).apply {
            edit { clear() }
        }
    }

    FnLockApp(previewSharedPreferences) { _ ->
        // Do nothing for preview
    }
}
