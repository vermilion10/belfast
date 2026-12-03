# Belfast Server for Android

An Android app that runs the Belfast server on a phone, so other devices on the same network can play on it without a PC.

## Features

- Runs Belfast as a foreground service, with a notification and a Stop action. It keeps a wake lock and a Wi-Fi lock while running.
- Bundles the EN game data and extracts it on first start or when a new build changes it.
- Shows the address clients should connect to, plus a live server log.
- Has a console for common admin tasks (giving resources, ships and items, mail, kicking, unlocking the cruise pass) with a built-in cheatsheet of its commands. It talks to the local admin panel, so it works whether or not the panel is open to other devices.
- Opens the admin panel on `http://127.0.0.1:8081`. It can optionally be reachable from other devices, which requires a password.
- Imports and exports the server database, so an account can move between this app and a PC server.
- Checks this repository's releases for newer builds and offers to download them.

## Requirements

- Android 8.0 or later on an arm64 device.
- Clients redirect the game's gateway (`blhxusgate.yo-star.com`) to this device. Android apps cannot listen on port 80, so the redirect must also change the port to the app's game port (8080 by default). v2rayNG can do this with a custom configuration that resolves the gateway to a placeholder address and redirects that address to `<phone IP>:8080`.

## Installing

Download `belfast-server-<build>.apk` from the latest `android-v<build>` release of this repository and open it on the phone. Every build is signed with the same key, so new builds install over old ones and keep the app's data.

## Building

The app is built by the `Android app` workflow on every push to `main`. To build it locally on Windows, you need Go, Python, the Android SDK with an NDK, and a JDK 17 or later. Then run:

```powershell
cd android
.\build.ps1            # debug APK
.\build.ps1 -Install   # build and install with adb
```

`build.ps1` cross-compiles Belfast for Android arm64 with the NDK, packs `data/EN` into the app's assets, and runs Gradle. The admin panel must be built first (`npm ci` and `npm run build` in `admin`).

Release builds are signed with the keystore given by `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. Without these, the debug key is used.
