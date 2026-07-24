package com.johnnyasantos.fnswitcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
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
import androidx.core.content.edit

class MainActivity : ComponentActivity() {

    private lateinit var usbManager: UsbManager
    private lateinit var sharedPreferences: SharedPreferences
    private var usbDeviceStateReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("FnSwitcher", "onCreate: Activity created.")
        sharedPreferences = getSharedPreferences("FnLockPrefs", MODE_PRIVATE)

        setContent {
            FnLockApp(sharedPreferences = sharedPreferences) { checked ->
                sharedPreferences.edit { putBoolean("fnLockState", checked) }
                val targetDevice = findTargetDevice()
                if (targetDevice != null && usbManager.hasPermission(targetDevice)) {
                    startServiceWithDevice(targetDevice)
                }
            }
        }

        usbManager = getSystemService(USB_SERVICE) as UsbManager
        setupUsbReceivers()
        requestNotificationPermission()
        checkForConnectedDevice()

        // If launched from USB_DEVICE_ATTACHED intent, start the foreground service
        val attachedDevice = extractUsbDevice(intent)
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED && attachedDevice != null) {
            Log.d("FnSwitcher", "Launched from USB_DEVICE_ATTACHED, starting service")
            startServiceWithDevice(attachedDevice)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            extractUsbDevice(intent)?.let {
                Log.d("FnSwitcher", "onNewIntent: USB_DEVICE_ATTACHED, starting service")
                startServiceWithDevice(it)
            }
        }
    }

    /**
     * Extracts the UsbDevice from a USB-related intent, or null if not present / not K400+.
     */
    private fun extractUsbDevice(intent: Intent?): UsbDevice? {
        if (intent == null) return null
        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
        return if (device != null && HidCommandHelper.isK400Plus(device)) device else null
    }

    /**
     * Starts the foreground service with the USB device, so the service can
     * send the HID command and show the persistent notification toggle.
     */
    private fun startServiceWithDevice(device: UsbDevice) {
        val serviceIntent = Intent(this, FnLockService::class.java).apply {
            action = FnLockService.ACTION_START
            putExtra(FnLockService.EXTRA_DEVICE, device)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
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
    }

    @Suppress("DEPRECATION")
    private fun handleUsbDeviceStateChange(intent: Intent?) {
        val action = intent?.action
        Log.d("FnSwitcher", "usbDeviceStateReceiver: Action: $action")
        if (action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            extractUsbDevice(intent)?.let {
                Log.d("FnSwitcher", "K400+ attached, starting service")
                startServiceWithDevice(it)
            }
        }
        // Detach is handled by the service if running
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
                Log.d("FnSwitcher", "Device found but no permission. Starting service to request...")
                startServiceWithDevice(device)
            } else {
                Log.d("FnSwitcher", "Device found, permission already granted.")
            }
        } ?: Log.d("FnSwitcher", "No K400+ device found connected on startup.")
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
                )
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
        if (requestCode == 101) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Log.d("FnSwitcher", "POST_NOTIFICATIONS permission granted by user.")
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
        checkForConnectedDevice()
    }

    override fun onPause() {
        super.onPause()
        Log.d("FnSwitcher", "onPause.")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d("FnSwitcher", "onDestroy: Unregistering receivers.")
        usbDeviceStateReceiver?.let { unregisterReceiver(it) }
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
