package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.com.tmlpocket.feature.launcher.DownloadService
import app.com.tmlpocket.feature.launcher.LauncherController
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Main-thread owner. An Activity can detach without cancelling in-flight requests or the next batch. */
internal class LauncherSession private constructor(private val context: Context) {
    val controller = LauncherController(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var runner: Job? = null
    var ui: LauncherUi? = null
        private set
    var state by mutableStateOf(controller.snapshot())
        private set
    val queue = StoreDownloads(context.getSharedPreferences("native-downloads", Context.MODE_PRIVATE), this) { id ->
        val path = File(context.filesDir, "downloads/workshop-$id")
        if (path.exists()) {
            val trash = File(context.cacheDir, "workshop-discard-${UUID.randomUUID()}")
            if (path.renameTo(trash)) Thread { trash.deleteRecursively() }.start()
            else path.deleteRecursively()
        }
    }

    init {
        controller.observer = { snapshot ->
            state = snapshot
            ui?.applySnapshot(snapshot)
        }
    }

    fun attach(screen: LauncherUi) {
        ui = screen
        state = controller.snapshot()
        screen.applySnapshot(state)
        if (runner != null) updateTransfers()
    }

    fun startQueue() {
        if (runner == null) runner = scope.launch { queue.runQueue() }
        updateTransfers()
    }

    suspend fun transfer(method: String, args: JSONObject): Any = suspendCancellableCoroutine { continuation ->
        controller.request(method, args) { continuation.resumeWith(it) }
    }

    fun detach(screen: LauncherUi, recreating: Boolean) {
        if (ui !== screen) return
        ui = null
        if (!recreating) closeIfIdle()
    }

    fun updateTransfers() {
        val active = queue.tasks.any { it.active }
        if (active && runner != null) DownloadService.begin(context) else {
            DownloadService.end()
            if (ui == null) scope.launch { closeIfIdle() }
        }
    }

    private fun closeIfIdle() {
        if (ui != null || (runner != null && queue.tasks.any { it.active })) return
        scope.cancel()
        controller.close()
        if (current === this) current = null
    }

    companion object {
        private var current: LauncherSession? = null
        fun acquire(context: Context) = current ?: LauncherSession(context.applicationContext).also { current = it }
    }
}
