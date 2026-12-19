package com.compasslink3d

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.Reader
import java.util.UUID

internal fun Reader.readControllerReply(): String? {
    val line = StringBuilder()
    while (true) {
        when (val character = read()) {
            -1 -> return null
            10 -> return line.toString().trimEnd('\r')
            else -> {
                if (line.length >= 4096) throw IOException("Controller reply exceeds the frame limit")
                line.append(character.toChar())
            }
        }
    }
}

internal class ControllerProtocol(private val token: String, private val mode: OutputMode, private val motion: Boolean = false) {
    private val version = if (mode == OutputMode.HYBRID) 5 else if (motion) 4 else 3
    private val sessionId = UUID.randomUUID().toString()
    private var sequence = 0L

    fun start() = packet("controller.start", 0).put("token", token).put("outputMode", mode.wire).toString()

    fun stop() = packet("controller.stop", ++sequence).put("keepLink", true).toString()

    fun heartbeat(motionFresh: Boolean = false, freshMotion: List<String> = emptyList()) = packet("controller.heartbeat", ++sequence)
        .apply {
            if (version == 5) put("freshMotion", org.json.JSONArray(freshMotion))
            else if (motion) put("motionFresh", motionFresh)
        }.toString()

    fun profile(descriptor: JSONObject): Pair<Long, String> {
        val revision = ++sequence
        return revision to packet("controller.profile", revision).put("profile", descriptor).toString()
    }

    fun input(event: ControllerInput, revision: Long): String = when (event) {
        is ControllerInput.Digital -> control("controller.input", event.control, revision).put("slot", event.slot.wire)
            .put("action", if (event.down) "DOWN" else "UP")
        is ControllerInput.Axis -> control("controller.axis", event.control, revision)
            .put("x", event.value.x.coerceIn(-1.0, 1.0)).put("y", event.value.y.coerceIn(-1.0, 1.0))
        is ControllerInput.Pointer -> control("controller.pointer", event.control, revision)
            .put("dx", event.delta.x.toInt()).put("dy", event.delta.y.toInt())
        is ControllerInput.TouchPointer -> control("controller.pointer", event.control, revision)
            .put("dx", event.dx).put("dy", event.dy)
        is ControllerInput.Wheel -> control("controller.wheel", event.control, revision).put("ticks", event.ticks.toInt())
        is ControllerInput.Gyroscope -> control("controller.motion", event.control, revision).apply {
            if (event.timestampNs == 0L) put("active", false)
            else put("active", true).put("levels", JSONArray(event.levels)).put("travel", JSONArray(event.travel))
        }
        ControllerInput.Neutral -> packet("controller.neutral", ++sequence).apply { if (version == 5) put("revision", revision) }
        is ControllerInput.ConfirmedNeutral -> packet("controller.neutral", ++sequence)
            .put("revision", revision).put("confirm", event.request)
    }.toString()

    fun accepts(response: JSONObject) =
        response.optInt("version") == version && response.optString("sessionId") == sessionId

    private fun control(type: String, id: String, revision: Long) =
        packet(type, ++sequence).put("control", id).put("revision", revision)

    private fun packet(type: String, sequence: Long) = JSONObject()
        .put("version", version).put("type", type).put("sessionId", sessionId).put("sequence", sequence)
}

/** Keep drag reports between their press and release, reserving space for digital edges. */
internal class OrderedControllerInput {
    private companion object {
        const val MAX_DRAG_REPORTS = 48
        const val MAX_EDGES = 64
        const val MAX_DRAG_AGE_MS = 80L
    }

    private val pending = ArrayDeque<ControllerInput>()
    private var reports = 0
    val size: Int @Synchronized get() = pending.size
    val isEmpty: Boolean @Synchronized get() = pending.isEmpty()

    @Synchronized
    fun offer(event: ControllerInput): Boolean {
        if (event is ControllerInput.TouchPointer) {
            if (reports == MAX_DRAG_REPORTS) {
                // A writer stall can leave the queue full of reports that would be skipped on read.
                val expired = pending.indexOfFirst { it is ControllerInput.TouchPointer &&
                    event.sampledAt - it.sampledAt > MAX_DRAG_AGE_MS }
                if (expired < 0) return true
                pending.removeAt(expired)
                reports--
            }
            reports++
        } else if (pending.size - reports == MAX_EDGES) return false
        pending.addLast(event)
        return true
    }

    @Synchronized
    fun poll(now: Long): ControllerInput? {
        while (true) {
            val event = pending.removeFirstOrNull() ?: return null
            if (event !is ControllerInput.TouchPointer) return event
            reports--
            if (now - event.sampledAt <= MAX_DRAG_AGE_MS) return event
        }
    }

    @Synchronized
    fun any(predicate: (ControllerInput) -> Boolean) = pending.any(predicate)

    @Synchronized
    fun clear() {
        pending.clear()
        reports = 0
    }
}

/** Keeps analog updates bounded without discarding partial mouse pixels or wheel steps. */
internal class ContinuousInput {
    private val axes = mutableMapOf<String, LayoutPoint>()
    private val activeAxes = mutableSetOf<String>()
    private val deltas = mutableMapOf<String, LayoutPoint>()
    private val wheels = mutableMapOf<String, Double>()
    private val gyroscopes = mutableMapOf<String, ControllerInput.Gyroscope>()

    // Partial pixels and wheel steps are retained, but must never keep the writer awake.
    val hasPending: Boolean @Synchronized get() = axes.isNotEmpty() ||
        deltas.values.any { it.x.toInt() != 0 || it.y.toInt() != 0 } || wheels.values.any { it.toInt() != 0 }
    val hasGyroscopes: Boolean @Synchronized get() = gyroscopes.isNotEmpty()

    @Synchronized
    fun isAxisEdge(event: ControllerInput.Axis): Boolean {
        if (event.value.x == 0.0 && event.value.y == 0.0) {
            activeAxes.remove(event.control)
            axes.remove(event.control)
            return true
        }
        return activeAxes.add(event.control)
    }

    @Synchronized
    fun offer(event: ControllerInput) {
        when (event) {
            is ControllerInput.Axis -> axes[event.control] = event.value
            is ControllerInput.Pointer -> {
                val pending = deltas[event.control]?.plus(event.delta) ?: event.delta
                deltas[event.control] = LayoutPoint(pending.x.coerceIn(-1024.0, 1024.0), pending.y.coerceIn(-1024.0, 1024.0))
            }
            is ControllerInput.Wheel -> wheels[event.control] = ((wheels[event.control] ?: 0.0) + event.ticks).coerceIn(-24.0, 24.0)
            is ControllerInput.Gyroscope -> {
                val previous = gyroscopes[event.control]
                gyroscopes[event.control] = if (previous == null) event else event.copy(
                    travel = event.travel.mapIndexed { index, value -> (value + previous.travel[index]).coerceAtMost(.2) },
                )
            }
            else -> Unit
        }
    }

    @Synchronized
    fun discardAxis(control: String) {
        axes.remove(control)
    }

    @Synchronized
    fun discardPointer(control: String) {
        deltas.remove(control)
    }

    @Synchronized
    fun discardGyroscope(control: String) {
        gyroscopes.remove(control)
    }

    @Synchronized
    fun drainGyroscopes(): List<ControllerInput.Gyroscope> =
        if (gyroscopes.isEmpty()) emptyList() else gyroscopes.values.toList().also { gyroscopes.clear() }

    @Synchronized
    fun drain(): List<ControllerInput> = buildList {
        addAll(gyroscopes.values)
        gyroscopes.clear()
        for ((control, value) in axes) add(ControllerInput.Axis(control, value))
        axes.clear()
        for (entry in deltas.entries) {
            val x = entry.value.x.toInt().coerceIn(-512, 512)
            val y = entry.value.y.toInt().coerceIn(-512, 512)
            if (x != 0 || y != 0) {
                val sent = LayoutPoint(x.toDouble(), y.toDouble())
                add(ControllerInput.Pointer(entry.key, sent))
                entry.setValue(entry.value - sent)
            }
        }
        for (entry in wheels.entries) {
            val count = entry.value.toInt().coerceIn(-8, 8)
            if (count != 0) {
                add(ControllerInput.Wheel(entry.key, count.toDouble()))
                entry.setValue(entry.value - count)
            }
        }
    }

    @Synchronized
    fun clear() {
        axes.clear()
        activeAxes.clear()
        deltas.clear()
        wheels.clear()
        gyroscopes.clear()
    }
}
