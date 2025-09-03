# K400+ Fn Switcher for Android

A simple Android application to automatically set the Fn-lock state on a Logitech K400+ wireless keyboard.

## Introduction

This application provides a "set and forget" utility for Android users of the Logitech K400+ keyboard. By default, the top row of keys functions as special media keys. While Logitech provides a utility for Windows and macOS to switch these to standard F1-F12 keys, no such tool exists for Android. This app fills that gap.

## How It Works

The app uses Android's USB Host API to communicate directly with the keyboard's Unifying wireless dongle. It listens for the USB device connection and then sends a specially crafted HID report to the dongle to set the Fn-lock state based on your saved preference.

The specific HID report data and logic are based on the excellent reverse-engineering work done by `h8man` for their C-based Windows utility, available here: [h8man/k400p-fn-lock-win](https://github.com/h8man/k400p-fn-lock-win).

## Building from Source

1.  Clone this repository.
2.  Open the project in Android Studio.
3.  The project should build and run without any special configuration.

## License

This project is licensed under The Unlicense. See the `LICENSE` file for details.
