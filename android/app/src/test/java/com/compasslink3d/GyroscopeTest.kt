package com.compasslink3d

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class GyroscopeTest {
    private val start = 1_000_000_000L
    private val mouse = GyroRoute(Binding(BindingType.POINTER, "X"))
    private val keyboard = GyroRoute(Binding(BindingType.KEYBOARD, "W", listOf("CTRL")))
    private val xbox = GyroRoute(Binding(BindingType.GAMEPAD_AXIS, "LEFT_Y"), -1)
    private val settings = GyroscopeSettings(GyroEnable.ALWAYS, MotionSource.GYROSCOPE, axes = listOf(
        GyroAxisSettings(positive = listOf(keyboard, xbox), negative = listOf(xbox)),
        GyroAxisSettings(positive = listOf(mouse), negative = listOf(mouse.copy(sign = -1))),
        GyroAxisSettings(positive = listOf(GyroRoute(Binding(BindingType.GAMEPAD_AXIS, "RIGHT_TRIGGER")))),
    ))

    @Test fun schemaSixRoundTripsControlsAndBundlesAlongsideLegacyMotion() {
        val codec = ProfileCodec(setOf("W", "A", "D", "S", "ESCAPE", "SPACE"))
        val control = newControl(ControlType.GYROSCOPE).copy(gyroscope = settings.copy(
            neutral = MotionQuaternion.IDENTITY, bias = MotionVector(.01, -.02, 0.0), showIndicator = false,
        ))
        val profile = DEFAULT_PROFILE.duplicate("Universal").copy(controls = listOf(control),
            motion = MotionSettings(source = MotionSource.ORIENTATION, mapping = MotionMapping.STEERING))
        val encoded = codec.encode(profile)
        assertEquals(6, encoded.getInt("schemaVersion"))
        assertEquals(profile, codec.decode(encoded))
        assertEquals(3, codec.encode(DEFAULT_PROFILE).getInt("schemaVersion"))
        assertEquals(DEFAULT_PROFILE, codec.decode(codec.encode(DEFAULT_PROFILE)))
        assertEquals(setOf(OutputMode.KEYBOARD, OutputMode.GAMEPAD), profile.gyroscopeOutputModes())
        val descriptor = profile.hybridDescriptor(OutputMode.HYBRID)
        assertEquals(0, descriptor.getJSONArray("controls").length())
        assertEquals(control.id, descriptor.getJSONArray("gyroscopes").getJSONObject(0).getString("id"))
        val bundle = ProfileBundle.export(profile, listOf(profile))
        assertEquals(bundle, ProfileBundle.decode(bundle.encode(codec), codec))
        val duplicated = bundle.remap(listOf(profile)).members.single()
        assertEquals(profile.controls, duplicated.controls)
        assertFalse(profile.id == duplicated.id)
    }

    @Test fun rejectsMalformedGyroscopeSettingsAndOutOfRangeRoutes() {
        val codec = ProfileCodec(setOf("W", "CTRL"))
        val control = newControl(ControlType.GYROSCOPE).copy(gyroscope = settings)
        val profile = DEFAULT_PROFILE.duplicate("Validation").copy(controls = listOf(control))
        fun gyro(data: JSONObject) = data.getJSONArray("controls").getJSONObject(0).getJSONObject("gyroscope")
        assertThrows(IllegalArgumentException::class.java) { codec.decode(codec.encode(profile).put("schemaVersion", 3)) }
        assertThrows(IllegalArgumentException::class.java) {
            val data = codec.encode(profile)
            gyro(data).getJSONArray("axes").getJSONObject(0).put("range", "45")
            codec.decode(data)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val data = codec.encode(profile)
            gyro(data).getJSONArray("axes").getJSONObject(0).put("release", .9)
            codec.decode(data)
        }
        assertThrows(IllegalArgumentException::class.java) {
            val data = codec.encode(profile)
            gyro(data).getJSONArray("axes").getJSONObject(2).getJSONArray("positive").getJSONObject(0).put("sign", -1)
            codec.decode(data)
        }
    }

    @Test fun editorHistoryRestoresGyroscopeGeometryDuplicationAndConfiguration() {
        val initial = DEFAULT_PROFILE.duplicate("Editor").copy(controls = emptyList())
        val history = EditorHistory(initial)
        val gyro = newControl(ControlType.GYROSCOPE)
        history.commit(initial.copy(controls = listOf(gyro)))
        assertTrue(gyro.bindings.isEmpty())
        val viewport = ControllerViewport(400, 800, 48.0)
        val moved = viewport.clamp(gyro.copy(geometry = ControlGeometry(.35, .72, .23, .18, 28.0)))
        history.commit(history.current.copy(controls = listOf(moved)))
        val changed = moved.copy(gyroscope = settings.copy(showIndicator = false))
        val duplicate = changed.copy(id = "duplicate")
        history.commit(history.current.copy(controls = listOf(changed)))
        history.commit(history.current.copy(controls = listOf(changed, duplicate)))
        history.commit(history.current.withoutControl(changed.id))
        assertEquals(listOf(duplicate), history.current.controls)
        history.undo()
        history.undo()
        assertEquals(listOf(changed), history.current.controls)
        history.undo()
        assertEquals(listOf(moved), history.current.controls)
        history.undo()
        assertEquals(listOf(gyro), history.current.controls)
        history.redo()
        history.redo()
        assertFalse(history.current.controls.single().visibleInPlay)
        assertEquals(changed, history.current.layoutFor(ProfileOrientation.PORTRAIT).controls.single())
    }

    @Test fun independentAxesApplyInversionRangeDeadZoneCurvesAndSmoothing() {
        val tuned = settings.copy(axes = listOf(
            GyroAxisSettings(inverted = true, sensitivity = 2.0, deadZone = .25, rate = 100.0,
                maximum = .6, curve = GyroCurve.QUADRATIC),
            GyroAxisSettings(rate = 100.0, smoothingMs = 100.0),
            GyroAxisSettings(enabled = false),
        ))
        val processor = GyroscopeProcessor("test", tuned)
        processor.rate(MotionVector(0.0, 0.0, 0.0), start, 0)
        processor.rate(rate(50.0, -100.0, 360.0), start + 100_000_000L, 0)
        assertEquals(-2.0 / 9, processor.levels[0], 1e-8)
        assertEquals(-.63212056, processor.levels[1], 1e-8)
        assertEquals(0.0, processor.levels[2], 0.0)
        processor.rate(rate(-100.0, 0.0, 0.0), start + 150_000_000L, 0)
        assertEquals(.6, processor.levels[0], 0.0)
        processor.rate(rate(1.0, 0.0, 0.0), start + 170_000_000L, 0)
        assertEquals(0.0, processor.levels[0], 0.0)
        processor.rate(rate(0.0, 50.0, 0.0), start + 190_000_000L, 1)
        assertEquals(2.0 / 9, processor.levels[0], 1e-8)
        assertEquals(0.0, processor.levels[1], 0.0)
    }

    @Test fun equalAngularTravelIntegratesAtDifferentSpeedsAndSampleRates() {
        fun run(rate: Double, interval: Long, count: Int): Double {
            val reports = mutableListOf<ControllerInput.Gyroscope>()
            val gyro = GyroscopeProcessor("aim", settings, reports::add)
            for (i in 0..count) {
                val time = start + interval * i
                gyro.rate(rate(0.0, rate, 0.0), time, 0)
                gyro.tick(time)
            }
            gyro.tick(start + interval * count + 30_000_000L)
            return reports.sumOf { it.travel[if (rate > 0) 2 else 3] }
        }
        assertEquals(.25, run(90.0, 10_000_000, 100), 1e-8)
        assertEquals(.25, run(180.0, 5_000_000, 100), 1e-8)
        assertEquals(.25, run(-90.0, 20_000_000, 50), 1e-8)
    }

    @Test fun recenterUsesQuaternionContinuityAndInvalidatesAChangedRelativeSensorReference() {
        val savedNeutral = quaternion(42.0)
        val gyro = GyroscopeProcessor("tilt", settings.copy(source = MotionSource.ORIENTATION, neutral = savedNeutral))
        val pose = quaternion(170.0)
        gyro.orientation(pose, start, 0, 1)
        assertEquals(GyroscopeStatus.NEEDS_CENTER, gyro.status(start))
        var calibrated: GyroscopeSettings? = null
        gyro.calibrate(start) { calibrated = it }
        gyro.orientation(pose, start + 10_000_000, 0, 1)
        assertEquals(savedNeutral, calibrated?.neutral)
        gyro.orientation(quaternion(-170.0), start + 30_000_000, 0, 1)
        assertEquals(20.0, gyro.raw[0], 1e-8)
        gyro.orientation(quaternion(-170.0), start + 60_000_000, 1, 1)
        assertEquals(20.0, gyro.raw[1], 1e-8)
        gyro.orientation(pose, start + 80_000_000, 1, 2)
        assertEquals(GyroscopeStatus.NEEDS_CENTER, gyro.status(start + 80_000_000))
        gyro.tick(start + 400_000_000)
        assertEquals(GyroscopeStatus.UNAVAILABLE, gyro.status(start + 400_000_000))
        assertNull(gyro.neutralPose)
    }

    @Test fun biasCalibrationSuppressesReportsAndRejectsMovementDuringCountdownAndMeasurement() {
        val reports = mutableListOf<ControllerInput.Gyroscope>()
        val savedNeutral = quaternion(42.0)
        val processor = GyroscopeProcessor("calibrate", settings.copy(neutral = savedNeutral), reports::add)
        var result: GyroscopeSettings? = null
        processor.rate(MotionVector(.02, .01, -.02), start, 0)
        processor.tick(start)
        processor.calibrate(start, countdown = true) { result = it }
        assertEquals(0L, reports.last().timestampNs)
        processor.rate(MotionVector(.02, .01, -.02), start + 1_000_000_000L, 0)
        assertNull(result)
        processor.rate(MotionVector(.4, .01, -.02), start + 3_000_000_000L, 0)
        assertTrue(processor.feedback.contains("Movement"))
        repeat(25) {
            val time = start + 3_040_000_000L + it * 40_000_000L
            processor.rate(MotionVector(.02, .01, -.02), time, 0)
            processor.tick(time, send = false)
        }
        assertEquals(MotionVector(.02, .01, -.02), result?.bias)
        assertEquals(savedNeutral, result?.neutral)
        assertTrue(processor.levels.all { it == 0.0 })
        assertEquals(2, reports.size)
    }

    @Test fun standalonePressAndTouchStayIndependentAndStaleGyrosReleaseOnlyThemselves() {
        val reports = mutableListOf<ControllerInput.Gyroscope>()
        val control = newControl(ControlType.GYROSCOPE)
        val button = newControl(ControlType.BUTTON)
        val hold = GyroscopeProcessor(control.id, settings.copy(activation = GyroEnable.HOLD), reports::add)
        val toggle = GyroscopeProcessor("toggle", settings.copy(activation = GyroEnable.TOGGLE), reports::add)
        val touchEvents = mutableListOf<ControllerInput>()
        val touch = ControllerTouchEngine(1.0, { event ->
            if (event is ControllerInput.Digital && event.control == control.id) hold.press(event.down)
            else touchEvents.add(event)
        })
        val gyroCenter = LayoutPoint(80.0, 80.0)
        val buttonCenter = LayoutPoint(200.0, 80.0)
        touch.controls = listOf(
            PhysicalControl(control, ControlBox(gyroCenter, 80.0, 80.0, 0.0)),
            PhysicalControl(button, ControlBox(buttonCenter, 80.0, 80.0, 0.0)),
        )
        hold.rate(rate(45.0, 0.0, 0.0), start, 0)
        assertEquals(GyroscopeStatus.INACTIVE, hold.status(start))
        touch.down(1, buttonCenter, 0L)
        touch.down(2, gyroCenter, 0L)
        toggle.press(true)
        toggle.press(false)
        hold.rate(rate(45.0, 0.0, 0.0), start + 30_000_000L, 0)
        toggle.rate(rate(45.0, 0.0, 0.0), start + 30_000_000L, 0)
        hold.tick(start + 30_000_000L)
        toggle.tick(start + 30_000_000L)
        touch.up(2, gyroCenter, 50L, false)
        assertEquals(ControllerInput.Gyroscope(control.id), reports.last())
        assertTrue(touch.active(button.id, Slot.PRESS))
        assertEquals(GyroscopeStatus.ACTIVE, toggle.status(start + 50_000_000L))
        toggle.tick(start + 300_000_000L)
        assertEquals(ControllerInput.Gyroscope("toggle"), reports.last())
        assertEquals(GyroscopeStatus.UNAVAILABLE, toggle.status(start + 300_000_000L))
        assertEquals(listOf(ControllerInput.Digital(button.id, Slot.PRESS, true)), touchEvents)
    }

    @Test fun transportAccumulatesDirectionalTravelAndDropsItOnGyroRelease() {
        val queue = ContinuousInput()
        val report = ControllerInput.Gyroscope("gyro", listOf(0.0, .2, 0.0), listOf(0.0, 0.0, .01, 0.0, 0.0, 0.0), start)
        queue.offer(report)
        queue.offer(report.copy(timestampNs = start + 30_000_000))
        assertEquals(.02, (queue.drain().single() as ControllerInput.Gyroscope).travel[2], 1e-8)
        queue.offer(report)
        queue.discardGyroscope("gyro")
        assertTrue(queue.drain().isEmpty())
        val protocol = ControllerProtocol("a".repeat(64), OutputMode.HYBRID)
        val frame = JSONObject(protocol.input(report, 3L))
        assertEquals("controller.motion", frame.getString("type"))
        assertEquals(3L, frame.getLong("revision"))
        assertEquals(6, frame.getJSONArray("travel").length())
        assertFalse(JSONObject(protocol.input(ControllerInput.Gyroscope("gyro"), 3L)).getBoolean("active"))
    }

    @Test fun aConstantAnalogCommandSendsOnlyStateAndLeaseRenewals() {
        val reports = mutableListOf<ControllerInput.Gyroscope>()
        val processor = GyroscopeProcessor("stable", settings, reports::add)
        for (i in 0..200) {
            val time = start + i * 10_000_000L
            processor.rate(rate(90.0, 0.0, 0.0), time, 0)
            processor.tick(time)
        }
        assertEquals(9, reports.size)
        assertTrue(reports.all { it.levels == listOf(.25, 0.0, 0.0) })
        processor.stop()
        assertEquals(ControllerInput.Gyroscope("stable"), reports.last())
    }

    private fun rate(x: Double, y: Double, z: Double) = MotionVector(Math.toRadians(x), Math.toRadians(y), Math.toRadians(z))
    private fun quaternion(degrees: Double): MotionQuaternion {
        val half = Math.toRadians(degrees) / 2
        return MotionQuaternion(sin(half), 0.0, 0.0, cos(half))
    }
}
