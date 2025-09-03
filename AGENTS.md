# AGENTS.md

This file provides guidance to agents when working with code in this repository.

## Core Functionality

This application is designed to toggle the Fn-lock feature on a Logitech K400 Plus wireless keyboard. It has a dual-trigger mechanism:
1.  **Automatic:** It sends the HID command automatically when the USB device is attached, based on the user's saved preference.
2.  **Manual:** It sends the HID command if the user toggles the switch in the UI while the device is connected.

## Architecture

-   The app is a single-activity application built with **Jetpack Compose**.
-   User preference for the Fn-lock state is stored in **`SharedPreferences`**.
-   A **`BroadcastReceiver`** listens for the `android.hardware.usb.action.USB_DEVICE_ATTACHED` intent to trigger the automatic command sending.
-   The UI toggle serves as both the configuration method for the user's preference and as a manual trigger.

## Information

-   **USB Device Target:** The app is hardcoded to work exclusively with the Logitech K400 Plus keyboard, identified by `vendor-id="0x046d"` and `product-id="0xc52b"`. This is defined in `app/src/main/res/xml/usb_device_filter.xml`.
-   **HID Commands:** The app uses raw HID commands to communicate with the keyboard. The correct and only working method to send these is via `controlTransfer`.
    -   **Enable Fn-Lock:** `byteArrayOf(0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00)`
    -   **Disable Fn-Lock:** `byteArrayOf(0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00)`
-   **Permissions:** The app requires `POST_NOTIFICATIONS` for Android 13+ to show the confirmation notification. USB Host permissions are handled via the `USB_DEVICE_ATTACHED` intent filter and runtime requests.
