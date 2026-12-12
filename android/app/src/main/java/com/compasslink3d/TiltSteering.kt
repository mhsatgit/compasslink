package com.compasslink3d

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.roundToInt

internal val TILT_KEY_BINDINGS = mapOf(
    Slot.LEFT to Binding(BindingType.KEYBOARD, "A"),
    Slot.RIGHT to Binding(BindingType.KEYBOARD, "D"),
)

internal val TILT_RACING_PROFILE = ControllerProfile("builtin-tilt-racing", "Tilt Racing", 0, 0, controls = listOf(
    LayoutControl("TILT", ControlType.TILT, "Tilt", ControlGeometry(.15, .79, .21, .25), ControlStyle(),
        TILT_KEY_BINDINGS),
    racingPedal("W", "W · Accelerate", .86, .48),
    racingPedal("S", "S · Reverse", .86, .79),
))

private fun racingPedal(key: String, label: String, x: Double, y: Double) =
    LayoutControl(key, ControlType.BUTTON, label, ControlGeometry(x, y, .22, .24), ControlStyle(),
        mapOf(Slot.PRESS to Binding(BindingType.KEYBOARD, key)))

// Project world up onto the display's right axis. Positive means the right edge is lower.
internal fun rightTiltDegrees(w: Float, x: Float, y: Float, z: Float, rotation: Int): Double {
    val upX = 2.0 * (x.toDouble() * z - w.toDouble() * y)
    val upY = 2.0 * (y.toDouble() * z + w.toDouble() * x)
    val rightDown = when (rotation) {
        1 -> upY   // Surface.ROTATION_90
        2 -> upX   // Surface.ROTATION_180
        3 -> -upY  // Surface.ROTATION_270
        else -> -upX
    }
    return Math.toDegrees(asin(rightDown.coerceIn(-1.0, 1.0)))
}

/** Reuse the saved per-control gain so older profiles (1.0) open at the midpoint. */
internal class TiltSensitivity(val percent: Int) {
    init { require(percent in 0..100) }

    val gain = .5 + percent / 100.0
    private val s = percent / 100.0
    // Reserve the bottom of the slider for games that need unusually deliberate turns.
    val start = (12 + 58 * (1 - s).pow(5)).roundToInt()
    val hold = (85 - 25 * s - 30 * s * s).roundToInt()

    fun travel(degrees: Double) = ((degrees - start) / (hold - start)).coerceIn(0.0, 1.0)
    fun pressMs(travel: Double) = (40 + 110 * travel).roundToInt()
    fun gapMs(travel: Double) = (36 + (204 - 80 * s) * (1 - travel)).roundToInt()

    companion object {
        fun fromGain(gain: Double) = TiltSensitivity(((gain - .5) * 100).roundToInt().coerceIn(0, 100))
    }
}

/** One clock for both sensor updates and timed edges. A late callback never replays missed taps. */
internal class TiltSteering(val control: LayoutControl) {
    var sensitivity = TiltSensitivity.fromGain(control.settings.sensitivity)
    private var neutral: MotionQuaternion? = null
    private var neutralEdge = 0.0
    private var display = -1
    private var phaseAt = 0L
    private var staleAt = Long.MAX_VALUE
    private var edgeAt = Long.MAX_VALUE
    val nextEvent get() = minOf(staleAt, edgeAt).takeUnless { it == Long.MAX_VALUE }
    var angle = 0.0
        private set
    var direction: Slot? = null
        private set
    var pressed: Slot? = null
        private set
    var holding = false
        private set
    var pressMs = 0
        private set
    var gapMs = 0
        private set
    // Quantize below sensor precision so 14° does not become 13.999999° at the boundary.
    private val magnitude get() = (abs(angle) * 100).roundToInt() / 100.0
    val inReleaseBand get() = pressed == null && magnitude < sensitivity.start

    fun stale(now: Long) = now >= staleAt

    fun update(pose: MotionQuaternion, rotation: Int, now: Long) {
        val edge = rightTiltDegrees(pose.w.toFloat(), pose.x.toFloat(), pose.y.toFloat(), pose.z.toFloat(), rotation)
        if (!edge.isFinite()) return
        val center = neutral
        if (center == null || rotation != display) {
            neutral = pose
            neutralEdge = edge
            display = rotation
            angle = 0.0
        } else {
            // Gravity detects a lowered edge. A wheel turn with the screen facing up can
            // leave both edges level, so also measure clockwise twist from the armed pose.
            val relative = center.inverse() * pose
            val twist = Math.toDegrees(wrappedAngle(-2 * atan2(relative.z, relative.w)))
            val drop = edge - neutralEdge
            angle = if (abs(twist) > abs(drop)) twist else drop
        }
        staleAt = now + MOTION_STALE_NS / 1_000_000L
        val side = if (angle > 0) Slot.RIGHT else Slot.LEFT
        // Two degrees of hysteresis at both boundaries. Even at maximum sensitivity
        // steering has released by 10 degrees, with no delayed tap on the way back.
        val same = direction == side
        val next = when {
            magnitude >= sensitivity.start -> side
            same && magnitude > sensitivity.start - 2 -> side
            else -> null
        }
        holding = next != null && (magnitude >= sensitivity.hold ||
            same && holding && magnitude > sensitivity.hold - 2)
        if (next != direction || holding && pressed == null) {
            direction = next
            pressed = next
            phaseAt = now
        }
        if (next == null || holding) {
            edgeAt = Long.MAX_VALUE
            return
        }
        val travel = sensitivity.travel(magnitude)
        pressMs = sensitivity.pressMs(travel)
        gapMs = sensitivity.gapMs(travel)
        // Keep elapsed time in the current phase as the driver changes angle.
        edgeAt = phaseAt + if (pressed != null) pressMs else gapMs
        tick(now)
    }

    fun tick(now: Long) {
        if (now < edgeAt || stale(now)) return
        // Preserve the gap across small wobbles, but don't begin another press in the release band.
        if (inReleaseBand) {
            edgeAt = Long.MAX_VALUE
            return
        }
        pressed = if (pressed == null) direction else null
        phaseAt = now
        edgeAt = now + if (pressed != null) pressMs else gapMs
    }
}
