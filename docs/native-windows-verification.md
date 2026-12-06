# CompassLink V1.0.0 native Windows verification

## Clean rebuild

The current Windows installer and Android APKs were rebuilt after removing the retired Windows dashboard source and HTTP routes, the checked-in debug APK, and previous build outputs. The release scripts write to one candidate folder. The desktop regression suite passed 64 tests with four opt-in hardware cases skipped. A smoke test ran the staged Windows receiver with bundled Node, private IPC, the legacy loopback handshake, and the native Windows input helper. Android debug and unsigned release builds, both lint runs, all 79 JVM tests, APK metadata and alignment, and the debug signature passed.

The default Windows installation places the app, `Input`, and `Installer` under `%ProgramFiles%\CompassLink`. Custom app directories keep the elevated helper and uninstaller in that protected Program Files tree. The live setup and phone results below were recorded on the earlier two-folder install. The new folder migration and hardware paths remain unverified on the rebuilt installer.

## Release decision

**Windows installer and Android test candidates built. Production release on hold.** The installer completed on the development PC and exercised the existing compatible driver. Android installed the debug-signed candidate over its existing app and reconnected through the saved pairing. Production Android signing, clean Windows lifecycle checks and the remaining physical controller scenarios are open. Windows Setup is currently unsigned. The application and installer were left in the workspace and the tested Windows installation was left installed.

## Implementation

- The self-contained WPF x64 application provides Overview, Devices and Pairing, Motion, Controller Diagnostics, Settings, and an explicitly focused binding-capture dialog. The phone model uses WPF's native 3D viewport.
- CompassLink starts its hidden, bundled Node.js receiver and uses versioned, size-bounded JSON over its private process streams. The UI manages pairing, adapter settings and input capture through the existing receiver. The Android TLS, OPAQUE code pairing, credential storage, profile synchronization and Windows input engines stayed on their established paths.
- The Windows receiver uses private process IPC for desktop diagnostics and configuration. The legacy ADB and secure Android transports still share the same controller engine.
- Inno Setup installs a self-contained runtime, Start Menu shortcut, optional desktop shortcut and registered uninstaller with a stable product ID and selectable directory. Installation and removal use a protected Program Files location for the elevated helper and uninstaller. Uninstall can remove the current user’s CompassLink data with explicit consent and preserves the shared USB/IP driver.
- Setup asks for driver consent, detects the USB/IP host, installs pinned HIDMaestro's embedded signed package when required, then checks Raw Input, Xbox/XInput and cleanup. If Windows reports a restart, Settings presents the remaining verification step. The runtime UI and receiver run under the original Windows user. HIDMaestro requires approval to create virtual devices, so **Enable virtual USB** starts a separate, session-bound helper. The helper runs only its input protocol and authenticates the local Windows account with SID-restricted pipes.

## Observed results

| Check | Result | Evidence |
| --- | --- | --- |
| Desktop build and offline Setup compilation | PASS | WPF, Bluetooth and HIDMaestro helper published self-contained for Windows x64. |
| Installed app launch | PASS | Setup started the native Overview as the original user. The installed input engine reported ready. The receiver used 8765, 8766 and a Bluetooth loopback listener. No dashboard listener appeared on port 8000. Native Overview screenshot captured in chat. |
| Files, registration and Start Menu | PASS | Setup installed to `C:\Program Files\CompassLink`, wrote the uninstall registration, and created the Start Menu shortcut. The installed receiver directory contained the headless runtime modules. |
| Existing driver and verification | PASS | Setup found the existing signed USB/IP host and did not reinstall it. Windows observed F24 down/up and keyboard removal, enumerated the virtual mouse, and reported Xbox buttons, sticks and full trigger values through XInput. It confirmed neutralization and Xbox removal. Setup reported no restart. |
| Desktop suite | PASS | 66 passed, 0 failed, 4 skipped. Includes private IPC framing and shutdown, native PNG invitation and expiry, capture validation, TLS pairing and controller protocol regressions. |
| Desktop opt-in hardware suite | SKIPPED | The four hardware-gated Node tests were not enabled. The installer ran its independent physical driver probe successfully. |
| Android build, lint and unit tests | PASS | Release and debug builds, both lint tasks and all 79 JVM tests. APK metadata confirms package `com.compasslink3d`, version name 1.0.0 and version code 9. |
| Android install and saved pairing | PASS | The freshly built debug APK installed in place on a OnePlus Nord 5 running Android 16. With no ADB reverse tunnel, Android reported “Connected securely” and the installed receiver logged a local-network connection from the saved phone. |
| Custom directory, optional shortcut, clean Windows, upgrade and uninstall | SKIPPED | The live test used the default path on the development PC. A clean test environment and further lifecycle runs were unavailable for this verification. |
| Missing driver, rejected or failed install, restart paths | SKIPPED | The live test had a compatible controller and succeeded immediately. |
| Remaining native UI and physical play matrix | SKIPPED | Desktop interaction was stopped by the user. Full page navigation, narrow-window/DPI checks, camera QR pairing, physical live motion, play and input release across available transports remain unverified in this installed build. |
| Production Android signing | BLOCKED | No production signing identity was configured. The unsigned APK is a signing input and the debug-signed APK is installable for testing. |

The initial Setup launch detected the staging instance and was cancelled. After that instance was closed, the second launch completed installation and the driver verification above.

## Files

- Documentation — `README.md`, `docs/RELEASE-NOTES.md`, `docs/release.md`, `docs/phase-3-native-verification.md`.
- Receiver and protocol integration — `pc/desktop-ipc.js`, `pc/desktop-runtime.js`, `pc/server.js`, `pc/input-capture.js`, `pc/network/receiver.js`, `pc/controller.js`, `pc/gamepad/windows-gamepad.js`.
- WPF — `pc/windows/desktop/CompassLink.csproj`, `app.manifest`, `DesktopApp.cs`, `MainWindow.cs`, `Theme.xaml`, `DevicesPage.cs`, `DiagnosticsPages.cs`, `SettingsPage.cs`, `CaptureDialog.cs`, `PhoneView.cs`, and `ReceiverClient.cs` under the same directory.
- Removed old packaging entry points — `pc/windows/desktop/Launcher.cs` and `pc/windows/desktop/START-HERE.txt`.
- Driver and installation — `pc/windows/gamepad-host/GamepadHost.csproj`, `Program.cs`, `DriverSetup.cs`, `ProcessOwner.cs`, and `UserDataCleanup.cs` under the same directory, plus `pc/windows/installer/CompassLink.iss`.
- Build and verification — `scripts/build-windows.ps1`, `scripts/release-checksums.ps1`, `scripts/test-navigation.ps1`, `tests/desktop-ipc.test.js`, and `tests/integration.test.js`.

## Build outputs

The candidate folder is `dist/CompassLink-V1.0.0`. It contains the current offline Windows Setup executable, debug and unsigned Android APKs, release notes, licenses, and `SHA256SUMS-CANDIDATES.txt`.
