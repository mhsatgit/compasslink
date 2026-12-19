# CompassLink

![Verify](https://github.com/mhsatgit/CompassLink/actions/workflows/verify.yml/badge.svg)
![Version](https://img.shields.io/badge/version-1.1.0-blue.svg)
![Windows](https://img.shields.io/badge/Windows-11%20x64-0078d4)
![Android](https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white)
![Connection](https://img.shields.io/badge/Connection-Secure%20local%20network-009688)

CompassLink turns an Android phone into a customizable controller for Windows. Use touch layouts, keyboard and mouse controls, tilt or gyro motion, and virtual Xbox input. The Windows app provides a live 3D phone view and connection and controller diagnostics. Pair over local Wi-Fi, a hotspot, USB tethering, or Bluetooth. Normal use works offline.

## Features

- Custom layouts with buttons, sticks, triggers, sliders, and touch-look.
- Motion controls that map orientation or raw gyro to mouse, keyboard, and Xbox outputs.
- Secure QR and code pairing, saved PCs, and reconnection.
- Live sensor, controller, and Windows XInput diagnostics.
- Profile editing, import, export, and in-session profile switching.

## Getting Started

### Download and install

1. Download the Windows setup executable, Android APK, and matching checksum manifest from [GitHub Releases](https://github.com/mhsatgit/CompassLink/releases). Verify the files against that release's manifest.
2. Install the APK on Android 8 or later.
3. Run CompassLink Setup on Windows 10 22H2 or Windows 11 x64. If you need virtual Xbox or USB HID keyboard and mouse, approve Setup's driver step. Setup checks for a compatible host controller and, if needed, installs the signed usbip-win2 driver package distributed through HIDMaestro. It verifies the driver and records a log. Restart Windows if requested, then finish verification under **Settings → Verify driver**.
4. Launch CompassLink on Windows. In **Devices → Pair new phone**, display the QR code or case-sensitive pairing code.
5. On Android, open **Connect**, scan the QR code or enter the pairing code, then choose a controller in **Controllers** and tap **Play**.

Both devices need a reachable local connection. Put them on the same Wi-Fi, connect Windows to the phone hotspot, connect Android to a Windows hotspot, or use USB tethering. USB tethering uses an IP network over the cable and does not require USB debugging. Bluetooth Classic is also supported and may have more variable latency.

Setup can add program-scoped Windows Firewall rules for receiver TCP port 8766 and discovery UDP ports 5353 and 8766. If discovery is blocked, try QR pairing or **Connect by IP address**. Software keyboard and mouse input works without the virtual driver. Virtual Xbox and USB HID device creation requires the signed driver and approval to enable **Enable virtual USB** in the Windows app for that session. See the [connection guide](docs/getting-started.md) for saved PCs, network setup, and play controls, and [transport details](docs/transport.md) for pairing security.

### Build from source

Install Node.js and npm, restore packages with **npm ci**, then use **npm run build:windows** for Windows Setup and **npm run build:android** for a debug APK. Android release builds use **npm run build:android:release** and require the configured signing key for a production-signed APK. Android builds also need the Android SDK and JDK described in the [build guide](docs/building.md).

## Tech stack

| Area            | Technologies                                | Role                                                                       |
| --------------- | ------------------------------------------- | -------------------------------------------------------------------------- |
| Android app     | Kotlin, Android SensorManager, Gradle       | Touch controller, motion processing, profiles, and secure phone connection |
| Windows desktop | WPF, C#, .NET 10                            | Pairing, 3D phone view, settings, and diagnostics                          |
| Receiver        | Node.js                                     | Authenticated transport, discovery, profile handling, and input routing    |
| Windows input   | C#, PowerShell, HIDMaestro, usbip-win2      | Keyboard, mouse, Bluetooth, and virtual Xbox/USB devices                   |
| Connection      | TCP/TLS, mDNS/DNS-SD, private process pipes | Secure local phone transport and desktop-to-receiver communication         |

## Project structure

| Folder                         | Contents                                                         |
| ------------------------------ | ---------------------------------------------------------------- |
| **android/app/src/main/**      | Kotlin application code, Android resources, and packaged assets  |
| **android/app/src/test/**      | Android JVM unit tests                                           |
| **pc/network/**                | Pairing, identity, discovery, adapters, and receiver networking  |
| **pc/windows/desktop/**        | Native WPF desktop application and its pages                     |
| **pc/windows/gamepad-host/**   | Session-elevated virtual input helper                            |
| **pc/windows/bluetooth-host/** | Bluetooth Classic helper                                         |
| **scripts/**                   | Build, install, connection, verification, and cleanup scripts    |
| **tests/**                     | Node tests, integration coverage, and desktop preview replays    |
| **docs/**                      | Connection, motion, build, troubleshooting, and transport guides |
| **.github/workflows/**         | CI and repository verification workflows                         |

## Troubleshooting

- **No nearby PC appears:** Confirm local connections are enabled, both devices can reach each other, and Windows Firewall allows CompassLink on the active network. Try scanning the QR code, pairing by IP, or using Bluetooth. Guest Wi-Fi and some hotspots block device-to-device traffic.
- **Pairing fails or times out:** Create a fresh Windows pairing invitation; QR codes and codes expire after two minutes or after one phone pairs. If the phone was revoked or the PC identity changed, pair again and verify the displayed identity.
- **Connected, but no input reaches Windows:** Wait for the profile to synchronize. Check Android **Connect → Diagnostics** and Windows **Controller Diagnostics** for profile and input-backend status.
- **Virtual Xbox or USB input is unavailable:** Check **Settings → Verify driver** or **Repair driver**, inspect the driver log, and confirm an XInput slot is available. Enable virtual USB in the Windows app and approve elevation. End and restart Play if the session was already active.
- **A game ignores keyboard or mouse input:** Some games require virtual USB HID. With software input, run the game and CompassLink at the same Windows privilege level.
- **Motion is idle or reversed:** Check sensor availability and gyro activation. Use the profile editor's motion preview to check direction and calibration, then tap **Recenter** during Play.
- **Android appears to run an older build:** Deploy again from Android Studio or reinstall the generated APK, then reconnect.

For more detail, see the [troubleshooting guide](docs/troubleshooting.md) and [motion controls guide](docs/motion-controls.md).

## License

CompassLink is licensed under the [MIT License](LICENSE). Third-party components and bundled driver notices are distributed with the release files.
