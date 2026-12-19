# Troubleshooting

## The PC does not appear

Confirm that local connections are enabled in the Windows app. Check the active network adapter, Windows Firewall rules, and whether a guest network or hotspot blocks device-to-device traffic. Try QR pairing or connect by IP. For USB tethering, wait for the Windows network adapter to appear. Bluetooth is another pairing option when multicast discovery is unavailable.

Setup can create program-scoped rules for TCP 8766 and UDP 5353 and 8766 on Private and Domain networks. A trusted hotspot or tethering adapter may need a Private Windows network profile. Follow local network policy when changing it.

## Pairing or identity verification fails

Pairing invitations expire after two minutes or once another phone pairs. Create a new invitation and retry. If a phone was revoked, open a new pairing window. If the saved PC’s identity changed, verify the new QR or code pairing before saving it again.

## The phone connects but sends no Windows input

Wait for the controller profile to synchronize. Check **Connect → Diagnostics** for TLS and network status, and Windows **Controller Diagnostics** for profile readiness and the input backends required by that layout. Confirm the selected profile is active and that its controls are bound to outputs.

## Virtual Xbox or USB input is unavailable

Use **Settings → Verify driver** or **Repair driver**, then inspect the driver verification log. Enable **Enable virtual USB** in the Windows app and approve elevation for the session. Xbox output also requires an available XInput slot. If the play session was already running, end it and tap **Play** again after enabling virtual USB.

For keyboard or mouse behavior in a game, check whether the profile uses software input or virtual USB HID. Some games require virtual USB. When using software input, run the game and receiver at the same privilege level.

## Motion is idle or points the wrong way

Check that the phone has the required sensor and that the active gyro is enabled. Orientation needs a rotation-vector sensor; raw rate needs a physical gyroscope. Use the editor's live preview to check the direction and calibration without sending input to Windows. Tap **Recenter** in Play to reset the neutral pose. For raw gyro, calibrate bias while the phone rests on a stable surface.

## Android appears to run an older build

Deploy again with Android Studio's Run action, or reinstall the generated APK with the development connection script's -Reinstall option. Reconnect after installation.

## Known limitations

- The Windows installer targets x64.
- Virtual Xbox depends on the signed USB/IP host driver, a free XInput slot, and game compatibility. Anti-cheat compatibility varies.
- Motion features depend on the phone's sensors. Bluetooth Classic can have more variable latency than an IP connection.
- Guest networks, some hotspots, VPNs, and firewall policy can block discovery or peer connections. Direct IP still requires a reachable receiver address.
- CompassLink uses IPv4 in this release.

## References

- [Android motion sensors and device coordinates](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion)
- [Android Debug Bridge and wireless debugging](https://developer.android.com/tools/adb)
- [HIDMaestro virtual device privileges](https://hidmaestro.org/docs/reference/driver-install-and-signing/)
