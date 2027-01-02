package app.com.tmlpocket.feature.stores.deck

import java.io.InterruptedIOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Coalesce download callbacks and restart the sample after a mirror fallback or a pause. */
internal class DeckProgress(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    data class Sample(val done: Long, val total: Long, val bytesPerSecond: Long, val secondsLeft: Long)
    private var start = 0L
    private var base = 0L
    private var size = -1L
    private var last = -1L
    private val gate = ReentrantLock()
    private val resumed = gate.newCondition()
    @Volatile var paused = false
        private set

    fun pause(value: Boolean) = gate.withLock {
        paused = value
        if (!value) resumed.signalAll()
    }

    // Called by the transfer worker when starting a new request or unpacking a cached package.
    fun reset() {
        size = -1L
    }

    fun sample(done: Long, total: Long): Sample? {
        gate.withLock {
            if (paused) size = -1
            while (paused) resumed.await()
        }
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
        val time = now()
        if (size != total || done < last) {
            size = total
            start = time
            base = done
            last = done
            return Sample(done, total, 0, 0)
        }
        last = done
        val interval = time - start
        if (interval < 500 && done < total) return null
        val rate = (done - base) * 1000 / interval.coerceAtLeast(1)
        start = time
        base = done
        return Sample(done, total, rate, if (rate > 0) (total - done + rate - 1) / rate else 0L)
    }
}
