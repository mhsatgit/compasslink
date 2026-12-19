# Install and connect

## Requirements

- Windows 10 22H2 or Windows 11 on x64.
- Android 8 or later.
- A reachable local network for IP connections. Internet access is not required for normal use.

Download the Windows setup executable, Android APK, and hash manifest from [GitHub Releases](https://github.com/mhsatgit/CompassLink/releases). Check the artifact hashes against the manifest. Install the APK, run Windows Setup, then launch CompassLink.

## Pair a phone

1. In the Windows app, open **Devices → Pair new phone**.
2. On Android, open **Connect** and scan the QR code or enter the case-sensitive pairing code.
3. Confirm the PC identity if prompted. Pairing saves the verified PC and allows reconnecting later.
4. In Android **Controllers**, choose a profile and tap **Play**.

QR invitations and pairing codes expire after two minutes or when a phone pairs. To remove a phone’s authorization, use **Devices → Revoke** in Windows. To remove a saved PC from Android, open **Saved PCs** and choose **Forget PC**. **Disconnect** also stops automatic reconnect until you select a PC again.

## Choose a connection

CompassLink supports local Wi-Fi, phone or Windows hotspots, USB tethering, and Bluetooth Classic.

- **Wi-Fi:** Put both devices on a network that allows local device connections.
- **Android hotspot:** Join the phone hotspot from Windows, then pair normally.
- **Windows hotspot:** Join the Windows Mobile hotspot from Android.
- **USB tethering:** Connect a data cable, enable USB tethering in Android settings, wait for the Windows network adapter, then pair. This is an IP network over USB and does not require USB debugging.
- **Bluetooth:** Pair using the same QR or code flow. Bluetooth can have more variable response time than Wi-Fi or USB tethering.

CompassLink uses IPv4 in this release. Guest-network isolation, VPN routes, managed firewall rules, or hotspot policies can prevent discovery or connections.

### Pair by IP

In Windows, open **Devices → Network settings → Receiver addresses** and **Pair new phone**. On Android, open the gear beside **Connections**, select **Connect by IP address**, and enter the receiver address, port, and code. The default port is 8766. Direct pairing uses the same secure code exchange and requires the phone to reach that address.

### Discovery and firewall

Setup can add program-scoped Windows Firewall rules for receiver TCP port 8766 and discovery UDP ports 5353 and 8766 on Private and Domain networks. On a trusted hotspot or tether adapter, set its Windows network profile to Private if policy allows. If multicast discovery is blocked, scan the QR code or pair by IP, provided TCP reachability is available.

## Stream motion and use a profile

Open **Sensors** for a local preview. The screen-aligned dial follows display rotation. Magnetic heading uses compass directions; relative heading uses the phone’s starting reference. A **Last known** reading is more than 200 ms old. Expand **Quaternion details** to inspect the sensor and raw axes.

Tap **Start streaming** to send orientation. The **Sent** count records orientation packets written during the stream. Switching tabs keeps streaming active; leaving the app stops it.

On Windows, use **Motion** to inspect orientation, pitch, yaw, roll, sample rate, and calibration. Drag the 3D phone model to orbit it. Use **Reset view** or Home to reset the model.

In **Controllers**, choose a built-in or custom profile and tap **Play**. Wait for profile synchronization before using the controls. **Pause** (or Android Back/Escape) opens play options:

- **Resume Play** returns to the controller.
- **Release All Inputs** clears held and latched controls and keeps play paused.
- **End session** stops the controller session.

Use **Edit** for a custom profile or **Edit a copy** for a built-in profile. **Add control** creates controls; **Properties** and **Input bindings** configure the selected control. **Undo** restores a deleted control before leaving the editor. Export a custom profile with **More → Export profile bundle**; **Import JSON** accepts a profile or bundle.

Built-in virtual Xbox output needs a free XInput slot and the signed USB/IP host driver. Windows Setup can install the signed usbip-win2 driver through HIDMaestro. Approve driver setup in Setup, then enable **Enable virtual USB** in the Windows app and approve elevation when prompted. Software keyboard and mouse output works without enabling virtual USB. See [Windows and Android build details](building.md#release-signing-and-verification).

For pairing protocol, credentials, and transport behavior, see [Transport and security](transport.md).
