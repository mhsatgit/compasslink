# CompassLink V1.0.0

CompassLink turns an Android phone into a Windows touchpad, keyboard, motion controller, or virtual Xbox controller. The native Windows app has live 3D orientation, Windows input and XInput diagnostics, secure pairing, and adapter settings.

## Install and play

1. Install the matching CompassLink APK on Android 8 or later.
2. Run **CompassLink-Setup.exe** on Windows 10 22H2 or Windows 11 x64. Choose the installation directory and approve virtual input setup to use Xbox or virtual USB keyboard and mouse.
3. Launch CompassLink and choose **Devices → Pair new phone**. On Android, open **Connect** and scan the QR code or enter the case-sensitive pairing code.
4. Select a controller profile on Android and tap **Play**.

Setup includes the Windows runtime and the signed usbip-win2 host controller package distributed by HIDMaestro. Choose **Enable virtual USB** in the Windows app when you want Xbox or USB HID input. Windows grants device creation privileges for that CompassLink session. Software keyboard and mouse input works from the normal Windows account. Settings offers driver verification, repair and diagnostic logs. [HIDMaestro driver documentation](https://hidmaestro.org/docs/reference/driver-install-and-signing/)

The default installation keeps the app, virtual USB helper, and uninstaller in one CompassLink folder. Your saved Windows pairing data carries forward across upgrades. Uninstalling offers optional removal of the current user’s saved data. Shared drivers stay installed.

Check the artifact hashes against the manifest for the matching release files. See the [release verification report](phase-3-native-verification.md) for the status of the available candidates.
