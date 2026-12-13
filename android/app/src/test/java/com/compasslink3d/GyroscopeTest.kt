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
        val control = newControl(ControlType.GYROSCOPE).copy(gyroscope = settings.copy(activation = GyroEnable.HOLD))
        val button = newControl(ControlType.BUTTON)
        val hold = GyroscopeProcessor(control.id, requireNotNull(control.gyroscope), reports::add)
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

    @Test fun mouseLookDefaultsAndThresholdRoundTripWithExistingLayouts() {
        val control = newControl(ControlType.GYROSCOPE)
        val look = requireNotNull(control.gyroscope)
        assertEquals(MotionSource.GYROSCOPE, look.source)
        assertEquals(GyroEnable.TOGGLE, look.activation)
        assertEquals(listOf("Mouse up", "Mouse down", "Mouse left", "Mouse right"), look.routes.map { it.description })
        assertFalse(look.axes.last().enabled)
        assertEquals(1.5, look.minimumDegrees, 0.0)
        val saved = look.copy(minimumDegrees = 3.25).encode()
        assertEquals(3.25, GyroscopeSettings.decode(saved, emptySet()).minimumDegrees, 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            GyroscopeSettings.decode(saved.put("minimumDegrees", -1), emptySet())
        }
        saved.remove("minimumDegrees")
        assertEquals(look, GyroscopeSettings.decode(saved, emptySet()))
    }

    @Test fun signedRotationRejectsShakesAndRearmsAfterRest() {
        val gate = GyroTravelGate()
        fun sample(speed: Double) = gate.fraction(speed, .01, 1.5, 1.35)
        repeat(100) { assertEquals(0.0, sample(if (it % 2 == 0) 110.0 else -110.0), 0.0) }
        repeat(300) { assertEquals(0.0, sample(.7), 0.0) }
        assertEquals(0.0, sample(100.0), 0.0)
        assertEquals(.5, sample(100.0), 1e-8)
        assertEquals(1.0, sample(-20.0), 0.0)
        repeat(14) { sample(0.0) }
        assertEquals(0.0, sample(-90.0), 0.0)
        assertEquals(0.0, gate.fraction(180.0, .15, 1.5, 1.35), 0.0)
        assertEquals(0.0, sample(70.0), 0.0)
    }

    @Test fun twoAxisTrackingIsDisplayRelativeAndIndependentOfRollAndSampleRate() {
        fun measure(rotation: Int, interval: Int): Double {
            val output = mutableListOf<ControllerInput.Gyroscope>()
            val processor = GyroscopeProcessor("aim", GyroscopeSettings.mouseLook(), output::add)
            processor.press(true)
            processor.press(false)
            for (ms in 0..700 step interval) {
                val time = start + ms * 1_000_000L
                val v = if (ms <= 500) rate(60.0, -30.0, 200.0) else rate(0.0, 0.0, 40.0)
                processor.rate(v.display((4 - rotation) % 4), time, rotation)
                processor.tick(time)
            }
            val sums = List(6) { d -> output.sumOf { it.travel[d] } }
            assertTrue(sums[0] > .14 && sums[3] > .065)
            for (i in listOf(1, 2, 4, 5)) assertEquals(0.0, sums[i], 0.0)
            assertTrue(processor.levels.all { it == 0.0 })
            return sums[0]
        }
        val reference = measure(0, 10)
        for (display in 0..3) for (interval in listOf(5, 10, 20))
            assertEquals(reference, measure(display, interval), .0002)
    }

    @Test fun orientationThresholdUsesTheRecenteredPose() {
        val look = GyroscopeSettings.mouseLook().copy(source = MotionSource.ORIENTATION, minimumDegrees = 4.0)
        val processor = GyroscopeProcessor("angle", look)
        processor.press(true)
        processor.orientation(quaternion(40.0), start, 0, 0)
        processor.recenter(start)
        processor.orientation(quaternion(43.9), start + 20_000_000, 0, 0)
        assertEquals(0.0, processor.levels[0], 0.0)
        processor.orientation(quaternion(49.0), start + 40_000_000, 0, 0)
        assertTrue(processor.levels[0] > 0.0)
        processor.recenter(start + 40_000_000)
        assertTrue(processor.levels.all { it == 0.0 })
    }

    @Test fun gyroModeBadgeCancelsOutputAndSwitchesBetweenTapAndHold() {
        val control = newControl(ControlType.GYROSCOPE)
        val reports = mutableListOf<ControllerInput.Gyroscope>()
        val processor = GyroscopeProcessor(control.id, requireNotNull(control.gyroscope), reports::add)
        val touch = ControllerTouchEngine(1.0, { if (it is ControllerInput.Digital) processor.press(it.down) },
            onGyroMode = { _, mode -> processor.changeMode(mode) })
        val pt = LayoutPoint(80.0, 80.0)
        val badge = LayoutPoint(138.0, 26.0)
        val button = PhysicalControl(control, ControlBox(pt, 90.0, 76.0, 0.0))
        touch.controls = listOf(button)
        touch.modeSwitches = listOf(button to ControlBox(badge, 56.0, 36.0, 0.0))
        fun tap(position: LayoutPoint, canceled: Boolean = false) {
            touch.down(1, position, 0)
            touch.up(1, position, 50, canceled)
        }
        processor.rate(rate(0.0, 0.0, 120.0), start, 0)
        tap(pt, canceled = true)
        assertEquals(GyroscopeStatus.INACTIVE, processor.status(start))
        tap(pt)
        assertEquals(GyroscopeStatus.ACTIVE, processor.status(start))
        val now = start + 30_000_000
        processor.rate(rate(100.0, 0.0, 100.0), now, 0)
        processor.tick(now)
        assertTrue(reports.last().travel[0] > 0.0)
        processor.recenter(now)
        assertEquals(ControllerInput.Gyroscope(control.id), reports.last())
        processor.rate(rate(30.0, 10.0, 100.0), now + 10_000_000L, 0)
        assertTrue(processor.levels.all { it == 0.0 })
        tap(badge)
        assertEquals(ButtonActivation.HOLD, touch.activation(control))
        assertEquals(GyroscopeStatus.INACTIVE, processor.status(now + 10_000_000L))
        touch.down(2, pt, 150)
        assertEquals(GyroscopeStatus.ACTIVE, processor.status(now + 10_000_000L))
        touch.up(2, pt, 175, false)
        assertEquals(GyroscopeStatus.INACTIVE, processor.status(now + 10_000_000L))
        tap(badge)
        tap(pt)
        tap(pt)
        assertEquals(GyroscopeStatus.INACTIVE, processor.status(now + 10_000_000L))
    }

    @Test fun gyroTravelDrainsAtDisplayCadenceSeparatelyFromOtherContinuousInputs() {
        val queue = ContinuousInput()
        val output = mutableListOf<ControllerInput.Gyroscope>()
        val gyro = GyroscopeProcessor("aim", GyroscopeSettings.mouseLook(), output::add)
        gyro.press(true)
        for (i in 0..60) {
            val time = start + i * 16_666_667L
            gyro.rate(rate(40.0, 0.0, 0.0), time, 0)
            gyro.tick(time)
        }
        assertTrue(output.size in 57..62)
        val axis = ControllerInput.Axis("stick", LayoutPoint(.5, .2))
        queue.offer(axis)
        queue.offer(output.last())
        assertEquals(listOf(output.last()), queue.drainGyroscopes())
        assertTrue(queue.drainGyroscopes().isEmpty())
        assertEquals(listOf(axis), queue.drain())
    }

    @Test fun editHistoryPreservesMouseLookTuningAndTouchLayerThroughSaveAndReload() {
        val codec = ProfileCodec(emptySet())
        val aim = newControl(ControlType.GYROSCOPE)
        val look = newControl(ControlType.TOUCH_LOOK)
        val layout = DEFAULT_PROFILE.duplicate("Mouse look").copy(
            controls = listOf(look, aim), hybrid = HybridSettings(hybrid = false),
        )
        val history = EditorHistory(layout)
        val initial = requireNotNull(aim.gyroscope)
        val changed = initial.copy(activation = GyroEnable.HOLD, minimumDegrees = 2.75,
            axes = initial.axes.map { if (it.enabled) it.copy(sensitivity = 1.35, smoothingMs = 18.0) else it })
        history.commit(layout.copy(controls = listOf(look, aim.copy(gyroscope = changed))))
        history.undo()
        assertEquals(layout, history.current)
        history.redo()
        val saved = codec.decode(codec.encode(history.current).toString().toByteArray())
        assertEquals(look, saved.controls.first())
        assertEquals(changed, saved.controls.last().gyroscope)
        assertEquals(setOf(OutputMode.KEYBOARD), saved.gyroscopeOutputModes())
        assertEquals(initial, newControl(ControlType.GYROSCOPE).gyroscope)
    }

    @Test fun heldGyroReleasesOnModeChangeAndNeverRestartsFromTheOldFinger() {
        val settings = GyroscopeSettings.mouseLook().copy(activation = GyroEnable.HOLD)
        val aim = newControl(ControlType.GYROSCOPE).copy(gyroscope = settings)
        val output = mutableListOf<ControllerInput.Gyroscope>()
        val processor = GyroscopeProcessor(aim.id, settings, output::add)
        val engine = ControllerTouchEngine(1.0, { if (it is ControllerInput.Digital) processor.press(it.down) },
            onGyroMode = { _, mode -> processor.changeMode(mode) })
        val center = LayoutPoint(90.0, 100.0)
        val badge = LayoutPoint(140.0, 33.0)
        val button = PhysicalControl(aim, ControlBox(center, 110.0, 80.0, 0.0))
        engine.controls = listOf(button)
        engine.modeSwitches = listOf(button to ControlBox(badge, 56.0, 36.0, 0.0))
        processor.rate(rate(0.0, 0.0, 0.0), start, 0)
        engine.down(1, center, 0)
        val now = start + 25_000_000L
        processor.rate(rate(120.0, 0.0, 0.0), now, 0)
        processor.tick(now)
        assertTrue(output.last().travel[0] > 0.0)
        engine.down(2, badge, 26)
        engine.up(2, badge, 40, false)
        assertEquals(ControllerInput.Gyroscope(aim.id), output.last())
        engine.up(1, center, 60, false)
        assertEquals(GyroscopeStatus.INACTIVE, processor.status(now))
        assertEquals(ButtonActivation.TOGGLE, engine.activation(aim))
        assertFalse(engine.active(aim.id))
    }
}
