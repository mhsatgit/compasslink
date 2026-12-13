# CompassLink

![Verify](https://github.com/mhsatgit/CompassLink/actions/workflows/verify.yml/badge.svg)
![Version](https://img.shields.io/badge/version-1.0.0-blue.svg)
![Windows](https://img.shields.io/badge/Windows-11%20x64-0078d4)
![Android](https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white)
![Connection](https://img.shields.io/badge/Connection-Secure%20local%20network-009688)

**CompassLink** turns an Android phone into a customizable controller for Windows. Use it as a touchpad, keyboard, virtual Xbox controller, or tilt and gyro controller. The Windows app renders the phone’s orientation in 3D and shows live sensor and controller diagnostics.

The companion connects directly to Windows over Wi-Fi, either device’s hotspot, USB tethering, or Bluetooth Classic. Pair once and reconnect automatically when the app is in the foreground. Normal operation works offline.

## Download for Users

Download **CompassLink-Setup.exe**, **CompassLink-Android-v1.0.0.apk**, and **SHA256SUMS.txt** from GitHub Releases when the signed release is available. CompassLink supports Windows 10 22H2 or Windows 11 on x64 and Android 8 or later. [GitHub Releases](https://github.com/mhsatgit/CompassLink/releases)

## Key Features

- **Live 3D orientation** — View heading, pitch, roll, quaternion values, measured sensor rates, and motion diagnostics. Drag to orbit the handset and double-click to reset the view.
- **Custom controller layouts** — Place and bind buttons, D-pads, joysticks, triggers, sliders, and touchpads. Save, rename, duplicate, import, or export profiles.
- **Hold and Toggle buttons** — Latch an input with a tap, show its state on the canvas, and optionally switch modes during play. Left and right mouse buttons can move the cursor while pressed.
- **Hybrid input** — Combine keyboard keys and chords, mouse movement and buttons, wheel input, and virtual Xbox buttons, sticks, and triggers in one profile.
- **Full-screen touch-look** — Drag in unused screen space to move the mouse while on-screen buttons and sticks keep their own gestures. Tune mouse sensitivity for slow aiming or fast turns.
- **Tilt and gyro controls** — Recenter the phone and map motion to analog sticks, mouse aim, or steering keys. Adjust sensitivity, dead zones, smoothing, and axis inversion for each profile.
- **Profile switching and play options** — Add a one-touch profile switch, choose system rotation or a fixed orientation, and enable optional touch haptics.
- **Local diagnostics** — Check profile synchronization, held inputs, and virtual gamepad output. Controller Diagnostics shows commanded state alongside Windows XInput readback.

## Tech Stack

| Category         | Technology                                        | Purpose                                                                   |
| ---------------- | ------------------------------------------------- | ------------------------------------------------------------------------- |
| Android app      | Kotlin, Android SensorManager                     | Touch layouts, motion processing, profile storage, and sensor acquisition |
| Windows app      | WPF, .NET 10, Windows x64                         | 3D orientation, pairing, telemetry, settings and input diagnostics        |
| Desktop receiver | Node.js, TLS and private process pipes            | Authenticated phone transport and Windows input routing                   |
| Windows input    | C#, PowerShell, HIDMaestro, usbip-win2            | Keyboard and mouse output, virtual USB devices, and XInput readback       |
| Transport        | TCP/TLS, mDNS/DNS-SD                              | Secure pairing, discovery, and streaming over a local IP network          |
| Android build    | Android Gradle Plugin, Gradle, Android Studio JBR | APK builds and verification                                               |

## Getting Started

### Connect to your PC

1. Install the CompassLink APK on Android.
2. Run **CompassLink-Setup.exe** on Windows. Choose an installation folder and approve the virtual input driver setup if you want Xbox or USB HID keyboard and mouse output. Setup verifies an existing compatible driver and installs the bundled driver only when required.
3. Launch **CompassLink** from Setup or the Start Menu. In Windows **Devices**, choose **Pair new phone**.
4. Open **Connect** in the Android app and scan the QR code. You can also enter the case-sensitive, eight-character pairing code before it expires. Keep the phone and PC on the same reachable network, or use Bluetooth when it is available.
5. Open **Controllers** on Android, select a profile, and tap **Play**.

CompassLink starts and stops its receiver with the app. The default install keeps the application, virtual USB helper and uninstaller under `C:\Program Files\CompassLink`. To remove CompassLink, use **Installed apps** in Windows Settings. Setup preserves saved phones and receiver settings by default. Its optional cleanup applies to the current desktop user.

### Discovery and reconnect

Code pairing locates the PC with local discovery or Bluetooth. If discovery is restricted, the QR code carries the available receiver details. Each invitation expires after two minutes or after one phone pairs.

A previously paired phone reconnects using its saved address and checks discovery for address changes when connection attempts resume. The **Saved PCs** menu offers Connect, Rename, Re-pair by QR and Forget PC. **Disconnect** also cancels automatic reconnect until you choose a PC again. To remove a phone’s authorization from Windows, use **Devices → Revoke**. Revocation closes its sessions immediately.

**Connections** also shows the last played controller’s layout and a **Play controller** shortcut above the saved and nearby PC lists. It previews the default controller before the first play session.

### Advanced connection settings

Tap the gear next to **Connections** to open **Advanced connection settings**.

- **Connect by IP address** — On Windows, find your address and port under **Devices → Network settings → Receiver addresses**. Choose **Pair new phone** to get the eight-character code. Enter all three on Android. The default port is **8766**. This uses the same secure code exchange and works when automatic discovery is unavailable, as long as the phone can reach the receiver.
- **Legacy ADB** — Follow the USB or wireless debugging instructions in [Legacy ADB fallback](#legacy-adb-fallback). The menu can select an authorization previously provisioned by the Windows connection script.

### Hotspot and USB tethering

- **Android hotspot** — Turn on the phone’s hotspot and join it on Windows. Use the same QR or pairing code. If Windows classifies the hotspot as Public, check the [Windows Firewall](#windows-firewall) guidance for that trusted adapter.
- **Windows hotspot** — Turn on Mobile hotspot in Windows settings and join it from Android. Use the same QR or pairing code.
- **USB tethering** — Connect a USB data cable and turn on **USB tethering** in Android settings. Wait for the Windows network adapter to appear, then use the QR or pairing code. USB tethering creates an IP network over the cable. USB debugging is part of the separate legacy workflow.

Hotspot isolation, carrier tethering restrictions, VPN routing and Windows firewall policy can affect reachability. When multicast discovery is blocked, the QR code can still use receiver addresses directly as long as TCP reaches the PC. CompassLink uses IPv4 in this release.

### Bluetooth

CompassLink starts its Bluetooth Classic helper when a compatible Windows adapter is enabled. Pair in the Android app using the QR or code. CompassLink tries the IP connection first. Android may request Nearby Devices permission and show its first-time Bluetooth pairing prompt.

Bluetooth can be less responsive or consistent for gaming. If aiming or button response feels uneven, try Wi-Fi, a hotspot, or USB tethering.

### Windows Firewall

Setup can allow the bundled receiver to accept local TCP connections on port 8766 and UDP discovery on ports 5353 and 8766. The rules apply to the receiver executable on Private and Domain networks within the local subnet. For a trusted hotspot or USB tethering adapter, you can select the Private network profile in Windows Settings. If a managed firewall blocks multicast, try QR pairing or Bluetooth.

### Start Streaming

Open **Sensors** for a local preview. The dial follows the top of the screen as you rotate the display. A magnetic heading uses compass directions. A relative heading uses the phone's starting reference. **Last known** means the latest reading is more than 200 ms old. Expand **Quaternion details** to see the sensor name, accuracy and raw device axes.

Use the settings button beside the PC name to manage connections. Tap **Start streaming** to send orientation. **Sent** counts orientation packets written to the connection during this stream. The phone can preview readings without sending them. Switching tabs keeps an active stream running. Leaving the app stops it until you start it again.

Select **Motion** in the Windows app to see live orientation, pitch, yaw, roll, sample rate and calibration health. Drag the phone model or focus it and use the arrow keys. Use **Reset view** or press Home to reset the view.

### Play and Edit Profiles

- Open **Controllers**, select a profile, and tap **Play**. Wait for it to synchronize before using the controls. Open the play options with **Pause**, Android Back, or Escape. From there, choose **Resume Play**, **Release All Inputs**, or **End session**. Release All clears held and latched inputs, shows Windows confirmation when available, and keeps Play paused until you resume.
- Choose **Edit** to change a custom profile, or **Edit a copy** to customize a built-in profile. Use **Add control** for controls and **Properties** for their bindings, appearance, and behavior. Tap the trash icon at the upper-left corner of a control on the editor canvas to remove it. Use **Undo** to restore a deleted control before leaving the editor.
- In **Properties → Button behavior**, choose **Hold** for press and release or **Toggle** to latch with one tap and release with the next. Enable **Show mini mode switch during Play** to switch modes during the session. If the layout has no safe space for a switch, use **Pause → Button modes**. Mode changes made during play last for that session. A latched button gets a persistent outline. Enable latch vibration here and choose a **Touch haptics** level under **Layout settings → Profile options**.
- For a left or right mouse button, enable **Move cursor while pressing** in **Button behavior**. Set that button’s drag sensitivity and inversion there. For camera movement from unused screen space, add **Pointer and motion → Full-screen touch-look** and adjust its sensitivity separately.
- On **Controllers**, select a profile and choose **System**, **Portrait**, or **Landscape** beside its preview. The setting applies to that profile during play, and the preview updates immediately. **System** follows the current device orientation. In the editor, use layout settings for optional touch haptics. Add **Switch profile** and select a target to change profiles during play. Switching releases held input and waits for the next profile to synchronize.
- Built-in motion profiles use their existing layout-level motion settings, including **Recenter** and optional shoulder-button activation. Custom layouts can also add individual gyroscopes with their own sensors, activation and bindings.
- Drag the **Pause** or editor pencil icon to move it. Play and Edit use the same cutout-safe canvas, with a small **Recenter** icon at the top during motion play. Tap outside the editor tools to return to the canvas. The first row groups **Add control**, **Layout** and the orientation selector. **Properties** and **Input bindings** apply to the selected control. Tap **Resume** to return to the canvas. Paused options follow device rotation.
- **My layouts** appears above the built-in layouts. Tap **Show preview** or drag its handle up to inspect the selected layout. The app remembers whether the preview is open. In landscape, use the navigation menu to switch between labels and icons.
- In **Input bindings**, choose a slot and select **Capture keyboard or mouse**. Press a supported key or mouse button on an input device connected to the phone, or enter the displayed code in **Controller → Capture key or mouse button** in the Windows app. Start capture and press a key or click the capture area while it has focus.
- Choose **Caps Lock** in the keyboard binding list to toggle the Windows keyboard state with a normal key pulse.
- Use **More → Export profile bundle** to include a custom profile and its switch targets in one file. **Import JSON** accepts a single profile or a bundle. The editor’s **Show saved control colours** option displays personal colours while keeping the default palette available.
- If the library cannot be read, use **Recover saved profiles** to export its original contents or reset it after preserving a backup.

| Built-in profile   | Controls                                                                       |
| ------------------ | ------------------------------------------------------------------------------ |
| Default Controller | Basic keyboard controls                                                        |
| Xbox Controller    | Xbox buttons, sticks, and triggers                                             |
| Tilt Racing        | Progressive A/D steering with keyboard acceleration and reverse                |
| Driving            | Tilt steering, analog acceleration and braking, and driving actions            |
| FPS                | Movement stick, mouse aim, shoulder-button gyro activation, and action buttons |
| Flight             | Pitch and roll motion, yaw stick, throttle, and flight actions                 |
| Presentation       | Pointer, click, and previous or next slide                                     |
| Desktop            | Touchpad, mouse buttons, scrolling, and keyboard shortcuts                     |

### Tilt sensitivity

In **Tilt Racing**, hold the phone in a comfortable landscape position and tap **Tilt** to set straight ahead. Turn the phone like a steering wheel or lower one edge. Small turns tap A (left) or D (right). Larger turns lengthen each press and shorten the gap until the key stays down. Return to center to release. Tap **Tilt** off and on again to recenter.

Choose **Edit a copy** for Tilt Racing or **Edit** for a custom controller. Select the Tilt button, open the pencil menu, then choose **Properties → Tilt sensitivity**. Use **Set neutral** to test the angle and timing in the preview without sending keys to the PC. Tap **Apply**, then **Save**. Each Tilt control keeps its own sensitivity and left/right bindings.

| Sensitivity | First tap | Continuous hold |
| ----------- | --------- | --------------- |
| 0%          | 70°       | 85°             |
| 50%         | 14°       | 65°             |
| 100%        | 12°       | 30°             |

At the default 50%, a steady 25° turn targets 64 ms down and 165 ms up. A 45° turn targets 107 ms down and 100 ms up. Timing can vary with the phone, connection and game. A 2° release margin reduces chatter near the thresholds. The **Driving** profile uses an analog Xbox stick and has separate motion settings.

### Universal Motion Mapping

1. Open **Controllers**, select or create a custom profile, and tap **Edit**. Open the editor tools, select **Add control**, and choose **Gyroscope** under **Pointer and motion**.
2. Position the control on the canvas. Select it and open **Properties** or **Input bindings**. **Position and size** and **Appearance** let you change the geometry, label, colours and transparency. The existing Arrange, trash and edit history actions work with gyroscopes.
3. New gyroscopes start switched off in **Toggle** mode. Tap the gyro to turn it on or off. Tap its badge in Play to switch between **Hold** and **Toggle** for the session. Switching modes releases the gyro. Save a permanent choice in **Activation behavior**, where **Always active** is also available.
4. Under **Input sensor**, choose **Orientation / tilt** for sustained output at a held angle, or **Raw gyroscope** for output proportional to rotation speed. Use orientation for steering and flight controls. Use raw gyro for camera movement that stops when you stop rotating.
5. Open **Axis mappings** and pick **Pitch**, **Yaw** or **Roll**. Open **Positive direction** or **Negative direction** to add up to four mappings for that direction. Use **Axis tuning** to enable or invert the axis and set travel or rate, sensitivity, dead zone, smoothing, output limit, response curve and digital press/release thresholds.
6. In **Motion threshold and smoothing**, adjust the minimum rotation, sensitivity and smoothing. New controls use 1.5° and 14 ms of smoothing. For raw gyro, each axis needs a deliberate rotation after 120 ms at rest. Reversals during a continuous movement respond immediately. For orientation, the minimum angle applies around the neutral pose.
7. Open **Calibration and live preview** to test without sending PC input. Use **Set neutral** for orientation or **Calibrate bias** on a stable surface for raw gyro. Tap **Apply** and save the profile. In Play, tap **Recenter** to reset tracking immediately or long-press it while still to recalibrate for the session.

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
| FPS aim         | New controls use **Raw gyroscope**. Positive pitch moves up, negative pitch down, positive yaw left and negative yaw right. Roll is disabled.                                                |
| Racing          | Use **Orientation / tilt**. Assign Roll to left stick X. Optionally map positive and negative Pitch to separate accelerator and brake triggers.                                              |
| Keyboard flight | Use **Orientation / tilt**. Bind the two directions of Pitch to W/S, Roll to A/D, and Yaw to Q/E. Tune the press threshold above the release threshold.                                      |

Orientation needs an Android rotation-vector sensor. A compatible game rotation vector can also be used, but its reference may reset when the app stops listening. Recenter in Play Mode when **Set neutral** appears. A neutral calibration made with the standard rotation-vector sensor can be saved to the profile. Raw rate needs a physical gyroscope. Raw mouse motion integrates sensor timestamps before rounding to whole pixels. Dead zones, curves, filtering and speed limits affect the relationship between angular travel and mouse movement. Orientation is designed for bounded tilt around a neutral pose. Use raw gyro for repeated full turns.

Universal motion profiles use profile schema 6. The current receiver supports them through the existing authenticated version 5 controller session. Update both the phone app and local receiver for universal motion. Existing stored profiles, profile bundles and layout-level motion mappings still load and play through their original paths.

### Virtual Gamepad Setup

Windows Setup can install the signed **usbip-win2** host controller using HIDMaestro. Approve the driver step in Setup. If it fails or Windows requires a restart, open **Settings → Verify driver** or **Repair driver** in CompassLink and check the driver verification log.

Select **Enable virtual USB** in CompassLink and approve Windows elevation when you need Xbox or virtual USB keyboard/mouse. HIDMaestro requires this approval for device creation in each CompassLink session. Software keyboard and mouse profiles can use the standard Windows input engine immediately. If Play was already open on Android, end the session and tap **Play** again.

Open **Controller** to see commanded Xbox output and Windows XInput readback. When the virtual USB keyboard and mouse are in use, the Windows input panel identifies the USB HID backend. [Virtual device privilege requirements](https://hidmaestro.org/docs/reference/driver-install-and-signing/)

## Build from Source for Developers

Install Node.js 18 or later and run npm ci. Build the native offline installer with npm run build:windows. See [Windows and Android release builds](docs/release.md) for toolchain, signing and verification details.

For receiver-only development, `npm start` launches the headless Node.js receiver in the current terminal. Use the installed Windows app for pairing, settings, and live diagnostics.

### Develop in Android Studio

1. Open `android/` in an Android Studio version that supports AGP 9.5.
2. In **SDK Manager**, install **Android 17 / API 37.0**, **Build Tools 37.0.0**, and Android SDK Platform-Tools. [SDK Manager guide](https://developer.android.com/studio/intro/update)
3. Use **JBR 25** for Gradle and the checked-in Gradle **9.9.1** wrapper. Sync the project and run the `app` configuration, or use `npm run build:android` to create the debug APK.
4. Set `ANDROID_STUDIO_JBR` if Android Studio uses a custom location. The scripts resolve the SDK from `android/local.properties`, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, then `%LOCALAPPDATA%\Android\Sdk`.

Build the distributables with `npm run build:windows` and `npm run build:android:release`. Use the Android production keystore and verify the artifacts before uploading. [Release build, signing and verification](docs/release.md)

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
| `dist/CompassLink-V1.0.0/`                               | Generated Windows installer, Android APKs, licenses, and checksums                |
| `android/app/src/`                                       | Android UI, profile editor, touch and motion processing, transport, and JVM tests |
| pc/server.js, pc/network/                                | Sensor receiver, authenticated Android transport, pairing and discovery           |
| pc/windows/desktop/, pc/desktop-ipc.js                   | Native UI, local diagnostics and private process IPC                              |
| `pc/controller.js`, `pc/windows-input.js`, `pc/gamepad/` | Input validation, routing, and Windows output state                               |
| `pc/windows/`                                            | Native Windows input and virtual-device helpers                                   |
| `scripts/`                                               | Android builds and connections, Windows runtime setup, and cleanup                |
| `tests/`                                                 | Desktop and integration tests                                                     |

## Connection security

The receiver uses a persistent installation identity and TLS public-key pinning. QR pairing uses the full fingerprint and a short-lived, single-use ticket. Typed-code pairing uses OPAQUE bound to the PC’s TLS public key. After either flow, Android stores the verified fingerprint and encrypts its credential with an Android Keystore key. Windows stores the identity and hashed credential verifiers in the current user’s `%LOCALAPPDATA%\CompassLink` directory. The Windows interface manages the receiver over inherited local process pipes. See the [transport protocol](docs/transport.md).

## Streaming Behavior

Orientation and accelerometer listeners request a 20 ms interval. The gyro listener requests 10 ms when needed for motion. The Motion page shows measured sensor event rates, which depend on the phone. Telemetry sends the latest sample on a roughly 20 ms cadence. Touch-look reports use a separate ordered path so diagnostic refresh does not set the pointer update rate.

Android sends newline-delimited JSON over TLS 1.2 or later on TCP `8766` by default. The legacy ADB receiver listens only on `127.0.0.1:8765`. Orientation samples use normalized `[x, y, z, w]` quaternions on the PC. The rotation-vector sensor can provide magnetic heading. The game rotation sensor reports relative heading and can drift. Recenter adjusts the relative motion reference while keeping the absolute phone model intact. The displayed sample age measures elapsed time since PC receipt.

## Desktop receiver interface

The Windows app owns the receiver process and exchanges versioned, bounded JSON messages over its standard input and output. Local pairing, settings, binding capture and diagnostics use this channel. Android continues to use the existing authenticated TLS transport.

## Running Tests and Maintenance

In Android Studio, run the tests under `android/app/src/test/` or run `assembleDebug`, `lintDebug`, and `testDebugUnitTest` from the Gradle tool window. The Windows terminal equivalent is `npm run test:android`.

```powershell
npm ci
npm test
npm run format:check
npm run test:android
npm run start:gamepad -- -BuildOnly
```

Use `npm run test:android -- -Package` to build and verify a debug APK and checksum under `dist/`. With builds stopped, `npm run clean` removes Android intermediates and the three Windows projects' generated `bin/` and `obj/` directories. Close Android Studio before running `npm run clean -- -BuildCaches` to also remove Android build outputs and project caches. Both commands preserve `.tools/`, `dist/`, `outputs/`, `profiles/` and `work/`.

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
- **Connected, but no Windows input** — Check that the profile synchronized and that the required Windows input backends are ready. **Connect → Diagnostics** shows TLS and network status. Controller Diagnostics reports controller and profile readiness separately.
- **Virtual gamepad stays inactive** — Verify the driver and helper, then check that an XInput slot is available.
- **A game ignores keyboard or mouse input** — Choose **Enable virtual USB** before Play Mode. Confirm that Controller Diagnostics reports **Virtual USB HID Keyboard and Mouse connected**. When using software input, launch the game and receiver normally so they run at the same privilege level.
- **Motion output is idle** — Check sensor availability, the active mapping, and the gyro enable control. Tap **Recenter** to capture a new neutral pose.
- **The app behaves like an earlier build** — Deploy again with Android Studio's **Run** button, then reconnect. If you generated an APK for manual installation, use `-Reinstall`.

## Known Limitations

- The Windows installer targets x64. Virtual Xbox output depends on the signed USB/IP driver and a free XInput slot. Game and anti-cheat compatibility varies.
- Gyroscope and orientation features depend on the phone’s sensors. Bluetooth Classic can have more variable latency than an IP connection.
- Guest networks, some hotspots and VPNs can block discovery or peer connections. Direct IP pairing still requires a reachable receiver address.

## References and Attribution

- [Android Debug Bridge and wireless debugging](https://developer.android.com/tools/adb)
- [Android Studio Gradle JDK settings](https://developer.android.com/build/jdks)
- [Android motion sensors and device coordinates](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion)
- The Windows helper uses pinned HIDMaestro binaries and retrieves their upstream notices during setup.
