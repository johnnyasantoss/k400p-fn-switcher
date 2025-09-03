package com.example.k400fnswitcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import benlypan.UsbHidDevice

class MainActivity : AppCompatActivity() {

    private lateinit var usbManager: UsbManager
    private lateinit var filter: IntentFilter
    private lateinit var usbReceiver: BroadcastReceiver
    private lateinit var device: UsbHidDevice

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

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

        // Initialize the toggle switch
        val toggleSwitch: Switch = findViewById(R.id.toggleSwitch)
        toggleSwitch.setOnCheckedChangeListener { _, isChecked ->
            val command = if (isChecked) {
                byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00) // F-keys on
            } else {
                byteArrayOf(0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00) // F-keys off
            }
            device.write(command)
        }
    }

    override fun onResume() {
        super.onResume()
        registerReceiver(usbReceiver, filter)
        checkConnectedDevices()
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

    private fun onUsbHidDeviceConnected() {
        Toast.makeText(this, "Connected", Toast.LENGTH_SHORT).show()
        // Enable the toggle switch here if needed
    }

    private fun onUsbHidDeviceConnectFailed() {
        Toast.makeText(this, "Connection Error", Toast.LENGTH_SHORT).show()
        // Disable the toggle switch here if needed
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.example.k400fnswitcher.USB_PERMISSION"
    }
}