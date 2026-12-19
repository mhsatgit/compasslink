# Development and release builds

## Prerequisites

Install Node.js and npm, then restore the locked packages from the repository root:

    npm ci

The package declares Node.js 18 or later. The current CI and optimized Windows build use Node 24.19.0. The Windows release build also needs Inno Setup 6.4 or 7 and the .NET 10.0.404 SDK; the script can use the pinned runtime and compiler downloads when online. Set COMPASSLINK_ISCC to the full ISCC.exe path if Inno Setup is not in a standard location.

For Android builds, use Android Studio with AGP 9.5 support, its JBR 25, Gradle 9.9.1 wrapper, Android 17 / API 37.0 SDK, Build Tools 37.0.0, and Platform-Tools. The app targets API 35 and supports API 26 and later. SDK lookup checks android/local.properties, ANDROID_HOME, ANDROID_SDK_ROOT, then the standard per-user Android SDK directory. ANDROID_STUDIO_JBR can select a custom JBR.

## Build

Run the Windows offline installer build:

    npm run build:windows

Build the Android debug APK or release APK:

    npm run build:android
    npm run build:android:release

The default Windows candidate output is under dist/CompassLink-V1.0.0. Build and release scripts collect runtime files, licenses, and checksums. The Windows Setup installs the app, runtime, USB helper, and uninstaller. Receiver identity and paired-device data stay in the current desktop user's %LOCALAPPDATA%\CompassLink. Setup can add local firewall rules for TCP 8766 and UDP 5353 and 8766.

## Release signing and verification

Keep the production Android keystore outside the repository. The release build accepts a keystore and alias as parameters or through COMPASSLINK_ANDROID_KEYSTORE, COMPASSLINK_ANDROID_KEY_ALIAS, COMPASSLINK_ANDROID_STORE_PASS, and COMPASSLINK_ANDROID_KEY_PASS.

    npm run build:android:release -- -Keystore 'C:\secure\compasslink.jks' -KeyAlias 'release'
    npm run verify:release
    npm run verify:release -- -Production

An in-place Android update needs the same signing certificate or a supported key lineage. The debug APK is for testing; the unsigned release APK is a signing input. Production verification requires a release-signed APK and checks its package, version, and signing certificate. Sign Windows Setup with an Authenticode certificate before computing production hashes when one is available. Keep the R8 mapping file with its matching Android build for crash analysis.

Windows Setup uses the signed usbip-win2 0.9.8.1 host-controller package from pinned HIDMaestro 2.3.0. Driver setup asks for consent and writes a verification log under the protected Program Files install directory. Windows may require a restart; finish verification from **Settings → Verify driver**. The WPF app and receiver run as the user. Creating virtual Xbox or USB HID devices requires session elevation through the helper. See [HIDMaestro driver documentation](https://hidmaestro.org/docs/reference/driver-install-and-signing/).

## Run and test

The headless Node receiver can be launched from a terminal:

    npm start

Run desktop tests, formatting checks, and Android checks:

    npm test
    npm run format:check
    npm run test:android

Android Studio can run tests in android/app/src/test or run assembleDebug, lintDebug, and testDebugUnitTest from Gradle. The Windows release verification matrix should include a clean install and upgrade, driver lifecycle, desktop navigation and DPI, pairing across available transports, phone profile playback, and Android smoke tests. Exercise emergency release while controls are held and confirm keys, buttons, and axes return to neutral.

Native hardware tests are opt-in. Run the SendInput test on an interactive Windows desktop before starting the USB helper. Run HID/XInput cases only after the signed driver and helper are available:

    $env:COMPASSLINK_NATIVE_SENDINPUT_TEST = '1'
    node --test tests/gamepad-native.test.js
    Remove-Item Env:COMPASSLINK_NATIVE_SENDINPUT_TEST

    npm run start:gamepad
    $env:COMPASSLINK_NATIVE_GAMEPAD_TEST = '1'
    node --test tests/gamepad-native.test.js
    Remove-Item Env:COMPASSLINK_NATIVE_GAMEPAD_TEST

Physical multi-touch, motion feel, vibration, transport conditions, and native device behavior require a real phone and Windows hardware. See [Troubleshooting](troubleshooting.md) for common setup issues and [Transport](transport.md) for the protocol.

## Legacy ADB development tunnel

For development, enable USB or wireless debugging and start the receiver. In another terminal:

    npm run connect:prebuilt:usb
    npm run connect:prebuilt:wireless -- -Pair

The scripts forward the local TCP socket and launch Android with an authorization grant. Select an existing grant under **Connect → Advanced connection settings → Legacy ADB**. If ADB is unavailable from the Android SDK or PATH, the script can install pinned Platform-Tools in the user cache. Pass script options after npm's -- separator.

| Option | Purpose |
| --- | --- |
| -Address IP:PORT | Supply the current wireless connection address |
| -Pair | Pair before connecting wirelessly |
| -PairAddress IP:PORT | Supply the pairing address and enter the code interactively |
| -Reinstall | Reinstall a source-built APK using a connect:usb or connect:wireless command |
| -SkipInstall | Set up the tunnel and launch the installed companion |

See [Android Debug Bridge](https://developer.android.com/tools/adb) and [Android Studio Gradle JDK setup](https://developer.android.com/build/jdks).

## Main source areas

| Path | Purpose |
| --- | --- |
| android/app/src/ | Android UI, profile editor, touch and motion processing, transport, and JVM tests |
| pc/server.js and pc/network/ | Receiver, authenticated transport, pairing, and discovery |
| pc/windows/desktop/ and pc/desktop-ipc.js | Windows UI, diagnostics, and private process IPC |
| pc/controller.js and pc/gamepad/ | Input validation, routing, and Windows output state |
| scripts/ | Build, connection, Windows runtime setup, and cleanup |
| tests/ | Desktop and integration coverage |
