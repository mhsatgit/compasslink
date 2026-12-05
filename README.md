# CompassLink

![Verify](https://github.com/mhsatgit/CompassLink/actions/workflows/verify.yml/badge.svg)
![Version](https://img.shields.io/badge/version-1.0.0-blue.svg)
![Node.js](https://img.shields.io/badge/Node.js-18%2B-339933?logo=node.js&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-AGP_builtin-7F52FF?logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white)
![Connection](https://img.shields.io/badge/Connection-Secure%20local%20network-009688)

**CompassLink** turns an Android phone into a customizable controller for Windows. Use it as a touchpad, keyboard, virtual Xbox controller, or tilt and gyro controller. The local dashboard renders the phone’s orientation in 3D and shows live sensor and controller diagnostics.

The companion connects directly to Windows over Wi-Fi, either device’s hotspot, USB tethering, or Bluetooth Classic. Pair once and reconnect automatically when the app is in the foreground. Normal operation works offline after the PC dependencies and Android app are installed.

**[Download the prebuilt Android app](apk/CompassLink3D.apk)** · [SHA-256 checksum](apk/CompassLink3D.apk.sha256)

The checked-in APK predates the Hold/Toggle, mouse drag, and Release All features documented here. [Build the current Android app](#develop-in-android-studio) to use these features with the receiver from this checkout.

[Connect to your PC](#connect-to-your-pc) · [Play and edit](#play-and-edit-profiles) · [Windows input setup](#virtual-gamepad-setup) · [Build and test](#running-tests-and-maintenance) · [Troubleshooting](#troubleshooting)

## Key Features

- **Live 3D orientation** — View heading, pitch, roll, quaternion values, measured sensor rates, and motion diagnostics. Drag to orbit the handset and double-click to reset the view.
- **Custom controller layouts** — Place and bind buttons, D-pads, joysticks, triggers, sliders, and touchpads. Save, rename, duplicate, import, or export profiles.
- **Hold and Toggle buttons** — Latch an input with a tap, show its state on the canvas, and optionally switch modes during play. Left and right mouse buttons can move the cursor while pressed.
- **Hybrid input** — Combine keyboard keys and chords, mouse movement and buttons, wheel input, and virtual Xbox buttons, sticks, and triggers in one profile.
- **Full-screen touch-look** — Drag in unused screen space to move the mouse while on-screen buttons and sticks keep their own gestures. Tune mouse sensitivity for slow aiming or fast turns.
- **Tilt and gyro controls** — Recenter the phone and map motion to analog sticks, mouse aim, or steering keys. Adjust sensitivity, dead zones, smoothing, and axis inversion for each profile.
- **Profile switching and play options** — Add a one-touch profile switch, choose system rotation or a fixed orientation, and enable optional touch haptics.
- **Local diagnostics** — Check profile synchronization, held inputs, and virtual gamepad output. The dashboard shows commanded state alongside Windows XInput readback.

## Tech Stack

| Category         | Technology                                        | Purpose                                                                    |
| ---------------- | ------------------------------------------------- | -------------------------------------------------------------------------- |
| Android app      | Kotlin, Android SensorManager                     | Touch layouts, motion processing, profile storage, and sensor acquisition  |
| Dashboard        | JavaScript, HTML Canvas, CSS                      | 3D orientation, telemetry, and controller diagnostics                      |
| Desktop receiver | Node.js and TLS                                   | Authenticated LAN receiver, Windows input routing, and local dashboard API |
| Windows input    | C#, PowerShell, HIDMaestro, usbip-win2            | Keyboard and mouse output, virtual USB devices, and XInput readback        |
| Transport        | TCP/TLS, mDNS/DNS-SD                              | Secure pairing, discovery, and streaming over a local IP network           |
| Android build    | Android Gradle Plugin, Gradle, Android Studio JBR | APK builds and verification                                                |

## Getting Started

### Connect to your PC

1. Install the [source-built Android app](#develop-in-android-studio) or the [prebuilt APK](apk/CompassLink3D.apk) on a phone running Android 8 or later. Keep the same signing key for in-place updates.
2. On Windows, install Node.js and run these commands in the CompassLink folder.

   ```powershell
   npm ci
   npm start
   ```

3. Join the phone and PC to the same Wi-Fi network. The PC can also use Ethernet on that network. For a direct link, use a mobile hotspot or USB tethering as described below.
4. Open the [local dashboard](http://127.0.0.1:8000). The **Devices** section shows the first pairing invitation when the receiver is ready. To open another invitation, choose **Pair new phone**.
5. In Android, open the **Connect** tab. On **Connections**, scan the QR code or choose **Enter pairing code** and type the eight case-sensitive characters displayed on the PC. Pairing starts automatically and both screens show the connection when it is ready.
6. In Android, open **Controllers** to play or **Sensors** to stream. Windows supports software keyboard and mouse output. Set up the [virtual USB helper](#virtual-gamepad-setup) for Xbox profiles or games that require USB keyboard and mouse input.

### Discovery and reconnect

Code pairing locates the PC with local discovery or Bluetooth. If discovery is restricted, the QR code carries the available receiver details. Each invitation expires after two minutes or after one phone pairs.

A previously paired phone reconnects using its saved address and checks discovery for address changes when connection attempts resume. The **Saved PCs** menu offers Connect, Rename, Re-pair by QR and Forget PC. **Disconnect** also cancels automatic reconnect until you choose a PC again. To remove a phone’s authorization from Windows, use **Devices → Revoke**. Revocation closes its sessions immediately.

**Connections** also shows the last played controller’s layout and a **Play controller** shortcut above the saved and nearby PC lists. It previews the default controller before the first play session.

### Advanced connection settings

Tap the gear next to **Connections** to open **Advanced connection settings**.

- **Connect by IP address** — On Windows, find your address and port under **Devices → Network settings → Receiver addresses**. Choose **Pair new phone** to get the eight-character code. Enter all three on Android. The default port is **8766**. This uses the same secure code exchange and works when automatic discovery is unavailable, as long as the phone can reach the receiver.
- **Legacy ADB** — Follow the USB or wireless debugging instructions in [Legacy ADB fallback](#legacy-adb-fallback). The menu can select an authorization previously provisioned by the Windows connection script.

### Hotspot and USB tethering

- **Android hotspot** — Turn on the phone’s hotspot and join it on Windows. Use the same QR or pairing code. If Windows classifies the hotspot as Public, check the [Windows Firewall](#windows-firewall) steps for that trusted adapter.
- **Windows hotspot** — Turn on Mobile hotspot in Windows settings and join it from Android. Use the same QR or pairing code.
- **USB tethering** — Connect a USB data cable and turn on **USB tethering** in Android settings. Wait for the Windows network adapter to appear, then use the QR or pairing code. USB tethering creates an IP network over the cable. USB debugging is part of the separate legacy workflow.

Hotspot isolation, carrier tethering restrictions, VPN routing and Windows firewall policy can affect reachability. When multicast discovery is blocked, the QR code can still use receiver addresses directly as long as TCP reaches the PC. CompassLink uses IPv4 in this release.

### Bluetooth

On Windows with Bluetooth Classic, run `npm run build:bluetooth` once with the .NET 10 SDK installed. Start or restart `npm start` to load the helper. Pair in the Android app using the QR or code as usual. CompassLink tries Wi-Fi first. Android may request Nearby Devices permission and show its own first-time Bluetooth pairing prompt. A Windows Bluetooth adapter must be enabled.

Bluetooth can be less responsive or consistent for gaming. If aiming or button response feels uneven, try Wi-Fi, a hotspot, or USB tethering.

### Windows Firewall

Inspect adapters, current rules and the receiver port from PowerShell.

```powershell
.\scripts\setup-network.ps1 -Action Inspect
```

If the TCP connection is blocked, use an administrator terminal to allow Node on Private networks within the local subnet. Add **-Discovery** for mDNS and code discovery on UDP 5353 and 8766. Respond to the PowerShell confirmation prompt before applying a rule.

```powershell
.\scripts\setup-network.ps1 -Action Add -Discovery
```

For a trusted tethering or hotspot adapter classified as Public, explicitly name it with **-InterfaceAlias** and add **-AllowPublic**. Use **-Action Remove** with the same adapter and port to remove the rules created for that scope. Pass **-Discovery** when removing the discovery rule too. These commands leave the Windows network classification intact. If TCP 8766 is in use, set **COMPASSLINK_NETWORK_PORT** before starting the server and pass the same number to the firewall script with **-Port**.

### Develop in Android Studio

1. Install **Android Studio Rabbit 2 (2026.2.2 Patch 3)** or a later release that supports Android Gradle Plugin (AGP) 9.5. In Android Studio, choose **Open** and select the repository's `android/` folder. The `app` run configuration uses the module in `android/app/`. [Android Studio releases](https://developer.android.com/studio/releases)
2. Open **Tools → SDK Manager** and confirm the **Android SDK Location**. Install these packages and accept the SDK licenses.
   - **SDK Platforms** — Install **Android 17 / API 37.0** (`platforms;android-37.0`).
   - **SDK Tools** — Enable **Show Package Details** and install **Android SDK Build-Tools 37.0.0** and the current stable **Android SDK Platform-Tools** (37.0.3 or later recommended). The project pins Build-Tools 37.0.0. Keep that version installed alongside any newer versions. [SDK Manager guide](https://developer.android.com/studio/intro/update)
   - **Optional emulator** — Install **Android Emulator** and an Android system image for API 26 or later, then create a virtual device in **Device Manager**.
3. Under **Settings → Build, Execution, Deployment → Build Tools → Gradle**, use Android Studio's bundled **JBR 25** for the Gradle JVM and the **Gradle wrapper** distribution. Sync the project. The checked-in configuration pins Gradle **9.9.1**, AGP **9.5.1**, and the Gradle daemon to **JDK 25**. Android Studio records the SDK path in `android/local.properties`. Edit Kotlin, resources, and the manifest under `android/app/src/main/`. [Gradle JDK configuration](https://developer.android.com/build/jdks)
4. Select **app**, choose your phone or emulator, and click **Run**. To generate a standalone debug APK, use **Build → Generate App Bundles or APKs → Generate APKs** with the `debug` variant selected. The APK is at `android/app/build/outputs/apk/debug/app-debug.apk`.
5. Start the desktop receiver and connect through the same workflow as an installed build. Use the [legacy ADB fallback](#legacy-adb-fallback) for development tunnel tests.

The Windows scripts look for the SDK in `android/local.properties`, `ANDROID_HOME`, the legacy `ANDROID_SDK_ROOT`, and `%LOCALAPPDATA%\Android\Sdk`, in that order. `npm run build:android` is available for terminal builds. If Android Studio is installed in a custom location, set `ANDROID_STUDIO_JBR` to its `jbr` directory for this command.

### Start Streaming

1. Open the [local dashboard](http://127.0.0.1:8000).
2. On the phone, open **Sensors** and tap **Start streaming**. Keep CompassLink in the foreground.
3. Rotate the phone to update the 3D model and telemetry. Expand **Quaternion details** for numerical readings.

Tap **Stop streaming** on the phone to pause sensor updates. Press **Ctrl+C** in the server terminal to stop the desktop receiver.

### Play and Edit Profiles

- Open **Controllers**, select a profile, and tap **Play**. Wait for it to synchronize before using the controls. Open the play options with **Pause**, Android Back, or Escape. From there, choose **Resume Play**, **Release All Inputs**, or **End session**. Release All clears held and latched inputs, shows Windows confirmation when available, and keeps Play paused until you resume.
- Choose **Edit** to change a custom profile, or **Edit a copy** to customize a built-in profile. Use **Add** for controls and **Properties** for their bindings, appearance, and behavior. Tap the trash icon at the upper-left corner of a control on the editor canvas to remove it. Use **Undo** to restore a deleted control before leaving the editor.
- In **Control properties → Button behavior**, choose **Hold** for press and release or **Toggle** to latch with one tap and release with the next. Enable **Show mini mode switch during Play** to switch modes until Play resets. A latched button gets a persistent outline. Enable latch vibration here and choose a **Touch haptics** level under **Layout settings → Profile options**.
- For a left or right mouse button, enable **Move cursor while pressing** in **Button behavior**. Set that button’s drag sensitivity and inversion there. For camera movement from unused screen space, add **Pointer and motion → Full-screen touch-look** and adjust its sensitivity separately.
- On **Controllers**, select a profile and choose **System**, **Portrait**, or **Landscape** beside its preview. The setting applies to that profile during play, and the preview updates immediately. **System** follows the current device orientation. In the editor, use layout settings for optional touch haptics. Add **Switch profile** and select a target to change profiles during play. Switching releases held input and waits for the next profile to synchronize.
- Built-in motion profiles use their existing layout-level motion settings, including **Recenter** and optional shoulder-button activation. Custom layouts can also add individual gyroscopes with their own sensors, activation and bindings.
- Drag the **Pause** or editor pencil icon to move it. Play and Edit use the same cutout-safe canvas, with a small **Recenter** icon at the top during motion play. Tap outside the editor tools to return to the canvas. The orientation icon in the tools cycles through system rotation, portrait, and landscape. Paused options follow device rotation.
- Drag the white preview handle down to collapse the preview or up to reopen it. Tapping the handle also works. In landscape, use the navigation menu to switch between labels and icons.
- In **Input bindings**, choose a slot and select **Capture keyboard or mouse**. Press a supported key or mouse button on an input device connected to the phone, or enter the displayed code in **Capture a controller binding** on the PC dashboard. The dashboard captures one event while its capture button is focused.
- Choose **Caps Lock** in the keyboard binding list to toggle the Windows keyboard state with a normal key pulse.
- Use **More → Export profile bundle** to include a custom profile and its switch targets in one file. **Import JSON** accepts a single profile or a bundle. The editor’s **Show saved control colours** option displays personal colours while keeping the default palette available.
- If the library cannot be read, use **Recover saved profiles** to export its original contents or reset it after preserving a backup.

| Built-in profile   | Controls                                                                       |
| ------------------ | ------------------------------------------------------------------------------ |
| Default Controller | Basic keyboard controls                                                        |
| Xbox Controller    | Xbox buttons, sticks, and triggers                                             |
| Tilt Racing        | Tilt steering with keyboard acceleration and reverse                           |
| Driving            | Tilt steering, analog acceleration and braking, and driving actions            |
| FPS                | Movement stick, mouse aim, shoulder-button gyro activation, and action buttons |
| Flight             | Pitch and roll motion, yaw stick, throttle, and flight actions                 |
| Presentation       | Pointer, click, and previous or next slide                                     |
| Desktop            | Touchpad, mouse buttons, scrolling, and keyboard shortcuts                     |

### Universal Motion Mapping

1. Open **Controllers**, select or create a custom profile, and tap **Edit**. Open the editor tools, select **Add control**, and choose **Gyroscope** under **Pointer and motion**.
2. Position the control on the canvas. Select it and open **Control properties** or **Input bindings**. **Position and size** and **Appearance** let you change the geometry, label, colours and transparency. The existing Arrange, trash and edit history actions work with gyroscopes.
3. Under **Activation behavior**, choose **Hold**, **Toggle** or **Always active**. Always-active controls can hide their status indicator. A gyro is a dedicated control and can be used without a separate input binding on its button.
4. Under **Input sensor**, choose **Orientation / tilt** for sustained output at a held angle, or **Raw gyroscope** for output proportional to rotation speed. Use orientation for steering and flight controls. Use raw gyro for camera movement that stops when you stop rotating.
5. Open **Axis mappings** and pick **Pitch**, **Yaw** or **Roll**. Open **Positive direction** or **Negative direction** to add up to four mappings for that direction. Use **Axis tuning** to enable or invert the axis and set travel or rate, sensitivity, dead zone, smoothing, output limit, response curve and digital press/release thresholds.
6. Open **Calibration and live preview**. For orientation, hold the phone in a comfortable neutral position and tap **Set neutral**. For raw gyro, place the phone on a stable surface and tap **Calibrate bias**. You can enable a three-second countdown. The preview shows the three input values, neutral or bias, dead zones, processed levels and sensor status without sending PC input. Tap **Apply**, save the profile and enter **Play**. Tap **Calibrate motion** during play to update one gyro or all gyros for that session.

Pitch is rotation about the screen’s horizontal axis, yaw about its vertical axis, and roll about the axis through the screen. The signs follow the current screen orientation. Use the live preview to check your direction before assigning an output.

| Output   | Available mappings                                                                           |
| -------- | -------------------------------------------------------------------------------------------- |
| Keyboard | Supported keys and Shift, Ctrl or Alt combinations                                           |
| Mouse    | Horizontal or vertical movement, left/middle/right buttons and vertical scroll               |
| Xbox     | Individual left and right stick components, left/right triggers, supported buttons and D-pad |

For a stick or mouse axis, map both directions to the same component and choose opposite output signs. Triggers use a positive magnitude, so you can use opposite directions of one rotation for brake and throttle. A profile can contain up to eight gyroscopes and mix output types. The receiver selects the keyboard, mouse and Xbox backends required by the layout. When outputs overlap, digital inputs stay down while any source owns them. Existing stick and trigger sources take priority over gyroscopes. Among gyroscopes, the largest absolute analog command wins per component, with ties resolved by control ID. Mouse and wheel conflicts between gyroscopes use canvas control order while a source commands the same output. Touch-look continues to work alongside mouse motion.

| Example         | Setup                                                                                                                                                                                        |
| --------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Aircraft        | Use **Orientation / tilt**. Assign Pitch to left stick Y, Roll to left stick X and Yaw to right stick X, with both directions mapped. Assign a touchscreen slider to a trigger for throttle. |
| FPS aim         | Use **Raw gyroscope** and **Hold** or **Toggle**. Assign Yaw to mouse X and Pitch to mouse Y. Leave Roll unassigned or disable it. Start with a linear curve and little or no smoothing.     |
| Racing          | Use **Orientation / tilt**. Assign Roll to left stick X. Optionally map positive and negative Pitch to separate accelerator and brake triggers.                                              |
| Keyboard flight | Use **Orientation / tilt**. Bind the two directions of Pitch to W/S, Roll to A/D, and Yaw to Q/E. Tune the press threshold above the release threshold.                                      |

Orientation needs an Android rotation-vector sensor. A compatible game rotation vector can also be used, but its reference may reset when the app stops listening. Recenter in Play Mode when **Set neutral** appears. A neutral calibration made with the standard rotation-vector sensor can be saved to the profile. Raw rate needs a physical gyroscope. Raw mouse motion integrates sensor timestamps before rounding to whole pixels. Dead zones, curves, filtering and speed limits affect the relationship between angular travel and mouse movement. Orientation is designed for bounded tilt around a neutral pose. Use raw gyro for repeated full turns.

Universal motion profiles use profile schema 6. The current receiver supports them through the existing authenticated version 5 controller session. Update both the phone app and local receiver for universal motion. Existing stored profiles, profile bundles and layout-level motion mappings still load and play through their original paths.

### Virtual Gamepad Setup

For games that read input from devices, CompassLink uses a virtual USB keyboard and relative mouse. The same Windows helper also supports Xbox profiles. Some games read mouse movement directly from the device through Windows Raw Input. [Microsoft Raw Input documentation](https://learn.microsoft.com/en-us/windows/win32/dxtecharts/taking-advantage-of-high-dpi-mouse-movement)

For the first setup, use PowerShell 7.6 or later in an administrator terminal to verify and, if needed, install the signed USB/IP driver.

```powershell
pwsh -NoProfile -File scripts/test-gamepad.ps1 -Verify -InstallDriver
```

For each play session, start the receiver with `npm start`, then run the helper from another terminal and approve the Windows prompt.

```powershell
npm run start:gamepad
```

Connect the phone through the Android Connect tab, then enter Play Mode. For a keyboard profile with full-screen touch-look, check that the dashboard’s **Windows input engine** says **CompassLink Virtual USB HID Keyboard and Mouse connected**. If the profile was already playing when you started the helper, end its session, then select it and tap **Play** again. For an Xbox profile, check **Virtual Gamepad** on the dashboard or run `joy.cpl`.

### Legacy ADB fallback

For a development tunnel, enable the applicable debugging mode and run one of the following in a second terminal while the receiver runs.

```powershell
npm run connect:prebuilt:usb
npm run connect:prebuilt:wireless -- -Pair
```

These commands forward the local TCP socket and launch Android with an authorization grant. Use **Connect → Advanced connection settings → Legacy ADB** to select a saved grant explicitly. If neither the installed SDK nor PATH supplies ADB, the script can install the pinned Platform-Tools in the user cache. [Google Platform-Tools](https://developer.android.com/tools/releases/platform-tools)

Pass options after npm’s `--` separator.

| Option                 | Purpose                                                                                 |
| ---------------------- | --------------------------------------------------------------------------------------- |
| `-Address IP:PORT`     | Supply the current wireless connection address                                          |
| `-Pair`                | Pair before connecting wirelessly                                                       |
| `-PairAddress IP:PORT` | Supply the pairing address and enter the code interactively                             |
| `-Reinstall`           | Install the source-built APK again, using a `connect:usb` or `connect:wireless` command |
| `-SkipInstall`         | Set up the tunnel and launch the already installed companion                            |

## Build Configuration

| Component                     | Configuration                                                       |
| ----------------------------- | ------------------------------------------------------------------- |
| Android Studio                | Rabbit 2 (2026.2.2 Patch 3) or a later release with AGP 9.5 support |
| Gradle JDK                    | 25 (Android Studio bundled JBR)                                     |
| Gradle                        | 9.9.1, pinned in the wrapper                                        |
| Android Gradle Plugin         | 9.5.1 with built-in Kotlin compilation                              |
| Android SDK Platform          | Android 17 / API 37.0                                               |
| Android SDK Build-Tools       | 37.0.0, pinned in the app module                                    |
| Android SDK Platform-Tools    | 37.0.3 or later recommended                                         |
| Target / minimum Android API  | 35 / 26                                                             |
| Java / Kotlin bytecode target | 17                                                                  |
| Android JVM test dependencies | JUnit 4.13.2, org.json 20240303                                     |

Android Studio resolves Gradle and Android dependencies from the configured repositories. Run `npm ci` from the repository root before running the receiver or checks. It installs the pinned mDNS, certificate generation, QR and formatting dependencies.

## Project Structure

| Path                                                     | Purpose                                                                           |
| -------------------------------------------------------- | --------------------------------------------------------------------------------- |
| `apk/`                                                   | Prebuilt Android companion and checksum                                           |
| `android/app/src/`                                       | Android UI, profile editor, touch and motion processing, transport, and JVM tests |
| `pc/server.js`, `pc/network/`                            | Local HTTP dashboard, secure TCP receiver, pairing, and discovery                 |
| `pc/dashboard.js`, `pc/orientation.js`                   | Dashboard rendering, quaternion math, and telemetry                               |
| `pc/controller.js`, `pc/windows-input.js`, `pc/gamepad/` | Input validation, routing, and Windows output state                               |
| `pc/windows/`                                            | Native Windows input and virtual-device helpers                                   |
| `scripts/`                                               | Android builds and connections, Windows runtime setup, and cleanup                |
| `tests/`                                                 | Desktop and integration tests                                                     |

## Connection security

The receiver uses a persistent installation identity and TLS public-key pinning. QR pairing uses the full fingerprint and a short-lived, single-use ticket. Typed-code pairing uses OPAQUE bound to the PC’s TLS public key. After either flow, Android stores the verified fingerprint and encrypts its credential with an Android Keystore key. Windows stores the identity and hashed credential verifiers in the current user’s `%LOCALAPPDATA%\CompassLink` directory. The dashboard requires loopback, same-origin management requests and a CSRF token. See [connection architecture, protocol and verification](docs/phase-5-network.md).

## Streaming Behavior

Orientation and accelerometer listeners request a 20 ms interval. The gyro listener requests 10 ms when needed for motion. The dashboard shows measured sensor event rates, which depend on the phone. Telemetry sends the latest sample on a roughly 20 ms cadence. Touch-look reports use a separate ordered path so dashboard polling does not set the pointer update rate.

Android sends newline-delimited JSON over TLS 1.2 or later on TCP `8766` by default. The dashboard listens only on `127.0.0.1:8000`. The legacy ADB receiver listens only on `127.0.0.1:8765`. Orientation samples use normalized `[x, y, z, w]` quaternions on the PC. The rotation-vector sensor can provide magnetic heading. The game rotation sensor reports relative heading and can drift. Recenter adjusts the relative motion reference while keeping the absolute phone model intact. The dashboard sample age measures elapsed time since PC receipt.

## API Endpoints

The dashboard and API listen on `127.0.0.1:8000`.

| Method | Endpoint     | Description                                                 |
| ------ | ------------ | ----------------------------------------------------------- |
| GET    | `/`          | Dashboard with the live phone model and connection guidance |
| GET    | `/api/state` | Read-only sensor, motion, connection, and controller state  |

## Running Tests and Maintenance

In Android Studio, run the tests under `android/app/src/test/` or run `assembleDebug`, `lintDebug`, and `testDebugUnitTest` from the Gradle tool window. The Windows terminal equivalent is `npm run test:android`.

```powershell
npm ci
npm test
npm run format:check
npm run test:android
npm run start:gamepad -- -BuildOnly
```

Use `npm run test:android -- -Package` to build and verify a debug APK and checksum under `dist/`. With builds stopped, `npm run clean` removes temporary build outputs. Close Android Studio before running `npm run clean -- -BuildCaches` to remove the project's Android build outputs and caches.

For phone navigation checks, install the source-built APK and open **Connect** in portrait on an unlocked device. Start each command on the **Connect** screen. The editor tests discard their temporary drafts. Pass `-Serial YOUR_ADB_SERIAL` for a wireless device or to select among multiple devices. Allow camera access before running `-QrScanner`. Add `-VerifyPreview` to the gyroscope check to exercise neutral calibration on a device with a rotation-vector sensor.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-navigation.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-navigation.ps1 -Gyroscope
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-navigation.ps1 -ConnectionSettings
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-navigation.ps1 -QrScanner
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-navigation.ps1 -ButtonSettings
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-navigation.ps1 -EditorGeometry
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/test-rotation.ps1
```

Use ADB for UI automation with the phone paired over the secure local receiver when checking connection behavior. Check that `adb reverse --list` contains no CompassLink tunnel. Physical multi-finger play, aiming feel, vibration, and transport-specific performance need hands-on verification.

For a physical motion check, start the receiver and connect the phone over the secure local receiver. Create the FPS configuration above and leave a text editor open on the PC for a temporary Pitch key mapping. Turn the phone slowly and then quickly through the same angle below the configured speed limit. Verify that Hold or Toggle gates motion, that stopping rotation stops the cursor, and that touchscreen look and buttons still respond. In the properties preview, check that moving the phone produces no PC input. Then test the aircraft setup in `joy.cpl` with the virtual gamepad helper running. Check both stick axes, throttle and recenter, and hold a touchscreen button while disabling a gyro that shares the same output. Finally, pause, background, switch profiles, disconnect, and stop the receiver while an output is held. Check that keys, buttons and sticks return to neutral. Repeat the connection and orientation checks in portrait, landscape and system rotation.

The native tests are opt-in. Run the SendInput test on an interactive Windows desktop before starting the USB helper. Run the HID and XInput tests after starting the helper with the signed driver already installed.

```powershell
$env:COMPASSLINK_NATIVE_SENDINPUT_TEST = '1'
node --test tests/gamepad-native.test.js
Remove-Item Env:COMPASSLINK_NATIVE_SENDINPUT_TEST

npm run start:gamepad
$env:COMPASSLINK_NATIVE_GAMEPAD_TEST = '1'
node --test tests/gamepad-native.test.js
Remove-Item Env:COMPASSLINK_NATIVE_GAMEPAD_TEST
```

## Troubleshooting

- **No nearby PCs** — Confirm local connections are enabled, then try scanning the QR code or try Bluetooth. If pairing still times out, check the Windows Firewall rule, the selected adapter, and any guest-network or hotspot isolation.
- **Identity verification failed or the phone was revoked** — Open a new pairing window on the PC and pair again.
- **Connected, but no Windows input** — Check that the profile synchronized and that the required Windows input backends are ready. **Connect → Diagnostics** shows TLS and network status. The dashboard reports controller and profile readiness separately.
- **Virtual gamepad stays inactive** — Verify the driver and helper, then check that an XInput slot is available.
- **A game ignores keyboard or mouse input** — Start the Windows helper before Play Mode. Check that the dashboard reports **Virtual USB HID Keyboard and Mouse connected**. Restart an older helper to enable USB mouse output. When using software input, launch the game and receiver normally so they run at the same privilege level.
- **Motion output is idle** — Check sensor availability, the active mapping, and the gyro enable control. Tap **Recenter** to capture a new neutral pose.
- **The app behaves like an earlier build** — Deploy again with Android Studio's **Run** button, then reconnect. If you generated an APK for manual installation, use `-Reinstall`.

## References and Attribution

- [Android Debug Bridge and wireless debugging](https://developer.android.com/tools/adb)
- [Android Studio Gradle JDK settings](https://developer.android.com/build/jdks)
- [Android motion sensors and device coordinates](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion)
- The Windows helper uses pinned HIDMaestro binaries and retrieves their upstream notices during setup.
