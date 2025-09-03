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
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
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
        sharedPreferences = getSharedPreferences("FnLockPrefs", Context.MODE_PRIVATE)

        setContent {
            FnLockApp(sharedPreferences)
        }

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        filter = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }

        usbReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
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
                    usbDevice?.let {
                        device = it
                        requestPermission(device)
                        onUsbHidDeviceConnected()
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED == action) {
                    Toast.makeText(context, "Device Detached", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }


    private fun onUsbHidDeviceConnected() {
        Toast.makeText(this, "Connected", Toast.LENGTH_SHORT).show()
        val isFnLockEnabled = sharedPreferences.getBoolean("fnLockState", false)

        val command = if (isFnLockEnabled) {
            byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00)
        } else {
            byteArrayOf(0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00)
        }

        // Ensure the device is not null and you have permission
        if (!usbManager.hasPermission(device)) {
            Toast.makeText(this, "Permission denied for device", Toast.LENGTH_SHORT).show()
            requestPermission(device) // Request permission if not granted
            return
        }

        val connection: UsbDeviceConnection? = usbManager.openDevice(device)

        if (connection == null) {
            Toast.makeText(this, "Failed to open device connection", Toast.LENGTH_SHORT).show()
            return
        }

        // You'll need to know which interface and endpoint to use.
        // This often comes from the device's documentation or by inspecting its descriptors.
        // For HID devices, it's often the first interface (index 0).
        val usbInterface: UsbInterface? = device.getInterface(0) // Assuming interface 0

        if (usbInterface == null) {
            Toast.makeText(this, "Could not get USB interface", Toast.LENGTH_SHORT).show()
            connection.close()
            return
        }

        // Claim the interface. This is necessary before sending/receiving data.
        if (!connection.claimInterface(usbInterface, true)) {
            Toast.makeText(this, "Could not claim interface", Toast.LENGTH_SHORT).show()
            connection.close()
            return
        }

        // Find the appropriate OUT endpoint.
        // For HID report sending, it might be an interrupt OUT endpoint.
        var outEndpoint: UsbEndpoint? = null
        for (i in 0 until usbInterface.endpointCount) {
            val endpoint = usbInterface.getEndpoint(i)
            if (endpoint.type == UsbConstants.USB_ENDPOINT_XFER_INT &&
                endpoint.direction == UsbConstants.USB_DIR_OUT
            ) {
                outEndpoint = endpoint
                break
            }
        }
        // As an alternative, for some HID devices, controlTransfer is used to send reports.
        // If using controlTransfer, you might not need to find an explicit OUT endpoint above.

        if (outEndpoint != null) {
            // Using bulkTransfer or interrupt transfer
            // The timeout is in milliseconds
            val bytesSent = connection.bulkTransfer(outEndpoint, command, command.size, 5000)
            if (bytesSent >= 0) {
                Toast.makeText(this, "Command sent ($bytesSent bytes)", Toast.LENGTH_SHORT).show()
                sendNotification(isFnLockEnabled)
            } else {
                Toast.makeText(this, "Error sending command", Toast.LENGTH_SHORT).show()
            }
        } else {
            // Fallback or primary method: Try using controlTransfer for HID SET_REPORT
            // For SET_REPORT (which is often what you do to send commands to HID devices):
            //   requestType: UsbConstants.USB_TYPE_CLASS | UsbConstants.USB_DIR_OUT | UsbConstants.USB_INTERFACE_RECIPIENT_INTERFACE (0x21)
            //   request: 0x09 (SET_REPORT for HID)
            //   value: (Report ID << 8) | Report Type (Output) -> (0x00 << 8) | 0x02 for output report if not using report IDs, or specific ID
            //   index: Interface number (e.g., usbInterface.id or 0)
            //   buffer: your command
            //   length: command.size
            //   timeout: 5000
            //
            // The exact values for requestType, request, value, and index depend on your specific device's HID report descriptor
            // and how it expects to receive commands.
            // The command byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00) looks like a HID report.
            // You might need to prepend a Report ID if your device uses them.
            // A common value for `value` when sending an output report is 0x0200 (Report Type Output, Report ID 0).
            // If your command already includes a Report ID as the first byte, it might be 0x0200 + report_id.

            val requestType =
                0x21 // UsbConstants.USB_TYPE_CLASS | UsbConstants.USB_DIR_OUT | UsbConstants.USB_INTERFACE_RECIPIENT_INTERFACE
            val request = 0x09     // HID SET_REPORT
            val value =
                0x0200     // Report Type: Output, Report ID: 0 (Adjust if your device uses specific report IDs)
            val interfaceIndex = usbInterface.id // or simply 0 if it's the first interface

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
                Toast.makeText(
                    this,
                    "Command sent via controlTransfer ($bytesSent bytes)",
                    Toast.LENGTH_SHORT
                ).show()
                sendNotification(isFnLockEnabled)
            } else {
                Toast.makeText(
                    this,
                    "Error sending command via controlTransfer, code: $bytesSent",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        connection.releaseInterface(usbInterface)
        connection.close()
    }

    private fun sendNotification(isFnLockEnabled: Boolean) {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1
                )
            }
            return
        }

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

    companion object {
        const val ACTION_USB_PERMISSION = "com.johnnyasantos.fnswitcher.USB_PERMISSION"
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FnLockApp(sharedPreferences: SharedPreferences) {
    var isFnLockEnabled by remember {
        mutableStateOf(sharedPreferences.getBoolean("fnLockState", false))
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(id = R.string.app_name)) }, // Use your app_name string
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
                .padding(16.dp), // Overall padding for content
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center // Center content vertically
        ) {

            Icon(
                painter = painterResource(id = R.drawable.ic_keyboard_settings), // Replace with your app icon
                contentDescription = stringResource(R.string.app_icon_description),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.height(64.dp) // Adjust size as needed
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.app_title_long), // More descriptive title
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.app_description_main),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp), // More padding for description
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
                        modifier = Modifier.weight(1f), // Allow text to take available space
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Switch(
                        checked = isFnLockEnabled,
                        onCheckedChange = { checked ->
                            isFnLockEnabled = checked
                            sharedPreferences.edit { putBoolean("fnLockState", checked) }
                            // Optionally: Trigger the USB command send here if the device is connected
                            // This might require passing a lambda from MainActivity or using a ViewModel
                        },
                        thumbContent = if (isFnLockEnabled) {
                            {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_done), // Example icon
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

    FnLockApp(previewSharedPreferences)
}
