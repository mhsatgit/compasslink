# Build and verify CompassLink

## Windows installer

On a Windows x64 build machine, install Node.js and npm and make Inno Setup 6.4 or 7 available. Set `COMPASSLINK_ISCC` to the absolute path of `ISCC.exe` if it is outside the default compiler locations.

```powershell
npm ci
npm run build:windows
```

The script validates the pinned Node.js 24.19.0 distribution, restores locked production npm dependencies, compiles the Windows input engine, and publishes the WPF app and native helpers with the .NET 10.0.404 SDK. It packages them with Inno Setup and collects licenses. A first build needs access to the pinned downloads, npm, and NuGet runtime packs. The output is `dist/CompassLink-V1.0.0/CompassLink-Setup.exe`.

The default installation is `%ProgramFiles%\CompassLink` and contains the app, its runtimes, the USB helper in `Input`, and the uninstaller in `Installer`. A custom app directory moves the desktop app and receiver. The elevated helper and uninstaller use the same protected Program Files location. Inno Setup tracks installed files and shortcuts with a stable product ID. Receiver identity, TLS keys and paired devices remain in the desktop user's existing `%LOCALAPPDATA%\CompassLink` directory. When replacing the earlier two-folder candidate, Setup asks before invoking its registered uninstaller in preserve-data mode, then writes the installation and a new uninstall log. The installer optionally adds program-scoped Private and Domain firewall rules for TCP 8766 and UDP discovery on 5353 and 8766. Uninstall removes the installer-owned rules.

### Driver setup and runtime permissions

The installer uses `HMContext(HMBackend.Usbip)` and the signed usbip-win2 0.9.8.1 package embedded in pinned HIDMaestro 2.3.0. It checks the host controller first. With explicit approval, it installs the package if needed, checks Raw Input keyboard and mouse enumeration, and tests virtual Xbox creation, neutralization, XInput state and cleanup. The verification log is in the protected `%ProgramFiles%\CompassLink\Input` directory. A restart result is recorded separately. After restarting, open **Settings → Verify driver** to finish the check. [HIDMaestro driver installation](https://hidmaestro.org/docs/reference/driver-install-and-signing/)

The WPF app and its receiver run with the user’s normal privileges. Xbox and USB HID device creation use a separately elevated helper for the current session. The helper uses bounded virtual-input operations on local pipes restricted to the desktop user's SID and SYSTEM. It watches the desktop process and disposes its devices when the desktop closes. A persistent elevated service was deferred because the pinned SDK and XInput/Raw Input path still need a verified interactive-session design.

For developer-only native tests, use `scripts/test-gamepad.ps1` and `scripts/start-gamepad.ps1` or the installed driver tools. Start the gamepad helper in the same Windows session and enable hardware cases explicitly as documented in the README.

## Android build and signing

Use the existing Android SDK and JDK setup in the README. The package is `com.compasslink3d`, version `1.0.0`, version code `9`, and requires API 26 or later.

```powershell
npm run build:android:release
npm run build:android:release -- -Keystore 'C:\secure\compasslink.jks' -KeyAlias 'release'
npm run verify:release
npm run verify:release -- -Production
```

Keep the original production keystore outside the repository. The build supports `COMPASSLINK_ANDROID_KEYSTORE`, `COMPASSLINK_ANDROID_KEY_ALIAS`, `COMPASSLINK_ANDROID_STORE_PASS`, and `COMPASSLINK_ANDROID_KEY_PASS`. An in-place Android update requires the same signing certificate or a supported key lineage. The debug APK is installable for hardware testing. The unsigned APK is a signing input.

The verification script copies APKs beside the installer and writes either `SHA256SUMS-CANDIDATES.txt` or `SHA256SUMS.txt`. Production verification requires a release-signed APK and checks its package, version, and signing certificate type. The Windows installer can also be Authenticode-signed before computing the release hashes if a publishing certificate is available. Keep release notes and licenses beside the binaries.

## Release verification

| Area | Verification |
| --- | --- |
| Clean install and upgrade | Use a clean Windows x64 VM or separate PC, a standard Windows account, no development tools, and a custom path with spaces. Verify installation, the optional desktop shortcut, Start Menu launch, upgrade to the same path, and uninstall with retained pairing data. Exercise optional data cleanup with a disposable pairing store. |
| Driver lifecycle | Test an existing compatible host controller, a fresh install, declined consent, a genuine failure and any restart required by Windows. Verify the helper log, device cleanup and that uninstall leaves the shared driver in place. |
| Native interface | Check all five pages, focus, tab order, resizing and DPI. Test QR scanning, case-sensitive code pairing, expiration, rename, revoke, connection settings, restart and receiver crash recovery. |
| Phone and controllers | Test Wi-Fi, hotspot, USB tethering and Bluetooth where available. Check sensor streaming, profile synchronization, Caps Lock, mouse drag, touch-look, Hold/Toggle, Xbox output and XInput readback, gyro mappings, reconnect and disconnect with inputs held. |
| Android smoke test | Run `scripts/test-navigation.ps1 -Serial <adb-serial> -PackagedFlow` after secure pairing. Observe the native Motion page while Android is streaming. The script checks the phone UI and Windows-confirmed Release All without querying a desktop HTTP endpoint. |

Record observed results with the artifact hashes in the [Phase 3 verification report](phase-3-native-verification.md). See the [transport protocol](transport.md) for receiver and pairing details.
