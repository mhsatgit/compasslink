package com.compasslink3d

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.expm1
import kotlin.math.sqrt

// The receiver permits 65 reports/s per control. One report per 16 ms UI tick stays below it.
private const val GYRO_REPORT_NS = 16_000_000L
private const val GYRO_KEEPALIVE_NS = 250_000_000L
private const val BIAS_SAMPLE_NS = 800_000_000L

/** Gate each motion stroke by signed angular displacement, not a single spike in angular speed. */
internal class GyroTravelGate {
    private var degrees = 0.0
    private var quiet = 0.0
    private var moving = false

    fun reset() {
        degrees = 0.0
        quiet = 0.0
        moving = false
    }

    fun fraction(speed: Double, seconds: Double, minimum: Double, noise: Double): Double {
        if (minimum == 0.0) return 1.0
        if (seconds <= 0.0 || seconds > .06) {
            reset()
            return 0.0
        }
        if (abs(speed) <= maxOf(.8, noise)) {
            quiet += seconds
            if (quiet >= .12) reset()
            return 0.0
        }
        quiet = 0.0
        if (moving) return 1.0
        val step = speed * seconds
        degrees += step
        if (abs(degrees) < minimum) return 0.0
        moving = true
        // Discard travel inside the threshold. Never replay it as a jump when the gate opens.
        return ((abs(degrees) - minimum) / abs(step)).coerceIn(0.0, 1.0)
    }
}

internal enum class GyroscopeStatus(val title: String) {
    UNAVAILABLE("Unavailable"), NEEDS_CENTER("Set neutral"), CALIBRATING("Calibrating"), INACTIVE("Inactive"), ACTIVE("Active"),
}

internal class GyroscopeProcessor(
    val id: String,
    val settings: GyroscopeSettings,
    private val emit: (ControllerInput.Gyroscope) -> Unit = {},
) {
    private val filtered = DoubleArray(3)
    private val gates = Array(3) { GyroTravelGate() }
    val raw = DoubleArray(3)
    val levels = DoubleArray(3)
    private val travel = DoubleArray(6)
    private val relative = settings.axes.map { axis ->
        listOf(axis.positive, axis.negative).map { routes ->
            routes.any { it.output == GyroOutput.MOUSE || it.output == GyroOutput.WHEEL }
        }
    }
    private val reported = DoubleArray(3)
    private var timestamp = 0L
    private var reportedAt = 0L
    private var sentActive = false
    private var activation = settings.activation
    private var enabled = activation == GyroEnable.ALWAYS
    private var rotation = -1
    private var pose: MotionQuaternion? = null
    private var relativePose = MotionQuaternion.IDENTITY
    private var neutral = settings.neutral
    val neutralPose get() = neutral
    private var reference: Long? = null
    private var bias = settings.bias
    private var calibration: Calibration? = null
    var feedback = "Ready"
        private set

    private class Calibration(val begin: Long, val complete: (GyroscopeSettings) -> Unit) {
        var started = 0L
        var count = 0
        var mean = MotionVector(0.0, 0.0, 0.0)
    }

    fun status(now: Long) = when {
        calibration != null -> GyroscopeStatus.CALIBRATING
        !freshMotion(timestamp, now) -> GyroscopeStatus.UNAVAILABLE
        settings.source == MotionSource.ORIENTATION && neutral == null -> GyroscopeStatus.NEEDS_CENTER
        enabled -> GyroscopeStatus.ACTIVE
        else -> GyroscopeStatus.INACTIVE
    }

    fun changeMode(mode: ButtonActivation) {
        clearOutput()
        activation = if (mode == ButtonActivation.HOLD) GyroEnable.HOLD else GyroEnable.TOGGLE
        enabled = false
    }

    fun press(down: Boolean) {
        val next = when (activation) {
            GyroEnable.ALWAYS -> true
            GyroEnable.HOLD -> down
            GyroEnable.TOGGLE -> if (down) !enabled else enabled
        }
        if (next != enabled) clearOutput()
        enabled = next
    }

    fun recenter(now: Long) {
        clearOutput()
        calibration = null
        if (settings.source == MotionSource.ORIENTATION) {
            neutral = pose.takeIf { freshMotion(timestamp, now) }
            relativePose = MotionQuaternion.IDENTITY
            if (neutral == null) {
                feedback = "Waiting for orientation"
                calibrate(now, countdown = false)
                return
            }
        }
        feedback = "Recentered"
    }

    fun calibrate(now: Long, countdown: Boolean = settings.countdown, complete: (GyroscopeSettings) -> Unit = {}) {
        clearOutput()
        calibration = Calibration(now + if (countdown) 3_000_000_000L else 0L, complete)
        feedback = if (countdown) "Hold still · 3 s" else "Hold still"
    }

    fun orientation(value: MotionQuaternion, time: Long, display: Int, sensorReference: Long) {
        if (settings.source != MotionSource.ORIENTATION || time <= timestamp) return
        if (reference != sensorReference) {
            clearOutput()
            reference = sensorReference
            neutral = settings.neutral.takeIf { sensorReference == 0L }
        }
        pose = value.normalized() ?: return
        val current = requireNotNull(pose)
        val center = neutral
        val q = if (center == null) MotionQuaternion.IDENTITY
            else MotionQuaternion.relative(center, current, display).continuous(relativePose)
        relativePose = q
        val length = sqrt(q.x * q.x + q.y * q.y + q.z * q.z)
        val radians = if (length < 1e-9) 0.0 else 2 * atan2(length, q.w) / length
        sample(MotionVector(q.x * radians, q.y * radians, q.z * radians), time, display)
    }

    fun rate(value: MotionVector, time: Long, display: Int) {
        if (settings.source != MotionSource.GYROSCOPE || time <= timestamp ||
            !value.x.isFinite() || !value.y.isFinite() || !value.z.isFinite()) return
        val unbiassed = MotionVector(value.x - bias.x, value.y - bias.y, value.z - bias.z)
        sample(unbiassed.display(display), time, display, value)
    }

    private fun sample(value: MotionVector, time: Long, display: Int, rawRate: MotionVector? = null) {
        val elapsed = if (rotation == display && freshMotion(timestamp, time)) (time - timestamp) / 1e9 else 0.0
        if (elapsed == 0.0) {
            clearOutput()
            if (timestamp > 0) enabled = activation == GyroEnable.ALWAYS
            calibration?.resetMeasurement()
        }
        timestamp = time
        rotation = display
        calibration?.let {
            calibrateSample(it, time, rawRate)
            return
        }
        val ready = settings.source == MotionSource.GYROSCOPE || neutral != null
        for (index in GYRO_AXES.indices) {
            val axis = settings.axes[index]
            val axisValue = Math.toDegrees(value.axis(GYRO_AXES[index]))
            raw[index] = axisValue
            val orientation = settings.source == MotionSource.ORIENTATION
            val centered = if (orientation) axisValue - axis.offset else axisValue
            val fraction = centered / (if (orientation) axis.range else axis.rate) * (if (axis.inverted) -1 else 1)
            val dead = if (orientation) maxOf(axis.deadZone, (settings.minimumDegrees / axis.range).coerceAtMost(.95))
                else axis.deadZone
            val gate = if (orientation || !enabled || !axis.enabled) 1.0 else
                gates[index].fraction(centered, elapsed, settings.minimumDegrees, axis.rate * dead)
            val magnitude = ((abs(fraction) - dead) / (1 - dead)).coerceAtLeast(0.0)
            val shaped = when (axis.curve) {
                GyroCurve.LINEAR -> magnitude
                GyroCurve.QUADRATIC -> magnitude * magnitude
                GyroCurve.CUBIC -> magnitude * magnitude * magnitude
            }
            val target = if (enabled && axis.enabled && ready) gate * (shaped * axis.sensitivity).coerceAtMost(axis.maximum) *
                (if (fraction < 0) -1 else 1) else 0.0
            val alpha = if (elapsed == 0.0 || axis.smoothingMs == 0.0) 1.0
                else -expm1(-elapsed * 1000 / axis.smoothingMs)
            val previous = filtered[index]
            val next = previous + alpha * (target - previous)
            filtered[index] = if (target == 0.0 && abs(next) < .0001) 0.0 else next
            levels[index] = filtered[index]
            if (!enabled || !ready || elapsed == 0.0) continue
            integrate(index, previous, filtered[index], elapsed)
        }
    }

    private fun integrate(index: Int, from: Double, to: Double, elapsed: Double) {
        // Split a sign crossing so separate positive and negative bindings both receive their travel.
        if ((from < 0 && to > 0) || (from > 0 && to < 0)) {
            val first = elapsed * abs(from) / (abs(from) + abs(to))
            integrate(index, from, 0.0, first)
            integrate(index, 0.0, to, elapsed - first)
            return
        }
        val mean = (from + to) / 2
        val direction = if (mean < 0) 1 else 0
        if (relative[index][direction]) travel[index * 2 + direction] += abs(mean) * elapsed
    }

    private fun calibrateSample(request: Calibration, time: Long, rate: MotionVector?) {
        if (time < request.begin) {
            feedback = "Hold still · ${(request.begin - time + 999_999_999L) / 1_000_000_000L} s"
            return
        }
        if (rate != null) {
            val norm = sqrt(rate.x * rate.x + rate.y * rate.y + rate.z * rate.z)
            val mean = request.mean
            val movement = maxOf(abs(rate.x - mean.x), abs(rate.y - mean.y), abs(rate.z - mean.z))
            if (norm > .25 || request.count > 0 && movement > .035) {
                request.resetMeasurement()
                feedback = "Movement detected · hold still"
                return
            }
            if (request.count == 0) request.started = time
            val n = ++request.count
            request.mean = MotionVector(mean.x + (rate.x - mean.x) / n,
                mean.y + (rate.y - mean.y) / n, mean.z + (rate.z - mean.z) / n)
            feedback = "Measuring stationary bias"
            if (time - request.started < BIAS_SAMPLE_NS || n < 12) return
            bias = request.mean
        } else {
            neutral = pose
            relativePose = MotionQuaternion.IDENTITY
        }
        calibration = null
        feedback = if (rate != null) "Bias calibrated" else if (reference == 0L) "Neutral set" else "Neutral set for this sensor session"
        val savedNeutral = if (rate == null && reference == 0L) neutral else settings.neutral
        request.complete(settings.copy(neutral = savedNeutral, bias = bias))
    }

    fun tick(now: Long, send: Boolean = true) {
        val live = freshMotion(timestamp, now)
        if (!live && timestamp > 0) {
            clearOutput()
            raw.fill(0.0)
            enabled = activation == GyroEnable.ALWAYS
        }
        calibration?.let {
            if (now > it.begin + 10_000_000_000L) {
                calibration = null
                feedback = "Calibration timed out · check the sensor and try again"
            }
        }
        if (!send || status(now) != GyroscopeStatus.ACTIVE || now - reportedAt < GYRO_REPORT_NS) return
        if (sentActive && levels.contentEquals(reported) && travel.all { it == 0.0 } && now - reportedAt < GYRO_KEEPALIVE_NS) return
        emit(ControllerInput.Gyroscope(id, levels.toList(), travel.map { it.coerceAtMost(.2) }, timestamp))
        sentActive = true
        reportedAt = now
        levels.copyInto(reported)
        travel.fill(0.0)
    }

    fun stop() {
        clearOutput()
        timestamp = 0L
        raw.fill(0.0)
        relativePose = MotionQuaternion.IDENTITY
        enabled = activation == GyroEnable.ALWAYS
        if (calibration != null) feedback = "Calibration interrupted"
        calibration = null
    }

    private fun clearOutput() {
        if (sentActive) emit(ControllerInput.Gyroscope(id))
        sentActive = false
        reportedAt = 0
        filtered.fill(0.0)
        gates.forEach { it.reset() }
        levels.fill(0.0)
        travel.fill(0.0)
    }

    private fun Calibration.resetMeasurement() {
        started = 0L
        count = 0
        mean = MotionVector(0.0, 0.0, 0.0)
    }
}
