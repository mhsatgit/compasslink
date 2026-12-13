package com.compasslink3d

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** The writer coalesces pending updates. Count poses only after the socket flush succeeds. */
internal class SensorOutbox {
    private class Pending(val sample: SensorSample, val counter: AtomicLong)
    private val latest = AtomicReference<Pending?>()
    private var counter = AtomicLong()
    val sent get() = counter.get()

    // Called from the UI thread. A late write belongs to the old stream's counter.
    fun offer(sample: SensorSample) = latest.set(Pending(sample, counter))
    fun reset() {
        discard()
        counter = AtomicLong()
    }

    fun discard() = latest.set(null)

    fun writeLatest(write: (SensorSample) -> Unit) {
        val pending = latest.getAndSet(null) ?: return
        write(pending.sample)
        if (pending.sample.pose != null) pending.counter.incrementAndGet()
    }
}
