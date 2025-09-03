package com.johnnyasantos.fnswitcher

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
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
    private lateinit var filter: IntentFilter
    private lateinit var usbReceiver: BroadcastReceiver
    private lateinit var device: UsbDevice
    private lateinit var sharedPreferences: SharedPreferences
    private val CHANNEL_ID = "FnLockNotificationChannel"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("FnSwitcher", "onCreate: Activity created.")
        sharedPreferences = getSharedPreferences("FnLockPrefs", Context.MODE_PRIVATE)

        setContent {
            FnLockApp(sharedPreferences) { checked ->
                sharedPreferences.edit { putBoolean("fnLockState", checked) }
                val targetDevice = findTargetDevice()
                if (targetDevice != null) {
                    onUsbHidDeviceConnected(targetDevice)
                } else {
                    Toast.makeText(this, "Keyboard not connected.", Toast.LENGTH_SHORT).show()
                }
            }
        }

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }

        usbReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                Log.d("FnSwitcher", "onReceive: Broadcast received. Action: ${intent?.action}")
                val action = intent?.action
                if (UsbManager.ACTION_USB_DEVICE_ATTACHED == action) {
                    val usbDevice: UsbDevice? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(
                                UsbManager.EXTRA_DEVICE,
                                UsbDevice::class.java
                            )
                        } else {
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        }
                    usbDevice?.let { connectedDevice ->
                        Log.d(
                            "FnSwitcher",
                            "onReceive: USB device attached. DeviceName: ${connectedDevice.deviceName}, VendorId: ${connectedDevice.vendorId}, ProductId: ${connectedDevice.productId}"
                        )

                        onUsbHidDeviceConnected(connectedDevice)
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED == action) {
                    Toast.makeText(context, "Device Detached", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }


    private fun onUsbHidDeviceConnected(connectedDevice: UsbDevice) {
        Log.d(
            "FnSwitcher",
            "onUsbHidDeviceConnected: Attempting to connect to HID device: ${connectedDevice.deviceName}."
        )
        Toast.makeText(this, "Connected", Toast.LENGTH_SHORT).show()
        val isFnLockEnabled = sharedPreferences.getBoolean("fnLockState", false)

        val command = if (isFnLockEnabled) {
            Log.d("FnSwitcher", "onUsbHidDeviceConnected: Preparing command to enable Fn-lock.")
            byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00) // Re-added 0x10
        } else {
            Log.d("FnSwitcher", "onUsbHidDeviceConnected: Preparing command to disable Fn-lock.")
            byteArrayOf(0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00) // Re-added 0x10
        }

        val reportId = 0x10

        if (!usbManager.hasPermission(connectedDevice)) {
            Log.d(
                "FnSwitcher",
                "onUsbHidDeviceConnected: Permission denied for device. Requesting permission."
            )
            requestPermission(connectedDevice)
            return
        }
        Log.d("FnSwitcher", "onUsbHidDeviceConnected: Permission granted for device.")

        val connection: UsbDeviceConnection? = usbManager.openDevice(connectedDevice)

        if (connection == null) {
            Log.e("FnSwitcher", "onUsbHidDeviceConnected: Failed to open device connection.")
            Toast.makeText(this, "Failed to open device connection", Toast.LENGTH_SHORT).show()
            return
        }
        Log.d("FnSwitcher", "onUsbHidDeviceConnected: Device connection opened.")


        for (i in 0 until connectedDevice.interfaceCount) {
            val usbInterface: UsbInterface? = connectedDevice.getInterface(i)
            Log.d("FnSwitcher", "Interface $i: ${usbInterface.toString()}")

            if (usbInterface == null) {
                Toast.makeText(this, "Could not get USB interface", Toast.LENGTH_SHORT).show()
                continue
            }

            if (!connection.claimInterface(usbInterface, true)) {
                Toast.makeText(this, "Could not claim interface", Toast.LENGTH_SHORT).show()
                continue
            }

            // From SO post: use controlTransfer for single-endpoint devices
            val requestType = 0x21 // HID class-specific request to an interface
            val request = 0x09 // SET_REPORT
            val value = 0x0200 // Report type (output) and report ID (0)
            val interfaceIndex = usbInterface.id

            val bytesSent = connection.controlTransfer(
                requestType,
                request,
                value,
                interfaceIndex,
                command,
                command.size,
                5000
            )

            if (bytesSent >= 0) {
                Log.d(
                    "FnSwitcher",
                    "onUsbHidDeviceConnected: Control transfer successful on interface $i. Bytes sent: $bytesSent"
                )
                Toast.makeText(
                    this,
                    "Command sent via controlTransfer ($bytesSent bytes)",
                    Toast.LENGTH_SHORT
                ).show()
                sendNotification(isFnLockEnabled)
                connection.releaseInterface(usbInterface)
                connection.close()
                return
            } else {
                Log.e(
                    "FnSwitcher",
                    "onUsbHidDeviceConnected: Error sending command via controlTransfer on interface $i. Bytes sent: $bytesSent"
                )
            }

            connection.releaseInterface(usbInterface)
        }
        connection.close()
    }

    private fun sendNotification(isFnLockEnabled: Boolean) {
        Log.d(
            "FnSwitcher",
            "sendNotification: Preparing to send notification. FnLockEnabled: $isFnLockEnabled"
        )
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            val notificationManager = NotificationManagerCompat.from(this)
            val title = "K400+ Fn-Lock Set"
            val text =
                if (isFnLockEnabled) "Fn-lock enabled for media keys." else "Fn-lock disabled for media keys."

            val builder = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)

            notificationManager.notify(1, builder.build())
        } else {
            Log.d("FnSwitcher", "sendNotification: Notification permission not granted.")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Fn Lock Notifications"
            val descriptionText = "Notifications for Fn Lock status"
            val importance = NotificationManager.IMPORTANCE_DEFAULT
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager: NotificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onResume() {
        super.onResume()
        Log.d("FnSwitcher", "onResume: Registering USB receiver and checking devices.")
        registerReceiver(usbReceiver, filter)
        checkConnectedDevices()
        createNotificationChannel()
        requestNotificationPermission()
    }

    override fun onPause() {
        super.onPause()
        Log.d("FnSwitcher", "onPause: Unregistering USB receiver.")
        unregisterReceiver(usbReceiver)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1
                )
            }
        }
    }

    private fun checkConnectedDevices() {
        Log.d("FnSwitcher", "checkConnectedDevices: Checking for already connected devices.")
        val deviceList = usbManager.deviceList
        for (device in deviceList.values) {
            if (device.vendorId == 0x046d && device.productId == 0xc52b) {
                Log.d(
                    "FnSwitcher",
                    "checkConnectedDevices: Found target device."
                )
                if (!usbManager.hasPermission(device)) {
                    Log.d("FnSwitcher", "checkConnectedDevices: Requesting permission for device.")
                    requestPermission(device)
                    // Do NOT call onUsbHidDeviceConnected here to prevent loop if permission is not granted immediately
                } else {
                    Log.d(
                        "FnSwitcher",
                        "checkConnectedDevices: Permission already granted. Proceeding with connection."
                    )
                    // onUsbHidDeviceConnected(device) // Removed to prevent loop on resume
                }
            }
        }
    }

    private fun requestPermission(device: UsbDevice) {
        Log.d(
            "FnSwitcher",
            "requestPermission: Requesting USB permission for device: ${device.deviceName}"
        )

        if (usbManager.hasPermission(device)) {
            Log.d(
                "FnSwitcher",
                "requestPermission: Permission already granted for device: ${device.deviceName}"
            )
            return
        }

        val permissionIntent =
            PendingIntent.getBroadcast(
                this,
                0,
                Intent(ACTION_USB_PERMISSION),
                PendingIntent.FLAG_IMMUTABLE
            )
        usbManager.requestPermission(device, permissionIntent)
        Toast.makeText(this, "Device Attached, Awaiting Permission", Toast.LENGTH_SHORT).show()
    }

    private fun findTargetDevice(): UsbDevice? {
        Log.d("FnSwitcher", "findTargetDevice: Searching for K400+ device.")
        val deviceList = usbManager.deviceList
        for (device in deviceList.values) {
            if (device.vendorId == 0x046d && device.productId == 0xc52b) {
                Log.d("FnSwitcher", "findTargetDevice: K400+ device found: ${device.deviceName}")
                return device
            }
        }
        Log.d("FnSwitcher", "findTargetDevice: K400+ device not found.")
        return null
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.johnnyasantos.fnswitcher.USB_PERMISSION"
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
