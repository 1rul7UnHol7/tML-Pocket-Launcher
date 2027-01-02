package app.com.tmlpocket.feature.launcher

import java.io.InterruptedIOException
import org.json.JSONObject

/** Progress belongs to one transfer. Cancellation and the start of commit are mutually exclusive. */
internal class ActiveDownload(val id: Long, val method: String, val contentKey: String) {
    var message = "Processing…"
    var progress = -1
    var lastProgressNanos = 0L
    @Volatile var waitingForInstall = false
    @Volatile var cancelled = false
        private set
    @Volatile var installing = false
        private set

    private val canCancel get() = !cancelled && !installing && !(method == "download" && waitingForInstall)

    @Synchronized fun cancel() {
        check(canCancel) { "Download finished. Installation is queued or in progress." }
        cancelled = true
    }

    @Synchronized fun beginInstall() {
        if (cancelled) throw InterruptedIOException("Operation canceled.")
        installing = true
    }

    fun snapshot() = JSONObject().put("operation", method).put("message", message)
        .put("progress", progress).put("canCancel", canCancel)
}
