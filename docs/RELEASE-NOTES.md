# CompassLink V1.0.0 — First Stable Release

Proposed tag `v1.0.0`

- Turn an Android phone into a touchscreen, motion and virtual Xbox controller for Windows. Import and customize controller profiles, use Hold and Toggle inputs, and release all active inputs from Pause.
- Pair over a local network by QR or pairing code. Saved devices support reconnect over Wi-Fi, hotspot, USB tethering or Bluetooth Classic.
- Extract the Windows portable package and open CompassLink. It starts the receiver and opens the dashboard with live orientation, sensor telemetry, and controller and Windows input diagnostics.
- On dense layouts, Pause offers button modes when the mini switches cannot fit. Pause moves clear of visible calibration panels.

## Installation

1. Extract `CompassLink-Windows-v1.0.0-x64-Portable.zip` on Windows 11 x64 and run `CompassLink.exe`.
2. Install the production-signed `CompassLink-Android-v1.0.0.apk` on Android 8 or later.
3. Put both devices on a reachable local network. Open **Devices** on Windows and scan the QR code or enter the eight-character code in Android’s **Connect** tab.
4. For Xbox or virtual USB keyboard and mouse, install the signed USB/IP driver and start the virtual USB helper from the Windows launcher.

Compare binary downloads against `SHA256SUMS.txt` when the release is published. The Windows launcher uses the default browser and bundles the receiver runtime. The custom launcher is unsigned. Bluetooth responsiveness and compatibility with individual games depend on the adapter, driver and game. The Windows ZIP includes third-party notices.

[User setup and source code](https://github.com/mhsatgit/CompassLink)
