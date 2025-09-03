# K400+ Fn Switcher for Android

A simple Android application to toggle the Fn-lock state on a Logitech K400+ wireless keyboard.

## Introduction

This application provides a much-needed utility for Android users of the Logitech K400+ keyboard. By default, the top row of keys functions as special media keys. While Logitech provides a utility for Windows and macOS to switch these to standard F1-F12 keys, no such tool exists for Android. This app fills that gap.

## Features

*   Toggle the Fn-key state between standard F-keys (F1-F12) and special media keys.

## How It Works

The app uses Android's USB Host API to communicate directly with the keyboard's Unifying wireless dongle. It sends a specially crafted HID report to the dongle to toggle the Fn-lock state.

The specific HID report data and logic are based on the excellent reverse-engineering work done by `h8man` for their C-based Windows utility, available here: [h8man/k400p-fn-lock-win](https://github.com/h8man/k400p-fn-lock-win).

## Usage

1.  Install the application on your Android device.
2.  Connect your Logitech K400+ keyboard's USB dongle to your device. You may need a USB-OTG adapter for this.
3.  Open the app and use the on-screen switch to toggle the Fn-key state.

## Building from Source

1.  Clone this repository.
2.  Open the project in Android Studio.
3.  The project should build and run without any special configuration.

## License

This project is licensed under The Unlicense. See the `LICENSE` file for details.