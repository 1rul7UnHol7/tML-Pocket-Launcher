package app.com.tmlpocket.core.platform

import android.app.Activity
import android.app.GameManager
import android.app.GameState
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import app.com.tmlpocket.feature.game.DiscordPresence
import app.com.tmlpocket.feature.game.GameHostActivity
import java.io.BufferedReader
import java.io.FileReader
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal fun <T> runOnDispatcherBlocking(
    isOnDispatcher: Boolean,
    post: (Runnable) -> Boolean,
    timeoutMs: Long = 500L,
    action: () -> T,
): T? {
    if (isOnDispatcher) {
        return runCatching(action).getOrNull()
    }
    val result = AtomicReference<T?>(null)
    val latch = CountDownLatch(1)
    val posted = post(
        Runnable {
            try {
                result.set(runCatching(action).getOrNull())
            } finally {
                latch.countDown()
            }
        },
    )
    if (!posted) return null
    return try {
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            null
        } else {
            result.get()
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    }
}

internal data class GameStateFlags(
    var startupLoading: Boolean = false,
    var managedLoading: Boolean = false,
    var modLoading: Boolean = false,
    var currentGameMode: Int = AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE,
) {
    val isLoading: Boolean
        get() = startupLoading || managedLoading || modLoading

    val effectiveGameMode: Int
        get() = if (modLoading) AndroidBridge.GAME_STATE_CONTENT else currentGameMode

    fun reset() {
        startupLoading = false
        managedLoading = false
        modLoading = false
        currentGameMode = AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE
    }

    /** Returns true when GameHostActivity.setModLoading(modLoading) should be notified. */
    fun applySetGameState(isLoading: Int, mode: Int): Boolean {
        val loading = isLoading != 0
        if (mode == AndroidBridge.GAME_STATE_CONTENT) {
            modLoading = loading
            return true
        }
        managedLoading = loading
        currentGameMode = mode
        return false
    }
}

/** Android implementation used by the CoreCLR-side JniAndroidBridge. */
object AndroidBridge {
    private const val STATUS_TAG = "tMLPocketStatus"
    private const val ADPF_TAG = "tMLPocketAdpf"
    private const val THERMAL_POLL_INTERVAL_MS = 5000L
    private const val THERMAL_FORECAST_SECONDS = 10
    const val GAME_STATE_NONE = 0
    const val GAME_STATE_GAMEPLAY_INTERRUPTIBLE = 1
    const val GAME_STATE_GAMEPLAY_UNINTERRUPTIBLE = 2
    const val GAME_STATE_CONTENT = 3
    const val THERMAL_PRESSURE_NORMAL = 0
    const val THERMAL_PRESSURE_WARM = 1
    const val THERMAL_PRESSURE_THROTTLING = 2
    private const val MEMORY_SAMPLE_INTERVAL_MS = 3_000L
    private const val EVENT_LIFECYCLE = 0
    private const val EVENT_TEXT = 1
    private const val EVENT_KEY = 2
    private const val EVENT_FOCUS = 4
    private const val EVENT_BACK = 5
    private const val EVENT_PERMISSION = 6
    private const val EVENT_LAUNCHER_ACTION = 7
    private const val EVENT_IME_COMMIT = 8
    private const val EVENT_IME_COMPOSITION = 9
    private const val EVENT_IME_VISIBILITY = 10
    private const val EVENT_KEYBOARD_REQUEST = 11

    @Volatile private var frameRate = 0
    @Volatile private var sampledAt = 0L
    @Volatile private var processPssKiB = 0
    @Volatile private var memorySamplePending = false
    private var nextMemorySampleAt = 0L
    private val memoryWorker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tml-memory-sampler").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    @JvmStatic fun startDedicatedServer(arguments: String): Int {
        val activity = activityReference?.get() ?: return -1
        return app.com.tmlpocket.core.runtime.DedicatedServerService.launch(activity, arguments)
    }

    @JvmStatic fun pickInventoryPng(buffer: ByteArray): Int =
        (currentActivity() as? GameHostActivity)?.pickInventoryPng(buffer) ?: -1

    @JvmStatic fun reportFrameRate(fps: Int): Int {
        frameRate = fps
        sampledAt = SystemClock.elapsedRealtime()
        return 0
    }

    @JvmStatic external fun isInventoryOpen(): Boolean

    private fun readProcessRssKiB(): Int {
        // Read VmRSS from /proc/self/status instead of Debug.getMemoryInfo (/proc/self/smaps)
        // to avoid periodic kernel mmap_lock stalls on modded tML's large VMA table.
        return try {
            BufferedReader(FileReader("/proc/self/status"), 1024).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.startsWith("VmRSS:")) {
                        var index = 6
                        val length = line.length
                        while (index < length && line[index] <= ' ') index++
                        var value = 0
                        var foundDigit = false
                        while (index < length) {
                            val ch = line[index]
                            if (ch in '0'..'9') {
                                value = value * 10 + (ch - '0')
                                foundDigit = true
                                index++
                            } else {
                                break
                            }
                        }
                        return if (foundDigit) value else 0
                    }
                }
            }
            0
        } catch (_: Throwable) {
            0
        }
    }

    @JvmStatic
    @Synchronized
    fun recentProcessPssKiB(): Int {
        val now = SystemClock.elapsedRealtime()
        if (now >= nextMemorySampleAt && !memorySamplePending) {
            nextMemorySampleAt = now + MEMORY_SAMPLE_INTERVAL_MS
            memorySamplePending = true
            memoryWorker.execute {
                try {
                    val rssKiB = readProcessRssKiB()
                    if (rssKiB > 0) {
                        processPssKiB = rssKiB
                    } else {
                        val memory = Debug.MemoryInfo()
                        Debug.getMemoryInfo(memory)
                        processPssKiB = memory.totalPss
                    }
                } catch (error: RuntimeException) {
                    processPssKiB = 0
                    android.util.Log.w(STATUS_TAG, "Could not sample game process memory", error)
                } finally {
                    memorySamplePending = false
                }
            }
        }
        return processPssKiB
    }

    @Volatile private var activityReference: WeakReference<Activity>? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gameStateLock = Any()
    private val gameStateFlags = GameStateFlags()
    private var lastAppliedLoading: Boolean? = null
    private var lastAppliedMode: Int? = null

    @Volatile private var performanceProfile = "balanced"
    @Volatile private var thermalProfile = "balanced"
    @Volatile private var adpfEnabled = true

    fun setPerformanceProfile(profile: String) {
        val normalized = profile.ifBlank { "balanced" }
        performanceProfile = normalized
        thermalProfile = normalized
    }

    fun setThermalProfile(profile: String) {
        thermalProfile = profile.ifBlank { "balanced" }
    }

    fun setAdpfEnabled(enabled: Boolean) {
        adpfEnabled = enabled
    }

    private val thermalLock = Any()
    private val thermalExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "tMLPocketThermal").apply { isDaemon = true }
    }
    private var thermalPollFuture: ScheduledFuture<*>? = null
    private var thermalPollingActive = false
    private var lastThermalPollElapsedMs = 0L
    private var lastThermalPressure = THERMAL_PRESSURE_NORMAL
    private val thermalPollRunnable = Runnable {
        val active = synchronized(thermalLock) { thermalPollingActive }
        if (!active) return@Runnable
        val activity = currentActivity() ?: return@Runnable
        pollThermalState(activity)
    }

    private val javaHintLock = Any()
    private var javaHintSession: Any? = null
    private var javaHintTid = 0
    private var javaHintTargetNanos = 0L
    private var javaHintUnavailable = false

    @JvmStatic
    fun attach(activity: Activity) {
        activityReference = WeakReference(activity)
        synchronized(gameStateLock) {
            gameStateFlags.reset()
            lastAppliedLoading = null
            lastAppliedMode = null
        }
        synchronized(thermalLock) {
            thermalPollingActive = false
            lastThermalPollElapsedMs = 0L
            lastThermalPressure = THERMAL_PRESSURE_NORMAL
        }
        synchronized(javaHintLock) {
            javaHintUnavailable = false
        }
        NativeCoreClr.nativeRegisterBridgeActivity(activity)
    }

    @JvmStatic
    fun detach(activity: Activity) {
        if (activityReference?.get() === activity) {
            stopThermalPolling()
            closeJavaHintSession()
            synchronized(gameStateLock) {
                gameStateFlags.reset()
                lastAppliedLoading = null
                lastAppliedMode = null
            }
            activityReference = null
            NativeCoreClr.nativeClearBridgeActivity()
        }
    }

    fun onActivityResumed(activity: Activity) {
        if (activityReference?.get() !== activity) return
        NativeCoreClr.nativeSetAdpfPaused(false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        synchronized(thermalLock) {
            thermalPollingActive = true
            val now = SystemClock.elapsedRealtime()
            val elapsed = if (lastThermalPollElapsedMs == 0L) THERMAL_POLL_INTERVAL_MS else now - lastThermalPollElapsedMs
            val delayMs = (THERMAL_POLL_INTERVAL_MS - elapsed).coerceAtLeast(0L)
            thermalPollFuture?.cancel(false)
            thermalPollFuture = thermalExecutor.scheduleWithFixedDelay(
                thermalPollRunnable,
                delayMs,
                THERMAL_POLL_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    fun onActivityPaused(activity: Activity) {
        if (activityReference?.get() !== activity) return
        NativeCoreClr.nativeSetAdpfPaused(true)
        stopThermalPolling()
    }

    fun setStartupLoading(loading: Boolean) {
        val activity = currentActivity()
        synchronized(gameStateLock) {
            gameStateFlags.startupLoading = loading
            if (activity != null) applyGameStateLocked(activity)
        }
    }

    @JvmStatic
    fun setGameState(isLoading: Int, mode: Int): Int {
        val activity = currentActivity() ?: return -1
        synchronized(gameStateLock) {
            val notifyModLoading = gameStateFlags.applySetGameState(isLoading, mode)
            if (notifyModLoading) {
                (activity as? GameHostActivity)?.setModLoading(gameStateFlags.modLoading)
            }
            applyGameStateLocked(activity)
        }
        return 0
    }

    @JvmStatic
    fun reportJavaHintWorkDuration(tid: Int, targetDurationNanos: Long, actualDurationNanos: Long): Int {
        if (!adpfEnabled) return 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return -1
        if (tid <= 0 || targetDurationNanos <= 0L || actualDurationNanos <= 0L) return 0
        synchronized(javaHintLock) {
            if (javaHintUnavailable) return -1
            val activity = currentActivity() ?: return -1
            return runCatching {
                var session = javaHintSession as? PerformanceHintManager.Session
                if (session == null || javaHintTid != tid) {
                    session?.close()
                    javaHintSession = null
                    val manager = activity.getSystemService(PerformanceHintManager::class.java)
                    session = manager?.createHintSession(intArrayOf(tid), targetDurationNanos)
                    if (session == null) {
                        javaHintUnavailable = true
                        return@runCatching -1
                    }
                    javaHintSession = session
                    javaHintTid = tid
                    javaHintTargetNanos = targetDurationNanos
                    Log.i(ADPF_TAG, "Java PerformanceHintManager session created (tid=$tid, targetNs=$targetDurationNanos)")
                } else if (javaHintTargetNanos != targetDurationNanos) {
                    session.updateTargetWorkDuration(targetDurationNanos)
                    Log.i(ADPF_TAG, "Java PerformanceHintManager target updated ($javaHintTargetNanos -> $targetDurationNanos ns)")
                    javaHintTargetNanos = targetDurationNanos
                }
                session.reportActualWorkDuration(actualDurationNanos)
                0
            }.getOrElse { failure ->
                Log.w(ADPF_TAG, "Java PerformanceHintManager failed; disabling fallback", failure)
                closeJavaHintSessionLocked()
                javaHintUnavailable = true
                -1
            }
        }
    }

    internal fun classifyThermalPressure(
        headroom: Float,
        thermalStatus: Int,
        profile: String = thermalProfile,
    ): Int {
        if (profile == "ultra") {
            return if (thermalStatus >= PowerManager.THERMAL_STATUS_EMERGENCY) {
                THERMAL_PRESSURE_THROTTLING
            } else {
                THERMAL_PRESSURE_NORMAL
            }
        }
        if (profile == "max") {
            return when {
                thermalStatus >= PowerManager.THERMAL_STATUS_EMERGENCY -> THERMAL_PRESSURE_THROTTLING
                thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> THERMAL_PRESSURE_WARM
                else -> THERMAL_PRESSURE_NORMAL
            }
        }
        val warmHeadroom = when (profile) {
            "power-saving" -> 0.60f
            "high" -> 0.85f
            else -> 0.75f
        }
        val throttleHeadroom = when (profile) {
            "power-saving" -> 0.78f
            "high" -> 0.95f
            else -> 0.90f
        }
        val headroomLevel =
            if (headroom.isFinite() && headroom >= 0f) {
                when {
                    headroom >= throttleHeadroom -> THERMAL_PRESSURE_THROTTLING
                    headroom >= warmHeadroom -> THERMAL_PRESSURE_WARM
                    else -> THERMAL_PRESSURE_NORMAL
                }
            } else {
                THERMAL_PRESSURE_NORMAL
            }
        val warmStatus = when (profile) {
            "power-saving" -> PowerManager.THERMAL_STATUS_LIGHT
            "high" -> PowerManager.THERMAL_STATUS_SEVERE
            else -> PowerManager.THERMAL_STATUS_MODERATE
        }
        val throttleStatus = when (profile) {
            "power-saving" -> PowerManager.THERMAL_STATUS_MODERATE
            "high" -> PowerManager.THERMAL_STATUS_CRITICAL
            else -> PowerManager.THERMAL_STATUS_SEVERE
        }
        val statusLevel =
            when {
                thermalStatus >= throttleStatus -> THERMAL_PRESSURE_THROTTLING
                thermalStatus >= warmStatus -> THERMAL_PRESSURE_WARM
                else -> THERMAL_PRESSURE_NORMAL
            }
        return maxOf(headroomLevel, statusLevel)
    }

    private fun applyGameStateLocked(activity: Activity) {
        if (!adpfEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val loading = gameStateFlags.isLoading
        val platformMode =
            when (gameStateFlags.effectiveGameMode) {
                GAME_STATE_NONE -> GameState.MODE_NONE
                GAME_STATE_GAMEPLAY_UNINTERRUPTIBLE -> GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE
                GAME_STATE_CONTENT -> GameState.MODE_CONTENT
                else -> GameState.MODE_GAMEPLAY_INTERRUPTIBLE
            }
        if (lastAppliedLoading == loading && lastAppliedMode == platformMode) return
        val gameManager = activity.getSystemService(GameManager::class.java) ?: return
        runCatching {
            gameManager.setGameState(GameState(loading, platformMode))
            lastAppliedLoading = loading
            lastAppliedMode = platformMode
            Log.i(ADPF_TAG, "GameManager.setGameState(isLoading=$loading, mode=$platformMode)")
        }.onFailure { failure ->
            Log.w(ADPF_TAG, "GameManager.setGameState failed", failure)
        }
    }

    private fun pollThermalState(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val now = SystemClock.elapsedRealtime()
        synchronized(thermalLock) {
            if (lastThermalPollElapsedMs != 0L && now - lastThermalPollElapsedMs < THERMAL_POLL_INTERVAL_MS) {
                return
            }
            lastThermalPollElapsedMs = now
        }
        val powerManager = activity.getSystemService(PowerManager::class.java) ?: return
        val status = runCatching { powerManager.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        val headroom =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { powerManager.getThermalHeadroom(THERMAL_FORECAST_SECONDS) }.getOrDefault(Float.NaN)
            } else {
                Float.NaN
            }
        val pressure = classifyThermalPressure(headroom, status)
        NativeCoreClr.nativeUpdateThermalState(pressure, headroom)
        app.com.tmlpocket.feature.renderers.TurnipDriver.onThermalPressure(pressure)
        val previous = synchronized(thermalLock) {
            val prev = lastThermalPressure
            lastThermalPressure = pressure
            prev
        }
        if (previous != pressure) {
            val formattedHeadroom = if (headroom.isFinite()) "%.2f".format(headroom) else "NaN"
            Log.i(ADPF_TAG, "Thermal pressure changed: $previous -> $pressure (headroom=$formattedHeadroom, status=$status)")
        }
    }

    private fun stopThermalPolling() {
        synchronized(thermalLock) {
            thermalPollingActive = false
            thermalPollFuture?.cancel(false)
            thermalPollFuture = null
        }
    }

    private fun closeJavaHintSession() {
        synchronized(javaHintLock) {
            closeJavaHintSessionLocked()
        }
    }

    private fun closeJavaHintSessionLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { (javaHintSession as? PerformanceHintManager.Session)?.close() }
        }
        javaHintSession = null
        javaHintTid = 0
        javaHintTargetNanos = 0L
    }

    @JvmStatic
    fun showToast(message: String, longDuration: Int): Int {
        val activity = currentActivity() as? GameHostActivity ?: return -1
        activity.runOnUiThread { activity.showNotice(message, longDuration != 0) }
        return 0
    }

    @JvmStatic
    fun setDiscordPresence(details: String, state: String, resetTimestamp: Int): Int {
        DiscordPresence.updateLive(details, state, resetTimestamp != 0)
        return 0
    }

    private const val RENDERER_READY_TITLE = "__renderer_ready__"
    private const val MOD_LOAD_TITLE = "__modload__"

    @JvmStatic
    fun setStartupStatus(title: String, detail: String, progressPercent: Int): Int {
        val activity = currentActivity()
        if (activity == null) {
            android.util.Log.e(STATUS_TAG, "setStartupStatus ignored: no activity")
            return -1
        }
        if (title == RENDERER_READY_TITLE) {
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                (activity as? GameHostActivity)?.markRendererFirstFrame()
            }
            return 0
        }
        if (title == MOD_LOAD_TITLE) {
            val snapshot = app.com.tmlpocket.feature.launcher.ui.ModLoadSnapshot.fromJson(detail, progressPercent)
            if (snapshot == null) return 0
            if (snapshot.active) {
                (activity as? GameHostActivity)?.recordStartupStatus(snapshot.readableDetail())
            } else {
                val gameActivity = activity as? GameHostActivity
                if (!snapshot.error) {
                    gameActivity?.recordStartupStatus(app.com.tmlpocket.feature.game.GameCrashReports.STAGE_RUNNING)
                }
                gameActivity?.flushStartupStatus()
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                (activity as? GameHostActivity)?.updateModLoadState(snapshot)
            }
            return 0
        }
        android.util.Log.i(STATUS_TAG, "setStartupStatus title=$title progress=$progressPercent")
        (activity as? GameHostActivity)?.recordStartupStatus(detail)
        activity.runOnUiThread {
            if (
                activity.isFinishing ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 &&
                        activity.isDestroyed)
            ) {
                return@runOnUiThread
            }
            val gameActivity = activity as? GameHostActivity
            if (gameActivity == null) {
                android.util.Log.e(
                    STATUS_TAG,
                    "setStartupStatus ignored: activity is ${activity.javaClass.name}",
                )
            } else {
                gameActivity.updateStartupStatus(detail, progressPercent)
            }
        }
        return 0
    }

    @JvmStatic
    fun hideStartupStatus(): Int {
        val activity = currentActivity()
        if (activity == null) {
            android.util.Log.e(STATUS_TAG, "hideStartupStatus ignored: no activity")
            return -1
        }
        android.util.Log.i(STATUS_TAG, "hideStartupStatus")
        activity.runOnUiThread {
            if (
                activity.isFinishing ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 &&
                        activity.isDestroyed)
            ) {
                return@runOnUiThread
            }
            (activity as? GameHostActivity)?.hideStartupStatus()
        }
        return 0
    }

    @JvmStatic
    fun notifyUserExit(): Int {
        val activity = currentActivity() as? GameHostActivity
        if (activity == null) {
            android.util.Log.w(STATUS_TAG, "notifyUserExit ignored: no GameActivity")
            return -1
        }
        android.util.Log.i(STATUS_TAG, "notifyUserExit")
        // Write the marker synchronously on the calling game thread before native teardown runs.
        activity.recordUserExit()
        return 0
    }

    private fun readPrimaryClipboardText(activity: Activity): String? = runCatching {
        if (activity.isFinishing || activity.isDestroyed) return null
        val manager =
            activity.getSystemService(Context.CLIPBOARD_SERVICE)
                as? android.content.ClipboardManager ?: return null
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        clip.getItemAt(0)?.coerceToText(activity)?.toString()
    }.onFailure { failure ->
        Log.w("tMLPocketBridge", "Failed to read clipboard text", failure)
    }.getOrNull()

    @JvmStatic
    fun getClipboardText(): String? {
        val activity = currentActivity() ?: return null
        val mainLooper = Looper.getMainLooper() ?: return null
        return runOnDispatcherBlocking(
            isOnDispatcher = Looper.myLooper() == mainLooper,
            post = { runnable -> Handler(mainLooper).post(runnable) },
        ) {
            readPrimaryClipboardText(activity)
        }
    }

    @JvmStatic
    fun setClipboardText(text: String): Int {
        val activity = currentActivity() ?: return -1
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            runCatching {
                val manager =
                    activity.getSystemService(Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager ?: return@runOnUiThread
                manager.setPrimaryClip(ClipData.newPlainText(null, text))
            }.onFailure { failure ->
                Log.w("tMLPocketBridge", "Failed to write clipboard text", failure)
            }
        }
        return 0
    }

    @JvmStatic
    fun openWorkshop(): Int {
        val activity = currentActivity() as? GameHostActivity ?: return -1
        activity.runOnUiThread {
            val intent = Intent(activity, app.com.tmlpocket.feature.launcher.ui.MainActivity::class.java)
                .setAction("app.com.tmlpocket.WORKSHOP")
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            activity.startActivity(intent)
        }
        return 0
    }

    @JvmStatic
    fun openUrl(url: String): Int {
        val activity = currentActivity() ?: return -1
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return -1
        val uri = try {
            Uri.parse(trimmed)
        } catch (_: Exception) {
            return -1
        }
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) {
            return -1
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            try {
                activity.startActivity(intent)
            } catch (failure: Exception) {
                Log.w("tMLPocketBridge", "Failed to open URL", failure)
            }
        }
        return 0
    }

    @JvmStatic
    fun setOrientation(landscape: Int): Int {
        val activity = currentActivity() ?: return -1
        activity.runOnUiThread {
            activity.requestedOrientation =
                if (landscape != 0) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
        }
        return 0
    }

    @JvmStatic
    fun getDisplaySize(): Long {
        val activity = currentActivity() ?: return 0L
        val (width, height) =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = activity.windowManager.currentWindowMetrics.bounds
                bounds.width() to bounds.height()
            } else {
                val metrics = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay.getRealMetrics(metrics)
                metrics.widthPixels to metrics.heightPixels
            }
        val (effectiveWidth, effectiveHeight) =
            (activity as? GameHostActivity)?.activeSurfaceDisplaySize(width, height) ?: (width to height)
        return (effectiveWidth.toLong() shl 32) or (effectiveHeight.toLong() and 0xffffffffL)
    }

    @JvmStatic
    fun setRenderAspect(width: Int, height: Int): Int {
        val game = currentActivity() as? GameHostActivity ?: return 0
        game.runOnUiThread { game.updateSurfaceAspect(width, height) }
        return 0
    }

    @JvmStatic
    fun setFullscreen(fullscreen: Int): Int {
        val activity = currentActivity() ?: return -1
        activity.runOnUiThread {
            val gameActivity = activity as? GameHostActivity ?: return@runOnUiThread
            // Desktop windowed preferences must not expose Android system bars over the game.
            gameActivity.enterImmersiveMode()
        }
        return 0
    }

    @JvmStatic fun openControlName(options: String, id: Int): Int {
        val game = currentActivity() as? GameHostActivity ?: return -1
        val data = org.json.JSONObject(options)
        game.runOnUiThread { game.openControlName(id, data) }
        return 0
    }

    @JvmStatic fun closeControlName(id: Int): Int {
        val game = currentActivity() as? GameHostActivity ?: return -1
        game.runOnUiThread { game.inlineName.close(id) }
        return 0
    }

    @JvmStatic
    fun setImeVisible(visible: Int): Int {
        val game = currentActivity() as? GameHostActivity ?: return -1
        // Process game requests, surface taps and system IME visibility on the same thread.
        val queued = mainHandler.post {
            if (currentActivity() === game && !game.isFinishing && !game.isDestroyed) {
                game.requestGameIme(visible)
            }
        }
        return if (queued) 0 else -1
    }

    @JvmStatic
    fun postImeVisibility(visible: Boolean, userDismissal: Boolean, coveredFraction: Float) =
        post(kind = EVENT_IME_VISIBILITY, action = if (userDismissal) 1 else 0, focused = visible, y = coveredFraction)

    @JvmStatic
    fun hasPermission(permission: String): Boolean {
        val activity = currentActivity() ?: return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    @JvmStatic
    fun requestPermission(permission: String, requestCode: Int): Int {
        val activity = currentActivity() ?: return -1
        activity.runOnUiThread {
            if (
                Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                    activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            ) {
                postPermission(requestCode, true)
            } else {
                activity.requestPermissions(arrayOf(permission), requestCode)
            }
        }
        return 0
    }

    @JvmStatic
    fun openControlProperties(token: String): Int {
        val activity = currentActivity() as? GameHostActivity ?: return 0
        if (activity.isFinishing || activity.isDestroyed) return 0
        activity.runOnUiThread { activity.openControlProperties(token) }
        return 1
    }

    @JvmStatic
    fun showTextPrompt(title: String, password: Int, requestCode: Int): Int {
        val activity = currentActivity() as? GameHostActivity ?: return -1
        activity.runOnUiThread {
            activity.showTextPrompt(title, password != 0) { text -> postTextResult(requestCode, text) }
        }
        return 0
    }

    @JvmStatic fun postLifecycle(paused: Boolean) = post(kind = EVENT_LIFECYCLE, paused = paused)

    private const val BG_SAVE_TAG = "tMLPocketBgSave"

    @JvmStatic
    fun requestBackgroundSave(timeoutMs: Long = 100L): Boolean {
        val startedAt = SystemClock.uptimeMillis()
        NativeCoreClr.nativeRequestBackgroundSave()
        val deadline = startedAt + timeoutMs
        while (!NativeCoreClr.nativeBackgroundSaveStarted()) {
            if (SystemClock.uptimeMillis() >= deadline) {
                NativeCoreClr.nativeCancelBackgroundSaveRequest()
                Log.w(BG_SAVE_TAG, "Timed out after ${timeoutMs}ms waiting for managed background save handshake")
                return false
            }
            SystemClock.sleep(2L)
        }
        Log.i(BG_SAVE_TAG, "Managed background save accepted in ${SystemClock.uptimeMillis() - startedAt}ms")
        return true
    }

    @JvmStatic fun postFocus(focused: Boolean) = post(kind = EVENT_FOCUS, focused = focused)

    fun postBack() = post(EVENT_BACK)

    fun postKeyboardRequest() = post(EVENT_KEYBOARD_REQUEST)

    fun postBack() = post(EVENT_BACK)

    @JvmStatic
    fun postKey(event: KeyEvent) =
        post(
            kind = EVENT_KEY,
            keyCode = event.keyCode,
            pressed = event.action == KeyEvent.ACTION_DOWN,
            action = event.action,
        )

    @JvmStatic
    fun postPermission(requestCode: Int, granted: Boolean) =
        post(kind = EVENT_PERMISSION, requestCode = requestCode, granted = granted)

    @JvmStatic
    fun postLauncherAction(action: Int) = post(kind = EVENT_LAUNCHER_ACTION, action = action)

    private fun postTextResult(requestCode: Int, text: String?) =
        post(kind = EVENT_TEXT, text = text, requestCode = requestCode)

    private fun post(
        kind: Int,
        text: String? = null,
        keyCode: Int = 0,
        pressed: Boolean = false,
        pointerId: Int = 0,
        x: Float = 0f,
        y: Float = 0f,
        action: Int = 0,
        focused: Boolean = false,
        paused: Boolean = false,
        requestCode: Int = 0,
        granted: Boolean = false,
    ) {
        NativeCoreClr.nativePostAndroidEvent(
            kind,
            SystemClock.elapsedRealtimeNanos(),
            text,
            keyCode,
            pressed,
            pointerId,
            x,
            y,
            action,
            focused,
            paused,
            requestCode,
            granted,
        )
    }

    private fun currentActivity(): Activity? = activityReference?.get()
}
