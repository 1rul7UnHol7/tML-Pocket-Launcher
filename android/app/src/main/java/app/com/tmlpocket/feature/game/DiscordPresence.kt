package app.com.tmlpocket.feature.game

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.feature.installation.platform.GameStorage
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.mods.LegacyTouchMod
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray

/**
 * Optional local Android Discord Rich Presence via Discord's Social SDK AAR.
 * Compiles and runs cleanly as a no-op when `discord_partner_sdk.aar` or `discord.appId` is absent.
 */
object DiscordPresence {
    private const val TAG = "tMLPocketDiscord"
    private const val APP_NAME = "tML Pocket Launcher"
    private const val CALLBACK_INTERVAL_MS = 500L
    private const val LIVE_UPDATE_MIN_INTERVAL_MS = 4000L
    private const val HIDE_GRACE_MS = 30_000L
    private const val INITIAL_RETRY_MS = 1000L
    private const val MAX_RETRY_MS = 15_000L
    private const val MAX_RETRIES = 6
    private const val NAMED_MODS = 2
    private const val MAX_NAME_LENGTH = 40
    private const val MAX_FIELD_LENGTH = 128
    private const val FLUSH_ROUNDS = 5
    private const val FLUSH_STEP_MS = 50L
    private const val FLUSH_TIMEOUT_MS = 800L

    private val lifecycleLock = Any()
    private var thread: HandlerThread? = null
    @Volatile private var handler: Handler? = null
    private var stopping = false

    // Worker-thread-only state (accessed strictly on the active `handler` looper).
    private var nativeStarted = false
    private var callbacksRunning = false
    private var callbackRunnable: Runnable? = null
    private var defaultDetails = ""
    private var defaultState = ""
    private var details = ""
    private var state = ""
    private var startedAt = 0L
    private var lastLiveUpdateElapsedMs = 0L
    private var pendingDetails: String? = null
    private var pendingState: String? = null
    private var pendingLiveRunnable: Runnable? = null
    private var pendingHideRunnable: Runnable? = null
    private var pendingRetryRunnable: Runnable? = null
    private var retryAttempt = 0
    private var hidden = false
    private var clearedWhileHidden = false

    fun start(activity: Activity, tmlVersion: String?) {
        if (BuildConfig.DISCORD_APP_ID == 0L) return
        val appContext = activity.applicationContext
        val activityRef = WeakReference(activity)
        val versionLabel = tmlVersion?.trim().orEmpty()
        val initialDetails = if (versionLabel.isNotEmpty()) "tModLoader $versionLabel" else "tModLoader"

        val h = synchronized(lifecycleLock) {
            if (handler != null || stopping) return
            if (!LauncherSettings(activity).read().optBoolean("discordPresence", true)) return
            val worker = HandlerThread("tMLPocketDiscord").also { it.start() }
            val created = Handler(worker.looper)
            thread = worker
            handler = created
            created
        }

        h.post {
            if (handler !== h) return@post
            nativeStarted = false
            callbacksRunning = false
            callbackRunnable = null
            defaultDetails = initialDetails
            defaultState = formatModsLine(readEnabledMods(appContext))
            details = defaultDetails
            state = defaultState
            startedAt = System.currentTimeMillis()
            lastLiveUpdateElapsedMs = 0L
            pendingDetails = null
            pendingState = null
            pendingLiveRunnable = null
            pendingHideRunnable = null
            pendingRetryRunnable = null
            retryAttempt = 0
            hidden = false
            clearedWhileHidden = false

            // Load the ~8.35 MiB Social SDK native library off the main UI thread.
            val initClass = runCatching {
                Class.forName("com.discord.socialsdk.DiscordSocialSdkInit")
            }.getOrNull() ?: run {
                Log.i(TAG, "Discord Social SDK AAR is not bundled in this build")
                stop()
                return@post
            }

            Handler(Looper.getMainLooper()).post {
                val act = activityRef.get()
                if (handler !== h || act == null || act.isFinishing || act.isDestroyed) return@post
                val linked = runCatching {
                    initClass.getMethod("setEngineActivity", Activity::class.java).invoke(null, act)
                }
                if (linked.isFailure) {
                    Log.w(TAG, "Discord Social SDK init failed", linked.exceptionOrNull())
                    stop()
                    return@post
                }
                h.post {
                    if (handler !== h) return@post
                    if (!nativeStart(BuildConfig.DISCORD_APP_ID)) {
                        stop()
                        return@post
                    }
                    nativeStarted = true
                    if (!hidden) {
                        pushCurrentPresence(h)
                        startCallbacks(h)
                    }
                }
            }
        }
    }

    fun show() {
        val h = handler ?: return
        h.post {
            if (handler !== h) return@post
            pendingHideRunnable?.let { h.removeCallbacks(it) }
            pendingHideRunnable = null
            val wasCleared = clearedWhileHidden
            val hadFailedAttempt = retryAttempt > 0
            hidden = false
            clearedWhileHidden = false
            if (!nativeStarted) return@post
            startCallbacks(h)
            if (wasCleared || hadFailedAttempt) {
                retryAttempt = 0
                pushCurrentPresence(h)
            }
        }
    }

    fun hide() {
        val h = handler ?: return
        h.post {
            if (handler !== h || hidden) return@post
            hidden = true
            cancelRetry(h)
            if (!nativeStarted) return@post
            // Delay clearing presence so brief app switches (e.g. opening Discord) don't wipe status.
            if (pendingHideRunnable == null) {
                val clearTask = Runnable {
                    if (handler !== h || !hidden) return@Runnable
                    pendingHideRunnable = null
                    if (!nativeStarted) return@Runnable
                    clearedWhileHidden = true
                    nativeClear()
                    repeat(2) {
                        nativeRunCallbacks()
                        SystemClock.sleep(FLUSH_STEP_MS)
                    }
                    stopCallbacks(h)
                }
                pendingHideRunnable = clearTask
                h.postDelayed(clearTask, HIDE_GRACE_MS)
            }
        }
    }

    /** Updates live gameplay details/state from MobileLauncher.Gameplay (throttled & coalesced on worker thread). */
    fun updateLive(liveDetails: String, liveState: String, resetTimestamp: Boolean = false) {
        val h = handler ?: return
        val cleanDetails = liveDetails.trim().take(MAX_FIELD_LENGTH)
        val cleanState = liveState.trim().take(MAX_FIELD_LENGTH)
        h.post {
            if (handler !== h) return@post
            val nextDetails = cleanDetails.ifEmpty { defaultDetails }
            val nextState = cleanState.ifEmpty { defaultState }
            if (!resetTimestamp && pendingLiveRunnable == null && nextDetails == details && nextState == state) return@post
            val now = SystemClock.elapsedRealtime()
            val remainingMs = if (lastLiveUpdateElapsedMs == 0L) 0L
            else LIVE_UPDATE_MIN_INTERVAL_MS - (now - lastLiveUpdateElapsedMs)
            if (!resetTimestamp && remainingMs > 0L) {
                pendingDetails = nextDetails
                pendingState = nextState
                if (pendingLiveRunnable == null) {
                    val flush = Runnable {
                        if (handler !== h) return@Runnable
                        pendingLiveRunnable = null
                        val flushedDetails = pendingDetails ?: return@Runnable
                        val flushedState = pendingState ?: return@Runnable
                        pendingDetails = null
                        pendingState = null
                        applyLiveUpdate(h, flushedDetails, flushedState, false, SystemClock.elapsedRealtime())
                    }
                    pendingLiveRunnable = flush
                    h.postDelayed(flush, remainingMs)
                }
                return@post
            }
            pendingLiveRunnable?.let { h.removeCallbacks(it) }
            pendingLiveRunnable = null
            pendingDetails = null
            pendingState = null
            applyLiveUpdate(h, nextDetails, nextState, resetTimestamp, now)
        }
    }

    private fun applyLiveUpdate(h: Handler, nextDetails: String, nextState: String, resetTimestamp: Boolean, now: Long) {
        if (!resetTimestamp && nextDetails == details && nextState == state) return
        details = nextDetails
        state = nextState
        if (resetTimestamp) startedAt = System.currentTimeMillis()
        lastLiveUpdateElapsedMs = now
        retryAttempt = 0
        cancelRetry(h)
        if (nativeStarted && !hidden) {
            pushCurrentPresence(h)
        }
    }

    private fun pushCurrentPresence(h: Handler) {
        cancelRetry(h)
        nativeUpdate(
            APP_NAME,
            details,
            state,
            BuildConfig.DISCORD_LARGE_IMAGE,
            APP_NAME,
            startedAt,
        )
    }

    private fun startCallbacks(h: Handler) {
        if (callbacksRunning || !nativeStarted) return
        callbacksRunning = true
        val tick = object : Runnable {
            override fun run() {
                if (handler !== h || !callbacksRunning || !nativeStarted) return
                nativeRunCallbacks()
                when (nativeConsumeUpdateResult()) {
                    1 -> {
                        retryAttempt = 0
                        cancelRetry(h)
                    }
                    -1 -> if (!hidden && retryAttempt < MAX_RETRIES && pendingRetryRunnable == null) {
                        val delayMs = (INITIAL_RETRY_MS shl retryAttempt.coerceAtMost(4)).coerceAtMost(MAX_RETRY_MS)
                        retryAttempt++
                        val retry = Runnable {
                            if (handler !== h) return@Runnable
                            pendingRetryRunnable = null
                            if (nativeStarted && !hidden) pushCurrentPresence(h)
                        }
                        pendingRetryRunnable = retry
                        h.postDelayed(retry, delayMs)
                    }
                }
                if (handler === h && callbacksRunning) h.postDelayed(this, CALLBACK_INTERVAL_MS)
            }
        }
        callbackRunnable = tick
        h.post(tick)
    }

    private fun stopCallbacks(h: Handler) {
        callbacksRunning = false
        callbackRunnable?.let { h.removeCallbacks(it) }
        callbackRunnable = null
    }

    private fun cancelRetry(h: Handler) {
        pendingRetryRunnable?.let { h.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    fun stop(then: () -> Unit = {}) {
        val (h, worker) = synchronized(lifecycleLock) {
            val current = handler ?: return then()
            val currentThread = thread
            handler = null
            thread = null
            stopping = true
            current to currentThread
        }
        h.removeCallbacksAndMessages(null)
        val main = Handler(Looper.getMainLooper())
        val done = AtomicBoolean(false)
        val finish = Runnable { if (done.compareAndSet(false, true)) then() }
        val posted = h.post {
            try {
                callbacksRunning = false
                callbackRunnable = null
                pendingLiveRunnable = null
                pendingHideRunnable = null
                pendingRetryRunnable = null
                pendingDetails = null
                pendingState = null
                if (nativeStarted) {
                    nativeClear()
                    repeat(FLUSH_ROUNDS) {
                        nativeRunCallbacks()
                        SystemClock.sleep(FLUSH_STEP_MS)
                    }
                    nativeStop()
                    nativeStarted = false
                }
            } finally {
                synchronized(lifecycleLock) { stopping = false }
                main.post(finish)
            }
        }
        if (!posted) {
            synchronized(lifecycleLock) { stopping = false }
            main.post(finish)
        } else {
            main.postDelayed(finish, FLUSH_TIMEOUT_MS)
        }
        worker?.quitSafely()
    }

    private fun readEnabledMods(context: Context): List<String> = runCatching {
        val enabledFile = File(GameStorage(context).userData(), "Mods/enabled.json")
        if (!enabledFile.isFile) return@runCatching emptyList()
        val array = JSONArray(enabledFile.readText())
        buildList {
            for (index in 0 until array.length()) {
                val name = array.optString(index).trim()
                if (name.isNotEmpty() && name != LegacyTouchMod.ID) add(name)
            }
        }
    }.getOrDefault(emptyList())

    internal fun formatModsLine(modNames: List<String>): String {
        val shown = modNames.take(NAMED_MODS).map(::shorten)
        val rest = modNames.size - shown.size
        return when {
            shown.isEmpty() -> "No mods"
            rest > 0 -> "${shown.joinToString(", ")} and +$rest more"
            else -> shown.joinToString(" and ")
        }
    }

    private fun shorten(name: String): String =
        if (name.length <= MAX_NAME_LENGTH) name else name.take(MAX_NAME_LENGTH - 1).trimEnd() + "…"

    private external fun nativeStart(applicationId: Long): Boolean
    private external fun nativeUpdate(
        name: String,
        details: String,
        state: String,
        largeImage: String,
        largeText: String,
        startMs: Long,
    )
    private external fun nativeClear()
    private external fun nativeRunCallbacks()
    private external fun nativeConsumeUpdateResult(): Int
    private external fun nativeStop()
}
