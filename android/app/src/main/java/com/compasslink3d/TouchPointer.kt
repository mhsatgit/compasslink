package com.compasslink3d

import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.pow
import kotlin.math.round

/** Relative screen-space tracking with speed-based gain and fractional carry. */
internal class TouchPointer(
    private val control: LayoutControl,
    private val density: Double,
    start: LayoutPoint,
    startedAt: Long,
    private val sensitivity: Double = control.settings.sensitivity,
    private val ordered: Boolean = false,
) {
    private var previous = start
    private var previousAt = startedAt
    private var fraction = LayoutPoint(0.0, 0.0)

    fun move(point: LayoutPoint, time: Long, enabled: Boolean = true, minimumElapsed: Boolean = false): ControllerInput.TouchPointer? {
        val elapsed = if (minimumElapsed) (time - previousAt).coerceAtLeast(1) else time - previousAt
        if (elapsed <= 0) return null
        val delta = (point - previous) * (1 / density)
        previous = point
        previousAt = time
        if (!enabled || (delta.x == 0.0 && delta.y == 0.0)) return null
        val speed = delta.length * 1000 / elapsed
        val gain = if (speed <= 300) 1.0 else (1 + 1.2 * (speed / 300 - 1).pow(1.25)).coerceAtMost(4.0)
        val scale = sensitivity * gain
        val x = fraction.x + (delta.x * scale * if (control.settings.invertX) -1 else 1).coerceIn(-512.0, 512.0)
        val y = fraction.y + (delta.y * scale * if (control.settings.invertY) -1 else 1).coerceIn(-512.0, 512.0)
        val dx = round(x).toInt().coerceIn(-512, 512)
        val dy = round(y).toInt().coerceIn(-512, 512)
        fraction = LayoutPoint(x - dx, y - dy)
        return if (dx == 0 && dy == 0) null else ControllerInput.TouchPointer(control.id, dx, dy, time, ordered)
    }
}

/** Keeps a short ordered window of touch reports. Old motion is never replayed after a stall. */
internal class TouchPointerQueue {
    private val pending = ArrayBlockingQueue<ControllerInput.TouchPointer>(48)
    val size get() = pending.size
    val hasPending get() = pending.isNotEmpty()

    fun offer(event: ControllerInput.TouchPointer) {
        if (!pending.offer(event)) {
            pending.poll()
            pending.offer(event)
        }
    }

    fun poll(now: Long): ControllerInput.TouchPointer? {
        while (true) {
            val event = pending.poll() ?: return null
            if (now - event.sampledAt <= 80) return event
        }
    }

    fun discard(id: String) { pending.removeIf { it.control == id } }

    fun clear() = pending.clear()
}


/** Quantize relative motion at sample cadence, carrying subpixel movement per mapping. */
internal class MotionPointerReports {
    private val carry = mutableMapOf<String, LayoutPoint>()

    @Synchronized
    fun quantize(event: ControllerInput.Pointer, uptime: Long): ControllerInput.TouchPointer? {
        val sum = event.delta + (carry[event.control] ?: LayoutPoint(0.0, 0.0))
        val dx = round(sum.x).toInt()
        val dy = round(sum.y).toInt()
        carry[event.control] = LayoutPoint(sum.x - dx, sum.y - dy)
        return if (dx == 0 && dy == 0) null else ControllerInput.TouchPointer(event.control, dx, dy, uptime)
    }

    @Synchronized fun discard(id: String) { carry.remove(id) }
    @Synchronized fun clear() { carry.clear() }
}
