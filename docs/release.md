# Building and verifying a CompassLink release

## Build the Windows portable ZIP

Run from the repository root on Windows 11 x64 with Node.js and npm available to the builder.

```powershell
npm ci
npm run build:windows
```

The script verifies the official Node.js 24.19.0 x64 archive against its pinned SHA-256, stages locked production npm dependencies, compiles a WinForms launcher with the Windows .NET Framework compiler, and precompiles the software input engine. The pinned .NET 10.0.404 SDK publishes self-contained x64 Bluetooth Classic and HIDMaestro 2.3.0 helpers. A first build needs network access for the pinned downloads and NuGet runtime packs. The ZIP includes the project license, Node.js and .NET notices, HIDMaestro notices, and npm packages with their license files. The signed USB/IP driver is distributed by its upstream project and is installed separately with the user's approval. [USB/IP driver](https://github.com/vadimgrn/usbip-win2)

The output is `dist/CompassLink-Windows-v1.0.0-x64-Portable.zip`. The launcher uses the Windows inbox .NET Framework and the default web browser. The ZIP's runtime is independent of Node.js, npm, JDK and .NET SDK installations on the user's machine. The launcher is unsigned. Closing it asks the receiver to release input, close transport sessions and exit. Removing the extracted folder leaves the saved identity, preferences and phones in `%LOCALAPPDATA%\CompassLink`.

## Build and sign Android

Use the [Android toolchain in the README](../README.md#develop-in-android-studio) and the original production signing identity if one has been distributed. The current app is `com.compasslink3d` with version name `1.0.0`, version code `9`, and minimum Android API 26.

```powershell
npm run build:android:release
npm run build:android:release -- -Keystore 'C:\secure\compasslink.jks' -KeyAlias 'release'
npm run verify:release -- -Production
```

Run the signing command in an interactive terminal to enter the password privately. For a trusted unattended build, set `COMPASSLINK_ANDROID_KEYSTORE`, `COMPASSLINK_ANDROID_KEY_ALIAS` and the process-scoped secret environment variables `COMPASSLINK_ANDROID_STORE_PASS` and `COMPASSLINK_ANDROID_KEY_PASS` as needed. The build verifies signature, package, version and alignment. Keep signing files and passwords outside the repository.

The unsigned build and the installable debug test build have explicit `-unsigned.apk` and `-debug.apk` suffixes. Android third-party notices are included in assets. The repository copy at `apk/CompassLink3D.apk` is signed with the same Android debug certificate used by earlier test builds. Android in-place updates require the existing signing certificate or a supported signing lineage. Production-key builds usually need a clean install for testers moving off the debug APK. Before migrating, export custom profiles and plan to pair again. Verify on a separate clean phone or emulator before asking users to migrate.

Without the production key, `npm run verify:release` writes `SHA256SUMS-CANDIDATES.txt`. Once the release APK has been signed and verified, the production command writes `SHA256SUMS.txt` for the Windows ZIP and release APK. Upload the production assets and use the [release notes](RELEASE-NOTES.md) after the release gates are met.

## Release verification on physical devices

The earlier manual report recorded 15 of 18 passing cases. Identify its remaining three cases from the original test log before closing them. This checklist can be run independently against the versioned APK and extracted ZIP.

With the packaged receiver running and a phone already paired over local IP, open **Connect** on Android and run the automated package check. It verifies sensor samples, profile synchronization and a Windows-confirmed Release All.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-navigation.ps1 -Serial YOUR_ADB_SERIAL -PackagedFlow -EvidenceDirectory dist/verification
```

| Area                     | Procedure and expected result                                                                                                                                                                                                                                                                                                                                                                                                                  |
| ------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Clean install and update | Extract to a new path on a standard Windows account without development tools. Start, open dashboard, restart and close. On Android, verify a fresh release-signed install and an in-place update if an earlier production-signed APK exists. Preserve a test pairing across a same-key update and Windows relaunch.                                                                                                                           |
| Pairing and transports   | With disposable test pairing records, scan a QR code and separately pair by code. Test normal Wi-Fi, each supported hotspot, USB tethering and Bluetooth Classic. For each, observe secure connect, a live sensor sample, input, disconnect and reconnect. For fallback, interrupt the active link with a paired alternative available and verify the dashboard's transport indicator. With ADB disabled, repeat connect, input and reconnect. |
| UI                       | Check Connect, Sensors, Controllers, the preview drawer, editor, Play and Pause in portrait and both landscape directions with the system bars and cutout visible. Repeat at typical and enlarged font/display sizes. Use dense rotated buttons around a joystick or D-pad and check mini switches or **Pause → Button modes**. Move Pause into a calibration panel's area, expand the panel, and verify that Pause stays reachable.           |
| Touch and keyboard/mouse | Focus a disposable text editor. Press WASD and Caps Lock, hold two controls, and check stick or D-pad directions. Test mouse clicks and drags, full-screen touch-look, right-click aiming, Hold/Toggle, separate mouse sensitivity, haptics and the latch indicator.                                                                                                                                                                           |
| USB and Xbox             | With the signed driver installed, start the launcher’s virtual USB helper. Test USB keyboard and mouse and run `joy.cpl` for Xbox. Drive both sticks and triggers and verify commanded and Windows readback states, including return to neutral.                                                                                                                                                                                               |
| Motion                   | Calibrate on the physical phone. Move pitch, yaw and roll in both directions. Verify separate mappings against keyboard, mouse and Xbox outputs. Hold a touchscreen control while moving the phone. Check that calibration preview emits no receiver input and that recenter and pause return outputs to neutral.                                                                                                                              |
| Input safety             | Hold a key, drag with the left button, or latch right aim. Separately disconnect, force-close Android, restart and close Windows. Switch profiles with Xbox output held and pause with gyro output active. Tap **Release All Inputs** with multiple inputs held. Verify all affected native inputs return to neutral and never replay on reconnect.                                                                                            |

Record the asset hashes, Android model and OS, Windows build, transport and observed result for each case. Keep automated protocol verification and physical results in their respective test records.
