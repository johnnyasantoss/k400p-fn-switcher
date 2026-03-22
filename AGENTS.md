# AGENTS.md

This file provides guidance to agents working with code in this repository.

## Core Functionality

This application toggles the Fn-lock feature on a Logitech K400 Plus wireless keyboard via USB HID commands. It has a dual-trigger mechanism:
1. **Automatic:** Sends HID command when USB device is attached, based on saved preference
2. **Manual:** Sends HID command when user toggles the UI switch while device is connected

## Build Commands

### Gradle Tasks
```bash
# Build
./gradlew assembleDebug          # Debug APK
./gradlew assembleRelease        # Release APK (requires signing config)

# Clean & Rebuild
./gradlew clean
./gradlew assembleDebug

# Unit Tests
./gradlew test                           # All unit tests
./gradlew test --tests "com.example.*"   # Single test class
./gradlew test --tests "*TestClass"      # By class name pattern
./gradlew test --tests "*TestMethod"     # Single test method

# Instrumented Tests (requires device/emulator)
./gradlew connectedAndroidTest           # All instrumented tests
./gradlew connectedAndroidTest --tests "*TestClass"  # Single class

# Info
./gradlew tasks                          # List all available tasks
./gradlew dependencies                   # Show dependency tree
```

### Android Studio
- Sync Project with Gradle Files (button in toolbar)
- Run 'app' configuration for debug builds
- Use "Run Tests" gutter icons for single test execution

## Code Style Guidelines

### EditorConfig
```properties
indent_style = space
indent_size = 4
end_of_line = lf
charset = utf-8
trim_trailing_whitespace = true
insert_final_newline = true
```

### Kotlin Conventions

| Element | Convention | Example |
|---------|------------|---------|
| Package names | lowercase, reverse domain | `com.johnnyasantos.fnswitcher` |
| Class names | PascalCase | `MainActivity`, `UsbDeviceHelper` |
| Function names | camelCase | `onCreate()`, `findTargetDevice()` |
| Private members | camelCase with `_` prefix | `_usbManager`, `_checked` |
| Constants | SCREAMING_SNAKE_CASE | `K400P_VENDOR_ID` |
| Companion object constants | private const val | `private const val ACTION_USB_PERMISSION = "..."` |
| Composable functions | PascalCase, noun-prefixed | `FnLockApp()`, `DefaultPreview()` |

### Compose Guidelines
- Use `@OptIn` for experimental APIs with clear justification
- Use `@Preview(showBackground = true)` for preview functions
- Apply `ExperimentalMaterial3Api` for Material3 TopAppBar and similar
- Modifier chain order: `Modifier.then()` pattern for readability
- Keep Composables pure when possible (no side effects in content lambda)

### Import Organization
```
android.* imports          # Android framework
androidx.* imports        # AndroidX libraries
com.google.* imports       # Material, etc.
kotlin.* imports          # Kotlin stdlib
kotlinx.* imports         # Kotlin extensions
[blank line]
*, ** imports             # Relative project imports
```

### Error Handling
- Always handle nullable types explicitly (`?.let`, `?: run`, `if (x == null) return`)
- Log errors with `Log.e(tag, message, throwable)`
- Show user feedback via `Toast` for recoverable errors
- Use `try-catch` for resource operations that may fail
- Do not swallow exceptions silently

### Annotation Usage
- `@SuppressLint` - for Android lint warnings with explanation
- `@Suppress("DEPRECATION")` - for deprecated Java methods being overridden
- `@OptIn` - for experimental Kotlin/Compose APIs
- `@Composable` - mandatory for Composable functions
- `@Preview` - for preview functions (requires `@Composable`)

## Architecture

- **Single-activity** application with Jetpack Compose UI
- **SharedPreferences** for persisting user's Fn-lock preference
- **BroadcastReceiver** listens for `USB_DEVICE_ATTACHED/DETACHED` intents
- **UI toggle** serves as both preference configuration and manual trigger

## USB/HID Technical Details (from h8man/k400p-fn-lock-win)

### Device Identification
| Parameter | Value | Source |
|-----------|-------|--------|
| Vendor ID (VID) | `0x046d` | Logitech |
| Product ID (PID) | `0xc52b` | K400 Plus Unifying receiver |
| Target Usage | `1` | C implementation |
| Target Usage Page | `65280` (0xFF00) | Vendor-defined HID page |

### HID Commands (7 bytes)
```
Fn-Lock ON (F-keys default):   {0x10, 0x01, 0x09, 0x19, 0x00, 0x00, 0x00}
Fn-Lock OFF (Media default):  {0x10, 0x01, 0x09, 0x18, 0x01, 0x00, 0x00}
```
- Byte 0: Report ID (`0x10`)
- Bytes 1-6: Command data

### controlTransfer Parameters
| Parameter | Value | Meaning |
|-----------|-------|---------|
| `requestType` | `0x21` | HOST→DEVICE (0x0) \| HID (0x01) \| INTERFACE (0x02) |
| `request` | `0x09` | SET_REPORT (HID specific) |
| `wValue` | `0x0210` | (reportType=2 << 8) \| reportID=0x10 |
| `wIndex` | interface ID | The HID interface ID |
| `data` | 6 bytes | Command without Report ID |
| `timeout` | 5000ms | Standard timeout |

### Finding the Correct Interface
- HID interfaces have class = `USB_CLASS_HID` (3)
- K400+ typically has 3 interfaces:
  - Interface 0: Keyboard (class 3, subclass 1, protocol 1)
  - Interface 1: HID interface for vendor commands (class 3, subclass 0, protocol 0)
  - Interface 2: Mouse/Touchpad (class 3, subclass 1, protocol 2)
- **Target**: Interface with class=3, subclass=0, protocol=0

## Git Workflow

### Branch Naming
- `feature/*` - new features (e.g., `feature/add-settings-screen`)
- `fix/*` - bug fixes (e.g., `fix/usb-permission-crash`)
- `refactor/*` - code improvements

### Commits
- Use imperative mood: "Add feature" not "Added feature"
- Keep commits focused and small
- Reference issues when applicable

### Pull Requests
- Create PR against `main` branch
- Ensure all tests pass before requesting review
- Describe *why* changes were made, not just *what*

## Dependencies

Managed via `gradle/libs.versions.toml` (version catalog):
- **AGP**: 8.13.0
- **Kotlin**: 2.2.10
- **Compose BOM**: 2025.08.01
- **compileSdk/targetSdk**: 36
- **minSdk**: 24
- **Java Target**: 11

## Permissions

- `POST_NOTIFICATIONS` - Android 13+ notification support
- USB Host permissions handled via intent filter and runtime requests
- No special network permissions required

## Important Implementation Notes

1. The USB device filter is defined in `app/src/main/res/xml/usb_device_filter.xml`
2. Only `controlTransfer` works for sending HID commands to this device
3. The HID interface must be claimed before sending commands
4. Always release the interface and close the connection when done
5. Check `hasPermission()` before attempting to open device
