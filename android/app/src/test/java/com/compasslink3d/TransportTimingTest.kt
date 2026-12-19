package com.compasslink3d

import org.junit.Assert.*
import org.junit.Test

class TransportTimingTest {
    @Test fun frameBoundsIncludeMultibyteCharacters() {
        for (limit in listOf(4096, 32768)) {
            assertTrue(fitsFrame("a".repeat(limit), limit))
            assertFalse(fitsFrame("a".repeat(limit + 1), limit))
            val full = "📱".repeat(limit / 4)
            assertTrue(fitsFrame(full, limit))
            assertFalse(fitsFrame(full + "a", limit))
        }
    }

    @Test fun deadlinesSkipMissedPeriodsAndIgnoreDormantQueues() {
        val off = Long.MAX_VALUE
        assertEquals(off, writerDeadline(off, off, off, off))
        assertEquals(20L, writerDeadline(2000, 500, 20, 25))
        assertEquals(25L, writerDeadline(2000, 500, off, 25))
        assertEquals(500L, writerDeadline(2000, 500, off, off))
        assertEquals(111L, nextDeadline(0, 91, 20))
        assertEquals(120L, nextDeadline(100, 115, 20))
        assertEquals(1025L, nextDeadline(100, 1000, 25))
        assertEquals(2000L, nextDeadline(500, 1947, 500))
    }

    @Test fun fractionalRemaindersCannotSpinTheWriter() {
        val queue = ContinuousInput()
        val pixel = ControllerInput.Pointer("mouse", LayoutPoint(-.5, .25))
        val wheel = ControllerInput.Wheel("wheel", .75)
        queue.offer(pixel)
        queue.offer(wheel)
        assertFalse(queue.hasPending)
        queue.offer(pixel)
        queue.offer(wheel)
        assertTrue(queue.hasPending)
        assertEquals(2, queue.drain().size)
        assertFalse(queue.hasPending)
        queue.offer(wheel)
        assertTrue(queue.hasPending)
    }

    @Test fun quickAxesKeepBothEdgesAndDiscardSupersededState() {
        val queue = ContinuousInput()
        val edges = OrderedControllerInput()
        val first = ControllerInput.Axis("stick", LayoutPoint(.7, 0.0))
        val last = first.copy(value = LayoutPoint(0.0, 0.0))
        for (event in listOf(first, first.copy(value = LayoutPoint(.8, .4)), last)) {
            if (queue.isAxisEdge(event)) assertTrue(edges.offer(event)) else queue.offer(event)
        }
        assertEquals(first, edges.poll(1))
        assertEquals(last, edges.poll(1))
        assertFalse(queue.hasPending)
        assertTrue(queue.isAxisEdge(first))
        assertTrue(queue.isAxisEdge(first.copy(control = "trigger")))
        queue.clear()
        assertTrue(queue.isAxisEdge(first))
    }

    @Test fun stalePoseNeverReachesEncoder() {
        val queue = SensorOutbox()
        val sample = SensorSample(MotionQuaternion(0.0, 0.0, 0.0, 1.0), "rotation", 1, 42, 0, "network", emptyList())
        assertTrue(queue.offer(sample))
        assertFalse(queue.offer(sample))
        queue.writeLatest(900_000_000) { error("stale pose was written") }
        assertFalse(queue.hasPending)
        assertEquals(1L, queue.stale)
        assertEquals(1L, queue.coalesced)
        assertEquals(0L, queue.sent)
    }

    @Test fun bluetoothPongsDoNotRewriteEncryptedState() {
        val wifi = ConnectionEndpoint("192.168.1.1", 8766)
        val radio = ConnectionEndpoint.forBluetooth("00:12:34:56:78:90")
        val initial = PairedComputer("id", "PC", "pin", wifi, "device", "token")
        val connected = initial.connectedAt(radio, false, 1)
        assertSame(wifi, connected.endpoint)
        assertSame(radio, connected.bluetoothPeer)
        repeat(100) { assertSame(connected, connected.connectedAt(radio, true, it + 2L)) }
        assertSame(connected, connected.connectedAt(wifi, true, 103))
        assertNotSame(connected, connected.connectedAt(radio, false, 104))
        assertNotSame(connected, connected.connectedAt(wifi.copy(port = 9999), true, 105))
    }

    @Test fun crowdedDiscoveryRetainsBluetoothFallback() {
        val wifi = (1..10).map { ConnectionEndpoint("192.168.1.$it", 8766) }
        val radio = ConnectionEndpoint.forBluetooth("00:12:34:56:78:90")
        assertEquals(wifi.take(7) + radio, connectionAttempts(wifi + wifi + radio))
        assertEquals(wifi.take(8), connectionAttempts(wifi))
        assertEquals(listOf(radio) + wifi.take(7), connectionAttempts(listOf(radio) + wifi))
    }
}
