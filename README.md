# K400+ Fn Switcher for Android

A simple Android application to automatically set the Fn-lock state on a Logitech K400+ wireless keyboard.

## Introduction

This application provides a "set and forget" utility for Android users of the Logitech K400+ keyboard. By default, the top row of keys functions as special media keys. While Logitech provides a utility for Windows and macOS to switch these to standard F1-F12 keys, no such tool exists for Android. This app fills that gap.

## How It Works

The app uses Android's USB Host API to communicate directly with the keyboard's Unifying wireless dongle. It listens for USB device connection events and sends a specially crafted HID report to set the Fn-lock state based on your saved preference.

The HID report data and logic are based on the reverse-engineering work by [h8man/k400p-fn-lock-win](https://github.com/h8man/k400p-fn-lock-win).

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
- **SharedPreferences** for persisting Fn-lock preference
- **BroadcastReceiver** for USB device attach/detach events
- **USB Host API** with `controlTransfer` for HID commands

## License

This project is licensed under The Unlicense. See the [LICENSE](LICENSE) file for details.
