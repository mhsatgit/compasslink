package com.compasslink3d

import android.os.SystemClock
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Streams the latest sensor sample and ordered controller events over an authenticated link. */
internal class ControllerTransport(
    connector: SessionConnector,
    descriptor: JSONObject?,
    onLinkStatus: (LinkStatus, ConnectionEndpoint?) -> Unit,
    onControllerStatus: (Boolean, String) -> Unit,
    onAuthorized: () -> Unit,
    onAuthorizationRejected: () -> Unit,
    private val onNeutralConfirmed: (Int) -> Unit = {},
) {
    private val connector = connector
    private val onLinkStatus = onLinkStatus
    private val onControllerStatus = onControllerStatus
    private val onAuthorized = onAuthorized
    private val onAuthorizationRejected = onAuthorizationRejected

    private class ProfileRequest(val descriptor: JSONObject) {
        val serialized = descriptor.toString()
        val createdAt = SystemClock.elapsedRealtime()
    }
    private class Pending(request: ProfileRequest, revision: Long) {
        val request = request
        val revision = revision
    }

    private class ControllerLink(socket: Socket, protocol: ControllerProtocol) {
        val socket = socket
        val protocol = protocol
        val ordered = OrderedControllerInput()
        val touch = TouchPointerQueue()
        val motionReports = MotionPointerReports()
        val continuous = ContinuousInput()
        val wake = ArrayBlockingQueue<Unit>(1)
        @Volatile var authenticated = false
        @Volatile var pending: Pending? = null
        @Volatile var failure: String? = null

        fun clearInput() {
            ordered.clear()
            touch.clear()
            motionReports.clear()
            continuous.clear()
        }
    }

    private class RoundTrip {
        @Volatile var sentAt = -1L
        @Volatile var roundTripMs: Long? = null
    }

    private val samples = SensorOutbox()
    val sentPoses get() = samples.sent
    private val requested = AtomicReference(descriptor?.let(::ProfileRequest))
    @Volatile var freshMotion = emptyList<String>()
    private val connection = AtomicReference<Socket?>()
    private val controllerLink = AtomicReference<ControllerLink?>()
    private val readyLink = AtomicReference<ControllerLink?>()
    private val profileLock = Any()
    private val overflow = AtomicInteger()
    val profileReady: Boolean get() = readyLink.get()?.pending?.request?.let { it === requested.get() } == true
    val queuedReports: Int get() = readyLink.get()?.let { it.ordered.size + it.touch.size } ?: 0
    val queueOverflows: Int get() = overflow.get()
    @Volatile private var running = true
    private var worker: Thread? = null

    fun start() {
        check(worker == null) { "Transport already started" }
        worker = thread(name = "CompassLink3D-transport", isDaemon = true) {
            var attempts = 0
            try {
                while (running) {
                    var opened: OpenedLink? = null
                    var replies: Thread? = null
                    var openedAt = 0L
                    var failure: LinkException? = null
                    var controller: ControllerLink? = null
                    val roundTrip = if (connector.network) RoundTrip() else null
                    try {
                        val established = connector.open("controller") { socket ->
                            connection.set(socket)
                            if (!running) {
                                closeSocket(socket)
                                throw InterruptedException()
                            }
                        }
                        opened = established
                        openedAt = SystemClock.elapsedRealtime()
                        onLinkStatus(LinkStatus(LinkPhase.CONNECTED, "Connected"), established.endpoint)
                        val link = established.token?.let {
                            ControllerLink(established.socket, ControllerProtocol(it, OutputMode.HYBRID))
                        }
                        controller = link
                        controllerLink.set(link)
                        if (link != null) replies = readReplies(established, link, roundTrip)
                        writePackets(established.writer, link, roundTrip)
                    } catch (error: LinkException) {
                        failure = error
                    } catch (_: IOException) {
                        // Close and retry the transport below.
                    } finally {
                        readyLink.getAndSet(null)?.clearInput()
                        controllerLink.set(null)
                        samples.discard()
                        freshMotion = emptyList()
                        connection.getAndSet(null)?.let(::closeSocket)
                        opened?.socket?.let(::closeSocket)
                        replies?.join()
                    }
                    if (!running) break
                    val message = failure?.message ?: controller?.failure ?: if (connector.network) "PC connection interrupted."
                        else "Waiting for the PC and ADB tunnel."
                    val phase = if (failure?.canRetry == false) LinkPhase.FAILED else LinkPhase.RECONNECTING
                    if (opened != null && SystemClock.elapsedRealtime() - openedAt >= 10_000) attempts = 0
                    onLinkStatus(LinkStatus(phase, message, attempts + 1), null)
                    if (requested.get() != null) onControllerStatus(false, message)
                    if (phase == LinkPhase.FAILED) break
                    Thread.sleep(reconnectDelay(attempts++))
                }
            } catch (_: InterruptedException) {
                // Closing the transport interrupts the writer's queue or reconnect wait.
            }
        }
    }

    private fun writePackets(writer: BufferedWriter, link: ControllerLink?, roundTrip: RoundTrip?) {
        var nextControl = 0L
        var nextSample = 0L
        var nextContinuous = 0L
        while (running) {
            val now = SystemClock.elapsedRealtime()
            if (link?.socket?.isClosed == true) return
            if (roundTrip != null && now - roundTrip.sentAt >= 2000) {
                roundTrip.sentAt = now
                writer.sendLine(linkMessage("ping").put("nonce", now).apply {
                    roundTrip.roundTripMs?.let { put("rttMs", it) }
                }.toString())
            }
            if (now >= nextSample) {
                samples.writeLatest { writer.sendLine(it.encode()) }
                nextSample = now + 20
            }
            if (link == null) {
                Thread.sleep(20)
                continue
            }
            val request = requested.get()
            if (request == null && link.authenticated) {
                link.authenticated = false
                link.pending = null
                writer.sendLine(link.protocol.stop())
                nextControl = 0
            }
            if (request != null && link.authenticated && link.pending?.request !== request) {
                val (revision, message) = link.protocol.profile(request.descriptor)
                link.pending = Pending(request, revision)
                writer.sendLine(message)
            }
            if (request != null && now >= nextControl) {
                val authenticated = link.authenticated
                writer.sendLine(if (authenticated) link.protocol.heartbeat(freshMotion = freshMotion) else link.protocol.start())
                nextControl = now + if (authenticated) 500 else 1000
            }
            val pending = link.pending
            if (readyLink.get() === link && pending != null && pending.request === requested.get()) {
                val event = link.ordered.poll(SystemClock.uptimeMillis())
                if (event != null) {
                    writer.sendLine(link.protocol.input(event, pending.revision))
                    continue
                }
                var touchWritten = false
                val uptime = SystemClock.uptimeMillis()
                // Keep each sample distinct; flush a group only when Android already delivered a batch.
                // Give button edges and neutral releases priority over any pending movement.
                for (index in 0 until 16) {
                    if (!link.ordered.isEmpty || pending.request !== requested.get()) break
                    val pointer = link.touch.poll(uptime) ?: break
                    writer.sendLine(link.protocol.input(pointer, pending.revision), flushNow = false)
                    touchWritten = true
                }
                if (touchWritten) writer.flush()
                if (link.ordered.isEmpty) {
                    // Gyro reports are already paced and integrated by the sensor processor.
                    // Do not quantize them a second time to the slower analog update interval.
                    val updates = if (now >= nextContinuous) {
                        nextContinuous = now + 25
                        link.continuous.drain()
                    } else link.continuous.drainGyroscopes()
                    var written = false
                    for (update in updates) {
                        if (pending.request !== requested.get()) break
                        if (link.ordered.any { it == ControllerInput.Neutral || it is ControllerInput.ConfirmedNeutral }) break
                        if (update is ControllerInput.Gyroscope && link.ordered.any {
                            it is ControllerInput.Gyroscope && it.control == update.control
                        }) continue
                        if (update is ControllerInput.Gyroscope && !freshMotion(update.timestampNs, SystemClock.elapsedRealtimeNanos())) continue
                        writer.sendLine(link.protocol.input(update, pending.revision), flushNow = false)
                        written = true
                    }
                    if (written) writer.flush()
                }
                if (link.touch.hasPending) continue
            }
            link.wake.poll(15, TimeUnit.MILLISECONDS)
        }
    }

    private fun readReplies(opened: OpenedLink, link: ControllerLink, roundTrip: RoundTrip?): Thread {
        link.socket.soTimeout = if (roundTrip == null) 3000 else 6000
        return thread(name = "CompassLink3D-controller-replies", isDaemon = true) {
            try {
                val reader = opened.reader
                while (running) {
                    val line = try {
                        reader.readControllerReply()
                    } catch (error: SocketTimeoutException) {
                        if (roundTrip != null) throw error
                        val request = requested.get()
                        if (request == null || SystemClock.elapsedRealtime() - request.createdAt < 3000) continue
                        throw error
                    } ?: break
                    val reply = JSONObject(line)
                    if (roundTrip != null && reply.optString("type") == "link.pong" &&
                        reply.optInt("version") == CONNECTION_VERSION && reply.optLong("nonce", -2) == roundTrip.sentAt
                    ) {
                        val rtt = SystemClock.elapsedRealtime() - roundTrip.sentAt
                        roundTrip.roundTripMs = rtt
                        onLinkStatus(LinkStatus(LinkPhase.CONNECTED, "Connected", rttMs = rtt), opened.endpoint)
                        continue
                    }
                    if (!link.protocol.accepts(reply)) continue
                    when (reply.optString("type")) {
                        "controller.ready" -> {
                            if (link.authenticated) continue
                            link.authenticated = true
                            link.wake.offer(Unit)
                            onAuthorized()
                            if (requested.get() != null) onControllerStatus(false, "Synchronizing the controller profile…")
                        }
                        "controller.profile.ready" -> {
                            val pending = link.pending ?: continue
                            if (reply.optLong("revision") != pending.revision) continue
                            val ready = synchronized(profileLock) {
                                pending.request === requested.get() && readyLink.compareAndSet(null, link)
                            }
                            if (ready) {
                                link.wake.offer(Unit)
                                val status = when (pending.request.descriptor.getString("outputMode")) {
                                    "gamepad" -> "Xbox controller connected in Windows"
                                    "hybrid" -> "Keyboard, mouse and Xbox connected"
                                    else -> "Connected · Profile synchronized"
                                }
                                onControllerStatus(true, status)
                            }
                        }
                        "controller.profile.error" -> {
                            val pending = link.pending ?: continue
                            if (reply.optLong("revision") != pending.revision || pending.request !== requested.get()) continue
                            onControllerStatus(false, reply.optString("message", "Controller profile rejected by the PC"))
                        }
                        "controller.neutral.ready" -> {
                            val pending = link.pending ?: continue
                            if (readyLink.get() !== link || pending.request !== requested.get() ||
                                reply.optLong("revision") != pending.revision) continue
                            val confirmation = reply.optInt("confirm")
                            if (confirmation > 0) onNeutralConfirmed(confirmation)
                        }
                        "controller.error" -> {
                            val wasReady = readyLink.compareAndSet(link, null)
                            link.clearInput()
                            val error = reply.optString("message", "Windows controller unavailable")
                            link.failure = error
                            onControllerStatus(false, error)
                            if (reply.optString("code") == "authorization") {
                                onAuthorizationRejected()
                                break
                            }
                            if (wasReady || link.authenticated) break
                        }
                    }
                }
            } catch (_: IOException) {
                // EOF, timeout and connection errors take the same neutral reconnect path.
            } catch (_: JSONException) {
                link.failure = "Invalid controller reply from the PC."
                onControllerStatus(false, "Invalid controller reply from the PC.")
            } finally {
                readyLink.compareAndSet(link, null)
                closeSocket(link.socket)
            }
        }
    }

    fun send(sample: SensorSample) {
        if (running) samples.offer(sample)
    }

    fun clearSamples() = samples.reset()

    fun discardPointer(id: String) {
        readyLink.get()?.let { link ->
            link.touch.discard(id)
            link.motionReports.discard(id)
            link.continuous.discardPointer(id)
        }
    }

    fun switchProfile(descriptor: JSONObject?): Boolean = synchronized(profileLock) {
        val next = descriptor?.let(::ProfileRequest)
        if (requested.get()?.serialized == next?.serialized) return@synchronized false
        val old = readyLink.getAndSet(null)
        freshMotion = emptyList()
        old?.clearInput()
        requested.set(next)
        controllerLink.get()?.wake?.offer(Unit)
        true
    }

    fun sendInput(event: ControllerInput): Boolean = synchronized(profileLock) {
        val link = readyLink.get() ?: return@synchronized false
        if (link.pending?.request !== requested.get()) return@synchronized false
        val neutral = event == ControllerInput.Neutral || event is ControllerInput.ConfirmedNeutral
        if (neutral) {
            link.clearInput()
        }
        val release = if (event is ControllerInput.Axis &&
            event.value.x == 0.0 && event.value.y == 0.0) {
            link.continuous.discardAxis(event.control)
            true
        } else if (event is ControllerInput.Gyroscope && event.timestampNs == 0L) {
            link.continuous.discardGyroscope(event.control)
            true
        } else false
        val ordered = release || neutral || event is ControllerInput.Digital || event is ControllerInput.TouchPointer && event.ordered
        when {
            ordered -> if (!link.ordered.offer(event)) {
                // Losing even one transition can leave a native output held.
                overflow.incrementAndGet()
                readyLink.compareAndSet(link, null)
                closeSocket(link.socket)
                return@synchronized false
            }
            event is ControllerInput.Pointer && event.timestampNs > 0 -> {
                val age = (SystemClock.elapsedRealtimeNanos() - event.timestampNs) / 1_000_000
                if (age !in 0..80) return@synchronized false
                val report = link.motionReports.quantize(event, SystemClock.uptimeMillis() - age) ?: return@synchronized false
                link.touch.offer(report)
            }
            event is ControllerInput.TouchPointer -> link.touch.offer(event)
            else -> link.continuous.offer(event)
        }
        if (ordered || event is ControllerInput.TouchPointer || event is ControllerInput.Pointer || event is ControllerInput.Gyroscope)
            link.wake.offer(Unit)
        true
    }

    fun close() {
        running = false
        readyLink.set(null)
        connection.getAndSet(null)?.let(::closeSocket)
        worker?.interrupt()
        samples.discard()
    }

    private fun BufferedWriter.sendLine(line: String, flushNow: Boolean = true) {
        write(line)
        newLine()
        if (flushNow) flush()
    }

    private fun closeSocket(socket: Socket) {
        try {
            socket.close()
        } catch (_: IOException) {
            // A failed close cannot make this disposable socket reusable.
        }
    }
}

internal fun reconnectDelay(attempt: Int, jitter: Long = kotlin.random.Random.nextLong(0, 250)): Long =
    (500L shl attempt.coerceIn(0, 4)) + jitter.coerceIn(0, 249)
