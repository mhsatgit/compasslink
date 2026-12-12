package com.compasslink3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class TiltSteeringTest {
    private val control = TILT_RACING_PROFILE.controls.first()
    private val events = mutableListOf<ControllerInput>()
    private val engine = ControllerTouchEngine(1.0, events::add)
    private fun wheel(degrees: Double): MotionQuaternion {
        val half = Math.toRadians(-degrees) / 2
        return MotionQuaternion(0.0, 0.0, sin(half), cos(half))
    }
    private fun arm(percent: Int = 50) {
        engine.click(control.copy(settings = ControlSettings(sensitivity = TiltSensitivity(percent).gain)))
        sample(0.0, 0)
    }
    private fun sample(degrees: Double, now: Long) = engine.updateTilt(wheel(degrees), 1, now)
    private fun right(down: Boolean) = ControllerInput.Digital(control.id, Slot.RIGHT, down)
    private fun left(down: Boolean) = ControllerInput.Digital(control.id, Slot.LEFT, down)

    @Test fun thresholdsAndDutyAreMonotonicAcrossTheWholeSlider() {
        assertEquals(50, TiltSensitivity.fromGain(1.0).percent)
        assertEquals(listOf(70, 14, 12), listOf(0, 50, 100).map { TiltSensitivity(it).start })
        assertEquals(listOf(85, 65, 30), listOf(0, 50, 100).map { TiltSensitivity(it).hold })
        val previous = DoubleArray(91)
        for (percent in 0..100) {
            val tuning = TiltSensitivity(percent)
            assertEquals(percent, TiltSensitivity.fromGain(tuning.gain).percent)
            assertTrue(tuning.start >= 12 && tuning.start < tuning.hold && tuning.hold <= 85)
            var last = 0.0
            for (angle in 0..90) {
                val travel = tuning.travel(angle.toDouble())
                val down = tuning.pressMs(travel)
                val up = tuning.gapMs(travel)
                assertTrue(down >= 40 && up >= 36)
                val duty = when {
                    angle < tuning.start -> 0.0
                    angle >= tuning.hold -> 1.0
                    else -> down.toDouble() / (down + up)
                }
                assertTrue("Angle $angle at $percent%", duty >= last && duty >= previous[angle])
                last = duty
                previous[angle] = duty
            }
        }
    }

    @Test fun smallTurnPulsesAtTheActualDeadlinesEvenBetweenSamples() {
        arm()
        sample(25.0, 20)
        assertEquals(84L, engine.motionExpiry)
        sample(25.0, 55)
        engine.expireMotion(83)
        assertEquals(listOf(right(true)), events)
        engine.expireMotion(84)
        assertEquals(listOf(right(true), right(false)), events)
        sample(25.0, 167)
        assertEquals(249L, engine.motionExpiry)
        engine.expireMotion(249)
        engine.expireMotion(313)
        sample(0.0, 330)
        engine.expireMotion(478)
        assertEquals(listOf(right(true), right(false), right(true), right(false)), events)
        assertFalse(engine.active(control.id))
    }

    @Test fun changingTiltRecomputesTheCurrentGapAndFullLockDoesNotRetrigger() {
        arm()
        sample(25.0, 10)
        engine.expireMotion(74)
        sample(55.0, 130)
        assertEquals(142L, engine.motionExpiry)
        sample(66.0, 131)
        for (t in 150L..1050L step 50L) sample(64.0, t)
        assertEquals(listOf(right(true), right(false), right(true)), events)
        sample(30.0, 1060)
        assertEquals(right(false), events.last())
        sample(-68.0, 1080)
        sample(72.0, 1100)
        sample(0.0, 1120)
        assertEquals(listOf(left(true), left(false), right(true), right(false)), events.takeLast(4))
        assertFalse(engine.active(control.id))
    }

    @Test fun tinyWobblesNeverStartOrSustainSteeringAtMaximumSensitivity() {
        arm(100)
        listOf(9.9, -9.9, 0.0, 11.9).forEachIndexed { index, angle -> sample(angle, index * 10L) }
        assertTrue(events.isEmpty())
        sample(-12.1, 50)
        sample(-11.5, 55)
        assertTrue(engine.active(control.id, Slot.LEFT))
        sample(-9.99, 60)
        sample(-11.9, 70)
        assertEquals(listOf(left(true), left(false)), events)
        sample(30.1, 80)
        assertTrue(engine.steering!!.holding)
    }

    @Test fun minimumSensitivityRequiresALargeTurnBeforeAnyInput() {
        arm(0)
        sample(-69.9, 20)
        assertTrue(events.isEmpty())
        sample(-70.1, 40)
        engine.expireMotion(81)
        sample(-85.1, 90)
        assertTrue(engine.steering!!.holding)
        engine.expireMotion(290)
        assertEquals(listOf(left(true), left(false), left(true), left(false)), events)
        assertNull(engine.motionExpiry)
        assertFalse(engine.tiltEnabled(control.id))
    }

    @Test fun lateTimersStaleSensorsAndPauseNeverReplayKeys() {
        arm()
        sample(25.0, 10)
        engine.expireMotion(150)
        assertEquals(listOf(right(true), right(false)), events)
        engine.expireMotion(500)
        assertNull(engine.motionExpiry)
        assertEquals(2, events.size)
        arm()
        sample(-80.0, 10)
        sample(80.0, 220)
        assertEquals(listOf(left(true), left(false)), events.takeLast(2))
        assertNull(engine.steering)
        arm()
        sample(25.0, 10)
        engine.clear(true)
        engine.expireMotion(400)
        assertEquals(ControllerInput.Neutral, events.last())
        assertNull(engine.motionExpiry)
    }

    @Test fun switchingOffDuringAGapCancelsThePendingPress() {
        arm()
        sample(-32.0, 20)
        engine.expireMotion(100)
        engine.click(control)
        engine.expireMotion(280)
        assertEquals(listOf(left(true), left(false)), events)
        assertNull(engine.motionExpiry)
    }

    @Test fun returningThroughTheReleaseBandDoesNotStartAnotherTap() {
        arm()
        sample(-25.0, 10)
        engine.expireMotion(74)
        sample(-16.0, 168)
        sample(-12.73, 270)
        engine.expireMotion(274)
        sample(-11.97, 275)
        assertEquals(listOf(left(true), left(false)), events)
        assertNull(engine.steering!!.direction)
    }

    @Test fun wobblingAcrossTheStartThresholdDoesNotSkipTheReleaseGap() {
        arm()
        sample(14.1, 10)
        engine.expireMotion(50)
        sample(13.9, 60)
        sample(14.1, 70)
        sample(13.9, 200)
        engine.expireMotion(250)
        assertEquals(listOf(right(true), right(false)), events)
        sample(15.0, 260)
        assertEquals(right(true), events.last())
    }

    @Test fun wheelTurnsAreRelativeToTheArmedPoseAtAnyViewingAngle() {
        for (rotation in 0..3) {
            val tilt = TiltSteering(control)
            val half = Math.toRadians(25.0)
            val center = wheel(126.0) * MotionQuaternion(sin(half), 0.0, 0.0, cos(half))
            tilt.update(center, rotation, 10)
            assertNull(tilt.pressed)
            tilt.update(center * wheel(25.0), rotation, 30)
            assertEquals(25.0, tilt.angle, 1e-4)
            assertEquals(Slot.RIGHT, tilt.pressed)
            tilt.update(center * wheel(-30.0), rotation, 50)
            assertEquals(-30.0, tilt.angle, 1e-4)
            assertEquals(Slot.LEFT, tilt.pressed)
            tilt.update(center, rotation, 70)
            assertNull(tilt.pressed)
        }
    }
}
