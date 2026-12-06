# CompassLink transport

## Receiver connections

| Listener                    | Default                                                 | Purpose                                                   |
| --------------------------- | ------------------------------------------------------- | --------------------------------------------------------- |
| Secure receiver             | TCP `8766` on enabled IPv4 adapters                     | TLS pairing, authentication, sensors and controller input |
| Bluetooth Classic           | Local RFCOMM service through the bundled Windows helper | The same authenticated TLS protocol                       |
| Legacy development receiver | TCP `127.0.0.1:8765`                                    | Explicit ADB reverse tunnel                               |

The WPF application owns the receiver process and exchanges versioned JSON over its inherited input and output pipes. Desktop device administration, pairing invitations and binding capture use this channel. The secure transport uses one TLS listener per eligible address and advertises those addresses through DNS-SD.

Android’s Connect tab handles discovery, saved PCs, QR and code pairing, and direct IPv4 pairing. Sensors and Controllers share the selected transport. Play starts only after the receiver acknowledges its profile. On disconnect, Android clears queued input and pauses Play. The receiver releases active inputs when the controller disconnects or its heartbeat lease expires.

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
- The receiver accepts administrative commands only over the native desktop process pipes. Pairing invites and input-capture offers expire, and status snapshots omit the private key and device credential verifiers.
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
