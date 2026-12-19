package com.compasslink3d

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** The writer coalesces pending updates. Count poses only after the socket flush succeeds. */
internal class SensorOutbox {
    private class Pending(val sample: SensorSample, val counter: AtomicLong)
    private val latest = AtomicReference<Pending?>()
    @Volatile private var counter = AtomicLong()
    private val replaced = AtomicLong()
    private val expired = AtomicLong()
    val coalesced get() = replaced.get()
    val stale get() = expired.get()
    val hasPending get() = latest.get() != null
    val sent get() = counter.get()

    // Called from the UI thread. A late write belongs to the old stream's counter.
    fun offer(sample: SensorSample): Boolean {
        val prior = latest.getAndSet(Pending(sample, counter))
        if (prior != null) replaced.incrementAndGet()
        return prior == null
    }
    fun reset() {
        discard()
        counter = AtomicLong()
    }

    fun discard() = latest.set(null)

    fun writeLatest(nowNs: Long? = null, write: (SensorSample) -> Unit) {
        val pending = latest.getAndSet(null) ?: return
        if (pending.counter !== counter ||
            (nowNs != null && pending.sample.pose != null && !freshMotion(pending.sample.timestamp, nowNs))) {
            expired.incrementAndGet()
            return
        }
        write(pending.sample)
        if (pending.sample.pose != null) pending.counter.incrementAndGet()
    }
}
