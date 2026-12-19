# Motion and controller controls

CompassLink supports touch controls, tilt controls, and gyroscope mappings. Configure a profile in **Controllers → Edit**. Test motion in the editor preview before saving, then use **Play → Recenter** to reset tracking during a session.

## Tilt button

Choose **Edit a copy** for a built-in tilt profile or **Edit** for a custom profile. Select the Tilt button, open its pencil menu, then choose **Properties → Tilt sensitivity**. Use **Set neutral** to test angle and timing in the preview without sending input to Windows. Tap **Apply**, then **Save**. Each Tilt control has independent sensitivity and left/right bindings.

| Sensitivity | First tap | Continuous hold |
| --- | ---: | ---: |
| 0% | 70° | 85° |
| 50% | 14° | 65° |
| 100% | 12° | 30° |

At the default 50%, a steady 25° turn targets 64 ms down and 165 ms up; a 45° turn targets 107 ms down and 100 ms up. Timing varies with the phone, connection, and game. A 2° release margin reduces chatter near thresholds. The **Driving** profile uses an analog Xbox stick with separate motion settings.

## Add a gyroscope

1. In a custom profile editor, choose **Add control → Pointer and motion → Gyroscope**. Position and size the control on the canvas.
2. Select it and open **Properties** or **Input bindings** to set geometry, label, colors, transparency, and outputs.
3. New gyroscopes start off in **Toggle** mode. Tap the control to turn it on or off. In Play, tap its badge to switch between **Hold** and **Toggle** for that session. A mode change releases the gyro. Set a permanent mode under **Activation behavior**; **Always active** is also available.
4. Under **Input sensor**, choose **Orientation / tilt** for output based on how far the phone is tilted from neutral, or **Raw gyroscope** for output based on rotation speed.
5. Under **Axis mappings**, choose Pitch, Yaw, or Roll, then add mappings for positive and negative rotation. Under **Axis tuning**, enable or invert an axis and adjust travel or rate, sensitivity, dead zone, smoothing, output limit, response curve, and digital press/release thresholds.
6. Under **Motion threshold and smoothing**, tune minimum rotation, sensitivity, and smoothing. New controls use a 1.5° threshold and 14 ms smoothing. Raw gyro axes require a deliberate rotation after 120 ms at rest; reversals during continuous movement respond immediately.
7. Use **Calibration and live preview** to test without sending input to the PC. Use **Set neutral** for orientation or **Calibrate bias** while the phone rests on a stable surface for raw gyro. Tap **Apply** and save.

Pitch is rotation about the screen’s horizontal axis, yaw about its vertical axis, and roll through the screen. Direction follows the current screen orientation. Use the live preview to verify direction before assigning outputs.

### Available outputs

| Output | Mappings |
| --- | --- |
| Keyboard | Supported keys and Shift, Ctrl, or Alt combinations |
| Mouse | Horizontal or vertical movement, left/middle/right buttons, and vertical scroll |
| Xbox | Left/right stick components, triggers, supported buttons, and D-pad |

Map both directions of a stick or mouse axis to the same component with opposite signs. Triggers use positive magnitude, so opposite directions can drive brake and throttle. A profile can contain up to eight gyroscopes and mix output types.

Orientation requires an Android rotation-vector sensor. A game rotation-vector sensor may also work, but its reference can reset when listening stops. Raw rate requires a physical gyroscope. Orientation is intended for bounded tilt around a neutral pose; use raw gyro for repeated full turns. Built-in profiles retain their existing layout-level motion settings. Custom profiles can add individual gyroscopes.

The receiver chooses the keyboard, mouse, and Xbox backends a layout needs. If outputs overlap, digital inputs remain down while any source owns them. Existing stick and trigger sources take priority over gyroscopes; among gyroscopes, the largest absolute analog command wins per component, with ties resolved by control ID. Gyroscope mouse and wheel conflicts follow canvas control order. Touch-look can run alongside mouse motion.

### Example mappings

| Use | Suggested setup |
| --- | --- |
| Aircraft | Orientation / tilt: Pitch to left stick Y, Roll to left stick X, and Yaw to right stick X. Map both directions. Use a touchscreen slider for throttle. |
| FPS aim | Raw gyroscope: positive pitch up, negative pitch down, positive yaw left, negative yaw right. Disable roll. |
| Racing | Orientation / tilt: Roll to left stick X. Optionally map positive and negative Pitch to accelerator and brake triggers. |
| Keyboard flight | Orientation / tilt: Pitch to W/S, Roll to A/D, and Yaw to Q/E. Set press and release thresholds with a margin. |

## Touch and play options

Use **Hold** for press-and-release behavior or **Toggle** to latch an input until tapped again. Enable **Show mini mode switch during Play** to change modes in-session; **Pause → Button modes** remains available if the layout has no room for the switch. A latched control has a persistent outline. Touch vibration is configured under **Layout settings → Profile options**.

For left or right mouse buttons, enable **Move cursor while pressing** in **Button behavior** and tune its drag sensitivity and inversion. For pointer movement from unused screen space, add **Pointer and motion → Full-screen touch-look** and tune its sensitivity separately.

Add **Switch profile** to change profiles during play. Switching releases held input and waits for the next profile to synchronize. Play and Edit share a cutout-safe canvas. Drag Pause or the editor pencil to move it. The Recenter control appears during motion play.

Choose **System**, **Portrait**, or **Landscape** beside a profile preview to set its play orientation. **System** follows the device’s current orientation. Profile preview and custom layouts are managed from **My layouts**.
