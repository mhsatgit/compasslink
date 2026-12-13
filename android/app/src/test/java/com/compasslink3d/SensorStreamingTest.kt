package com.compasslink3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import kotlin.math.sqrt

class SensorStreamingTest {
    private val identity = MotionQuaternion.IDENTITY
    private fun sample(at: Long, pose: MotionQuaternion? = identity) =
        SensorSample(pose, null, null, at, 0, "usb", emptyList())

    @Test fun screenTopAndDialAgreeInAllFourOrientations() {
        for (quarter in 0..3) {
            val q = identity.forDisplay(quarter)
            assertEquals(quarter * 90.0, q.headingDegrees()!!, 1e-6)
            assertEquals(0.0, q.angles().x, 1e-6)
            assertEquals(0.0, q.angles().z, 1e-6)
        }
        assertEquals(0, roundedHeading(359.7))
        assertEquals(359, roundedHeading(359.4))
    }

    @Test fun verticalDisplayHasNoFalseNorthReading() {
        val half = sqrt(.5)
        val upright = MotionQuaternion(half, 0.0, 0.0, half)
        assertNull(upright.forDisplay(0).headingDegrees())
        assertEquals(90.0, upright.forDisplay(1).headingDegrees()!!, 1e-6)
        assertEquals(270.0, upright.forDisplay(3).headingDegrees()!!, 1e-6)
    }

    @Test fun coalescingAndDiagnosticsOnlyPacketsDoNotInflatePoseCount() {
        val queue = SensorOutbox()
        queue.offer(sample(1))
        queue.offer(sample(2))
        assertEquals(0L, queue.sent)
        queue.writeLatest { assertEquals(2L, it.timestamp) }
        queue.offer(sample(3, null))
        queue.writeLatest { assertNull(it.pose) }
        queue.writeLatest { error("already drained") }
        assertEquals(1L, queue.sent)
    }

    @Test fun failedAndCancelledWritesDoNotCount() {
        val queue = SensorOutbox()
        queue.offer(sample(1))
        assertThrows(IOException::class.java) { queue.writeLatest { throw IOException() } }
        queue.offer(sample(2))
        queue.discard()
        queue.writeLatest { error("cleared while disconnecting") }
        queue.offer(sample(3))
        queue.writeLatest { queue.reset() }
        assertEquals(0L, queue.sent)
        queue.offer(sample(4))
        queue.writeLatest { }
        assertEquals(1L, queue.sent)
    }
}
