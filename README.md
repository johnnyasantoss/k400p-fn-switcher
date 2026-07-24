# K400+ Fn Switcher for Android

A simple Android application to automatically set the Fn-lock state on a Logitech K400+ wireless keyboard.

## Introduction

This application provides a "set and forget" utility for Android users of the Logitech K400+ keyboard. By default, the top row of keys functions as special media keys. While Logitech provides a utility for Windows and macOS to switch these to standard F1-F12 keys, no such tool exists for Android.

## How It Works

When you plug in the K400+ Unifying receiver, the app automatically launches in the background, sends a HID command to set the keyboard to your preferred mode, and shows a persistent notification with a toggle to switch modes on the fly.

The HID report data and logic are based on the reverse-engineering work by [h8man/k400p-fn-lock-win](https://github.com/h8man/k400p-fn-lock-win).

### First-time setup (required)

**You must open the app manually at least once after installing.** This grants the USB device permission that Android requires for the app to communicate with the keyboard. Without this step, the auto-launch on plug-in will not work.

1. Install the app
2. **Open the app** (tap the icon) — Android will ask for USB device permission
3. Grant the permission
4. Done — from now on, plugging in the dongle will auto-set the keyboard mode

If you force-stop the app (via Settings or a task killer), you'll need to open it once again to re-enable auto-launch.

### Usage

- **Plug in** the Unifying receiver → keyboard is set to your saved mode automatically
- **Unplug** → the notification disappears
- **Toggle** via the persistent notification action button to switch between F-keys and Media keys
- **Toggle** via the app UI to set the default mode for next plug-in

## Building from Source

### Prerequisites
- Android Studio (latest stable recommended)
- Android SDK with API 36 (compileSdk)
- A device running Android 8.0 (API 26) or later with USB Host support

### Command Line Build
```bash
./gradlew assembleDebug      # Debug APK
./gradlew assembleRelease    # Release APK (requires signing)
./gradlew clean              # Clean build artifacts
```

### Running Tests
```bash
./gradlew test                    # Unit tests
./gradlew connectedAndroidTest    # Instrumented tests (requires device)
```

### Android Studio
1. Clone this repository
2. Open the project in Android Studio
3. Sync Project with Gradle Files
4. Run the 'app' configuration

## Supported Devices

| Device | Vendor ID | Product ID |
|--------|-----------|------------|
| Logitech K400 Plus Unifying Receiver | 0x046d | 0xc52b |

## Architecture

- **Single-activity** app with Jetpack Compose UI
- **Foreground service** (`FnLockService`) survives activity death — handles USB communication, notification, and mode toggling
- **Manifest-declared receiver** (`UsbPermissionReceiver`) catches USB permission grants and starts the service to send the command
- **SharedPreferences** (`mediaKeysEnabled`) for persisting Fn-lock preference — saved synchronously with `.commit()` so it's never lost
- **Persistent notification** with toggle action for switching modes without opening the app
- **Retry logic** — sends the HID command twice (at 500ms and 2s) after plug-in to ensure the keyboard receives it
- **USB Host API** with `controlTransfer` for HID commands on Interface 2 (class=3, subclass=0, protocol=0)

### Key technical details

- The K400+ cannot report its Fn-lock state back — the HID command is write-only. The app tracks the desired state locally and re-sends it on every plug-in.
- The HID command uses `controlTransfer(0x21, 0x09, 0x0210, interfaceId, 7BytesWithReportID, 7, 5000)` — the report ID must be included in the data buffer (unlike Linux hidraw which strips it).
- Android does not expose USB usage page/usage, so the app tries all HID interfaces (class=3) until one accepts the command.
- The foreground service uses `dataSync` type (not `connectedDevice`) because `connectedDevice` requires USB permission at FGS start, which fails on cold start.

## License

This project is licensed under The Unlicense. See the [LICENSE](LICENSE) file for details.
