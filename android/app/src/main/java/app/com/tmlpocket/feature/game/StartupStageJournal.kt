package app.com.tmlpocket.feature.game

import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Latest-only progress for one game process. Critical markers still flush synchronously. */
internal class StartupStageJournal(
    val session: String,
    private val write: (String) -> Unit,
) {
    private val worker = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "GameStageWriter").apply { isDaemon = true }
    }.apply {
        setKeepAliveTime(5, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }

    private val ioLock = Any()
    private var latest: String? = null
    private var saved: String? = null
    private var scheduled = false
    private var nextWrite = System.nanoTime()

    @Synchronized
    fun record(detail: String) {
        if (worker.isShutdown) return
        val value = detail.take(2000)
        if (latest == value && saved == value) return
        latest = value
        if (scheduled) return
        // If scheduling fails, keep the latest detail available for the next flush.
        scheduled = runCatching {
            worker.schedule({ drain(fromWorker = true, closing = false) }, nextWrite - System.nanoTime(), TimeUnit.NANOSECONDS)
        }.isSuccess
    }

    fun flush() = drain(fromWorker = false, closing = false)

    fun close() = drain(fromWorker = false, closing = true)

    // Take the snapshot only after acquiring the I/O lock. A delayed worker can never
    // overwrite a newer flush, and progress producers never wait for a disk write.
    private fun drain(fromWorker: Boolean, closing: Boolean): Unit = synchronized(ioLock) {
        val value = synchronized(this) {
            if (worker.isShutdown) return
            if (closing) worker.shutdown()
            if (fromWorker) scheduled = false
            val detail = latest ?: return
            if (saved == detail) return
            nextWrite = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200)
            detail
        }
        // Keep failed writes retryable without blocking the failure or exit marker.
        if (runCatching { write(value) }.isSuccess) synchronized(this) { saved = value }
    }
}
