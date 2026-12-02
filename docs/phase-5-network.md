# CompassLink Phase 5.1 and 5.2

## Baseline

The starting commit was `ae1a17f`, **Add universal motion mapping and USB HID mouse support**. Android used one socket to send orientation samples, ordered touch input and controller messages to `127.0.0.1:8765`. The PowerShell connection script created an ADB reverse tunnel, wrote the desktop controller grant, and launched Android with that grant. The app's Connect screen checked whether the local tunnel could reach the receiver. Sensor frames on the legacy receiver could arrive without a controller grant.

The desktop parsed newline-delimited JSON and routed typed packets through the controller engine. That engine owned Windows input, profile validation, sequence and revision checks, and the heartbeat lease. The dashboard read state on HTTP loopback. Android's Sensors and Controllers tabs used the same transport, and Play waited for profile acknowledgment before enabling input. The baseline desktop suite passed 51 tests with three opt-in native tests skipped. Android assemble, JVM tests and lint passed using the installed Android Studio toolchain.

## Architecture and navigation

| Listener             | Default                             | Responsibility                                       |
| -------------------- | ----------------------------------- | ---------------------------------------------------- |
| Local HTTP dashboard | `127.0.0.1:8000`                    | 3D view, input status, phone pairing and diagnostics |
| Secure receiver      | TCP `8766` on enabled IPv4 adapters | TLS, pairing, authentication and authenticated input |
| Legacy receiver      | `127.0.0.1:8765`                    | Explicit ADB development fallback                    |

Android's Connect tab shows link status, QR and eight-character code pairing, a controller layout preview, saved PCs, and discovered PCs. The gear opens Advanced connection settings. Direct IP pairing passes a single explicitly entered IPv4 address and port to the existing secure code exchange. Legacy ADB settings reuse the authorization provisioned by the Windows connection script. Connection help covers each network topology and offers a system settings shortcut for tethering. Pairing and management forms are dialogs inside Connect. System Back cancels pending pairing on Connect, returns from Sensors or Controllers to Connect, and retains the existing Play, pause and editor behavior. The existing application shell places navigation below content in portrait and uses a rail when space permits.

The connection manager owns selection, pairing state, discovery visibility and the pinned receiver configuration. Starting a profile sends its existing descriptor through the current link. Both connectors use the same transport, bounded queues, profile acknowledgment and controller protocol 5. Native input ownership and profile schema 6 continue to be shared. Android pauses Play on a connection failure, clears queued input and waits for profile acknowledgment after reconnect. Held inputs are discarded and fresh input requires Play to be active. Moving to the background closes the transport and stops sensor streaming.

The desktop binds one TLS listener per eligible adapter address, publishes DNS-SD records and updates listeners when addresses change. Both TLS and ADB use the same framed parser and controller engine. A new secure controller connection replaces the previous secure controller socket. Authenticated binding capture uses an independent socket with a capture-only permission. The shared controller engine maintains one native input session across the secure and legacy receivers.

## Connection protocol 1

Every packet is one UTF-8 JSON object followed by a newline. The connection messages have a `link.` prefix and integer `version: 1`. The receiver requires TLS 1.2 or later over IP or Bluetooth Classic RFCOMM. The default frame limit is 4 KiB, with up to 32 KiB for existing controller profiles. There is an authentication deadline, an idle timeout and a per-connection frame-rate limit.

| Direction              | Type                                                         | Fields and effect                                                                                                          |
| ---------------------- | ------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------- |
| Android → PC           | `link.identity`                                              | Obtains the installation identity after the phone verifies the public-key fingerprint                                      |
| PC → Android           | `link.identity`                                              | `serverId` and `serverName`                                                                                                |
| Android → PC           | `link.pair`                                                  | Server ID, phone name, and the QR invitation ticket. A valid ticket pairs immediately.                                     |
| Android → PC → Android | `link.code.start`, `link.code.challenge`, `link.code.finish` | An OPAQUE exchange binds the pairing code to the actual PC certificate. A successful proof consumes the shared invitation. |
| PC → Android           | `link.paired`                                                | Assigned `deviceId` and strong random `credential`. Issued after authentication and ends this pairing socket               |
| Android → PC           | `link.authenticate`                                          | `serverId`, `deviceId`, `credential`, and `purpose` of `controller` or `capture`                                           |
| PC → Android           | `link.authenticated`                                         | Fresh connection `sessionId` and a `token` restricted to the authenticated socket                                          |
| Android → PC           | `link.ping`                                                  | Monotonic `nonce` and optional last measured `rttMs`                                                                       |
| PC → Android           | `link.pong`                                                  | Echoed `nonce` for RTT measurement                                                                                         |
| PC → Android           | `link.error`                                                 | A structured error `code` and socket close for unauthorized or invalid negotiation                                         |

QR invitations use version 2. They carry the stable PC identity, TLS public-key fingerprint, network and Bluetooth endpoints, a single-use ticket, and an expiry. The eight-character alternative uses OPAQUE with the PC fingerprint as the server identity. The first valid QR or code proof consumes both routes. TLS and controller session frames continue to use the existing protocol versions.

The `_compasslink._tcp.local.` records publish service identity, candidate address, port and compatibility metadata. Android treats this information as untrusted until the TLS pin matches. A changed key requires fresh user verification. Remembered PCs retry the last reachable endpoint and use newly discovered addresses for that identity. Android uses network-specific sockets for matching local routes and can use the normal route for tethering interfaces that Android does not expose as a client network.

## Storage and administration

- The Windows receiver stores its installation ID, certificate and key, configuration and SHA-256 device credential verifiers under the current user's `%LOCALAPPDATA%\CompassLink` directory. It uses atomic file updates and the directory's per-user Windows permissions.
- Android encrypts its paired registry with AES-GCM and an Android Keystore key in app-private no-backup storage.
- A revoked phone's authenticated sockets close immediately. Forgetting a PC on Android removes its locally stored credential.
- The dashboard binds to loopback. Administrative writes require an allowed loopback Host, exact local Origin, JSON content type and a per-process CSRF value. Device and adapter names are rendered as text.
- Before authentication, the TLS socket accepts only identity, pairing and authentication messages. An authenticated capture socket can offer a binding capture and cannot submit sensor or controller data. Controller sockets continue to require the existing version 5 input, sequence and profile checks.

## Typed-code client

The Android asset `pairing/opaque.mjs` is the browser build from the locked `@serenity-kit/opaque@1.1.0` package. The app exposes only packaged assets to an isolated WebView. The receiver and phone authenticate an eight-character invitation without transmitting the code. For a dependency update, refresh the vendored asset and license from the same npm package and rerun code pairing.

## Dependencies

| Dependency                     | License             | Use                                                                                |
| ------------------------------ | ------------------- | ---------------------------------------------------------------------------------- |
| `multicast-dns@7.2.5`          | MIT                 | Encodes and sends DNS-SD records on selected interfaces                            |
| `node-forge@1.4.4`             | BSD-3-Clause option | Issues the local X.509 certificate. Node creates the RSA key pair and provides TLS |
| `qrcode@1.5.4`                 | MIT                 | Generates the pairing image entirely on the PC                                     |
| `zxing-android-embedded:4.3.0` | Apache-2.0          | Offline camera-based QR scanning within Android's supported API range              |

Node dependency versions are pinned in `package-lock.json`. The Android scanner is pinned in the app build file. The app keeps target API 35 and minimum API 26. Targeting API 37 in a later release will require handling Android's local network permission for direct IP access. [Android local network permissions](https://developer.android.com/privacy-and-security/local-network-permission)

## Implementation inventory

| File                                                                                                                      | Change                                                                                         |
| ------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------- |
| `android/app/src/main/java/com/compasslink3d/ConnectScreen.kt`                                                            | Connection status, discovery, saved PCs and last-played controller preview                     |
| `android/app/src/main/java/com/compasslink3d/ConnectionDialogs.kt`                                                        | Code pairing, advanced IP pairing and legacy ADB dialogs                                       |
| `android/app/src/main/java/com/compasslink3d/ConnectionManager.kt`                                                        | New connection state, selection, pairing cancellation and discovery lifecycle                  |
| `android/app/src/main/java/com/compasslink3d/ConnectionProtocol.kt`                                                       | New versioned endpoints, invitation and fingerprint parsing                                    |
| `android/app/src/main/java/com/compasslink3d/ControllerTransport.kt`                                                      | Replaces `UsbSensorTransport.kt` and supports both connectors, reconnect backoff and RTT       |
| `android/app/src/main/java/com/compasslink3d/PairedComputerStore.kt`                                                      | New Keystore-backed atomic registry                                                            |
| `android/app/src/main/java/com/compasslink3d/ReceiverDiscovery.kt`                                                        | New Android NSD receiver with older-API resolution fallback                                    |
| `android/app/src/main/java/com/compasslink3d/SecureConnection.kt`                                                         | New TLS pinning, Android network routing, authentication and legacy ADB connector              |
| `android/app/src/main/java/com/compasslink3d/MainActivity.kt`, `WorkspaceUi.kt`                                           | Wired connection UI into existing navigation and removed the previous ADB reachability diagram |
| `android/app/src/main/java/com/compasslink3d/BindingCapture.kt`, `ControllerEditor.kt`                                    | Reused connector authentication for editor capture                                             |
| `android/app/src/main/java/com/compasslink3d/TouchPointer.kt`                                                             | Exposes queue length for connection diagnostics                                                |
| `android/app/build.gradle.kts`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/values/strings.xml` | Scanner dependency and permissions, connection strings                                         |
| `android/app/src/test/java/com/compasslink3d/ConnectionProtocolTest.kt`                                                   | New endpoint, invitation, pin and retry tests                                                  |
| `pc/network/identity.js`, `pc/network/discovery.js`, `pc/network/receiver.js`                                             | New identity and atomic files, DNS-SD advertisement, TLS and authorization                     |
| `pc/server.js`, `pc/controller.js`, `pc/input-capture.js`                                                                 | Shared parser and engine integration, socket-scoped grants and loopback management             |
| `pc/devices.js`, `pc/index.html`, `pc/styles.css`, `pc/dashboard.js`                                                      | Devices panel, pairing display, accessible controls and actual transport labels                |
| `scripts/setup-network.ps1`, `scripts/test-navigation.ps1`                                                                | Windows firewall inspection and optional scoped rules, Android navigation checks               |
| `tests/network.test.js`                                                                                                   | New TLS, pairing, authentication, frame, input and management integration tests                |
| `package.json`, `package-lock.json`                                                                                       | Pinned desktop dependencies                                                                    |
| `apk/CompassLink3D.apk`, `apk/CompassLink3D.apk.sha256`                                                                   | Updated signed debug APK and verified checksum                                                 |
| `README.md`, `docs/phase-5-network.md`                                                                                    | Setup, troubleshooting, security, protocol and verification                                    |

## QR and pairing code verification

- The old CompassLink pairing was removed from both the Windows PC and the OnePlus Nord 5. The phone then joined by entering the eight-character code and connected over Wi-Fi without a Windows approval step. The receiver consumed the invitation and the phone had no ADB reverse tunnel.
- The signed APK reconnected securely over Bluetooth with all CompassLink network listeners disabled. The phone and PC already had a system Bluetooth bond. After restoring the listeners and relaunching the app, the phone reconnected over Wi-Fi with the same CompassLink pairing.
- The desktop suite passed 60 tests, with three opt-in native tests skipped. It exercised QR auto-pairing, one-time use, wrong codes, attempt limits, and rejection when the pairing proof does not match the TLS peer. The Android build, JVM tests and lint passed. The scanner opens its camera preview and Back returns to Connect.
- A OnePlus Nord 5 hosted a hotspot and the Windows PC joined it. Scanning the live dashboard QR code established an authenticated IP session from the hotspot gateway and consumed the one-time invitation.
- On the same phone, the updated APK showed the controller layout preview and Play shortcut on Connections. The gear opened both advanced dialogs. Entering the PC's IPv4 address, receiver port and a fresh eight-character code established a new authenticated hotspot session and consumed the invitation. Wireless ADB drove the UI without a reverse tunnel during direct pairing.
- The Play shortcut opened the controller. Choosing the saved Legacy ADB authorization in Advanced connection settings streamed 63 sensor frames over a temporary reverse tunnel in two seconds. Removing the tunnel and reopening the app restored the secure hotspot session.
- The remaining physical pairing checks include the Windows-hosted hotspot role, Bluetooth-only first pairing without a system bond, and additional Android models.

## Earlier transport verification and Phase 6

- Desktop checks passed with a clean `npm ci`, 58 standard tests, and all three opt-in native Windows tests in a separate run. The standard suite includes seven secure receiver tests. The pinned dependencies reported zero npm audit findings. The Windows gamepad helper built successfully to an isolated output directory while the installed helper was running.
- Android assemble, 67 JVM tests and `lintDebug` passed. Lint reported zero errors and 18 warnings. The verified APK uses the previous prebuilt's signing certificate. The physical navigation suite passed the Connect form, Sensors, Play, Back, Escape, paused and nested editor paths. The gyroscope suite passed the rotation-vector preview, neutral calibration, nested axis forms and draft discard.
- A physical layout check confirmed that pairing remained available in portrait and that the landscape Connect screen showed both pairing actions above the fold beside the navigation rail. Revoking the test phone closed its live session, and the app showed that it had to pair again. The isolated pairing was removed from both devices.
- A physical OnePlus phone discovered the Windows Wi-Fi endpoint, paired from the prefilled IPv4 form with independent fingerprint verification, authenticated, and sent live rotation frames. The dashboard’s 3D view rendered the live samples. The same paired phone resumed streaming after the receiver process restarted. Wireless ADB drove the phone UI during verification. The verification receiver's legacy listener used a separate ephemeral port and the phone had no reverse tunnel.
- A 24-sample Wi-Fi run at two-second intervals measured 9–21 ms network RTT, with a 12 ms median and 19 ms p95. The receiver measured 29–32 rotation samples per second. RTT measures a TLS ping/pong round trip. The throughput measurement counts incoming rotation frames.
- The physical legacy wireless ADB fallback delivered 303 rotation samples in 10.07 seconds, or 30.0 samples per second, after explicitly selecting the fallback. The temporary reverse tunnel was removed after this separate test.
- The desktop QR generator and the Android app's ZXing decoder round-tripped an eight-endpoint invitation offline. Desktop integration tests exercised one-time token use, expiration and approval. A physical camera scan remains part of the hardware matrix.
- The firewall script displayed the live adapter and listener state. The scoped TCP and discovery rule paths passed `-WhatIf`.

The physical matrix still requires Ethernet, both hotspot roles, USB tethering and cable removal, QR camera scanning from the dashboard, offline and multicast-blocked networks, a receiver IP change, and a run with both Android debugging modes disabled. Extended profile coverage and a longer comparison of RTT, profile timing, native input rate and resource use across ADB, Wi-Fi, hotspot and USB tethering also remain pending.

The [README](../README.md#getting-started) includes the installation, pairing and troubleshooting steps.

The receiver can be started and stopped through `createCompassServer({ network: {} })`. It exposes `devices.snapshot()` and `devices.command()` within the desktop process for a future tray app. Phase 6 can reuse these functions and the local dashboard. Distribution readiness depends on completing the physical networking matrix and the longer performance comparison.

Suggested commit message

```text
Add secure LAN discovery, pairing and controller transport
```
