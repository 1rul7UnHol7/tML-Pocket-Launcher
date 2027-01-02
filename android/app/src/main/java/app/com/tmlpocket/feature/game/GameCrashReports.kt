package app.com.tmlpocket.feature.game

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.Intent
import android.content.Context
import android.net.Uri
import app.com.tmlpocket.feature.installation.platform.GameStorage
import app.com.tmlpocket.core.config.EngineEffectsConfig
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.core.runtime.GameRuntime
import app.com.tmlpocket.feature.patches.PatchRepository
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.UUID
import org.json.JSONObject

/** The launcher reads this journal after :game dies; no fatal-signal handler is replaced. */
internal object GameCrashReports {
    private const val TAG = "tMLPocketLauncher"
    internal const val STAGE_RUNNING = "Game running"
    private const val LIMIT = 512 * 1024

    internal fun rendererSupportsAstc(renderer: String): Boolean {
        val isAngle = renderer == "angle" || renderer.endsWith(":angle")
        return renderer == "native" || isAngle || renderer == "vulkan"
    }
    private const val LOGCAT_FLUSH_BYTES = 4096
    private const val LOGCAT_FLUSH_INTERVAL_MS = 1000L
    private const val LOGCAT_POSTMORTEM_STALE_MS = 5_000L
    private const val LOGCAT_POSTMORTEM_LINES = 4000
    private val SESSION_REGEX = Regex("[a-f0-9-]{36}")
    private var capture: java.lang.Process? = null
    private var capturedSession: String? = null

    data class Report(val session: String, val text: String)

    private fun root(context: Context) = File(context.filesDir, "userdata/Logs/game-crashes")
    private fun directory(context: Context, session: String): File {
        require(session.matches(SESSION_REGEX))
        return File(root(context), session)
    }

    private val writeLock = Any()
    @Volatile private var stages: StartupStageJournal? = null

    private fun write(file: File, text: String) = synchronized(writeLock) {
        file.parentFile?.mkdirs()
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (failure: Throwable) {
            atomic.failWrite(stream)
            throw failure
        }
    }

    private fun read(file: File): String = runCatching {
        AtomicFile(file).openRead().bufferedReader().use { it.readText() }
    }.getOrDefault("")

    internal fun readSession(folder: File): JSONObject =
        CrashDiagnostics.metadata(read(File(folder, "session.json")))

    // Owned by the launcher process. The game reads its immutable session metadata instead.
    private fun diagnosticsState(context: Context) =
        context.getSharedPreferences("render-diagnostics", Context.MODE_PRIVATE)

    fun armed(context: Context) = diagnosticsState(context).getBoolean("armed", false)
    fun latestDiagnostics(context: Context) = diagnosticsState(context).getString("latest", null)

    fun arm(context: Context, enabled: Boolean) {
        check(diagnosticsState(context).edit().putBoolean("armed", enabled).commit())
    }

    fun begin(context: Context, version: String, renderer: String): String {
        stopCapture()
        val session = UUID.randomUUID().toString()
        val folder = directory(context, session).apply { mkdirs() }
        val sessionJson = JSONObject()
            .put("started", System.currentTimeMillis()).put("version", version)
            .put("launcher", "${app.com.tmlpocket.BuildConfig.VERSION_NAME} (${app.com.tmlpocket.BuildConfig.VERSION_CODE})")
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            .put("renderer", renderer)
        runCatching {
            val memInfo = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memInfo)
            val totalRamMiB = memInfo.totalMem.coerceAtLeast(0L) / (1024L * 1024L)
            val availRamMiB = memInfo.availMem.coerceAtLeast(0L) / (1024L * 1024L)
            val soc = EngineEffectsConfig.currentSocName()
            val gpu = EngineEffectsConfig.readCachedGpuRenderer(context)
            val cpuCores = Runtime.getRuntime().availableProcessors()
            val is64Bit = Process.is64Bit()
            val recommendedTier = EngineEffectsConfig.recommendTier(soc, gpu, cpuCores, totalRamMiB, is64Bit)
            val prefs = LauncherSettings(context).read()
            val retained = GameSurfacePolicy.retainForLoading(Build.VERSION.SDK_INT, prefs.optBoolean("backgroundModLoading"))
            sessionJson.put("gameSurfacePolicy", if (retained) "retained-child" else "holder")
            val mobilePerfEnabled = "mobile-perf" in PatchRepository(context).enabledBuiltinIds()
            val effects = EngineEffectsConfig.read(GameStorage(context).userData(), recommendedTier)
            val resolution = when {
                prefs.optBoolean("customResolutionEnabled") ->
                    "${prefs.optInt("customResolutionWidth")}x${prefs.optInt("customResolutionHeight")}"
                prefs.optBoolean("fixed1080p") -> "2400x1080"
                else -> "${prefs.optInt("renderResolutionPercent", 100)}%"
            }
            sessionJson.put(
                "specs",
                JSONObject()
                    .put("soc", soc)
                    .put("gpu", gpu)
                    .put("cpuCores", cpuCores)
                    .put("is64Bit", is64Bit)
                    .put("totalRamMiB", totalRamMiB)
                    .put("availableRamMiB", availRamMiB)
                    .put("recommendedEngineTier", recommendedTier),
            )
            sessionJson.put(
                "settings",
                JSONObject()
                    .put("gameCores", prefs.optString("gameCores", "profile"))
                    .put("steadyCores", prefs.optBoolean("steadyCores"))
                    .put("gpuHighClock", prefs.optBoolean("gpuHighClock"))
                    .put("turnipSysmem", prefs.optBoolean("turnipSysmem"))
                    .put("performanceProfile", prefs.optString("performanceProfile", "balanced"))
                    .put("gameFrameRateCap", prefs.optInt("gameFrameRateCap", 60))
                    .put("fna3dSdl", "sdl3")
                    .put("vulkanDriver", prefs.optString("vulkanDriver", "system"))
                    .put("adpfEnabled", prefs.optBoolean("adpfEnabled", true))
                    .put("swappyEnabled", prefs.optBoolean("swappyEnabled", true))
                    .put("fastModLoad", prefs.optBoolean("fastModLoad", false))
                    .put("modLoadFastPath", prefs.optBoolean("modLoadFastPath", true))
                    .put("resolution", resolution)
                    .put("worldUpscaleFilter", prefs.optString("worldUpscaleFilter", "smooth"))
                    .put("shaderLowPrecision", prefs.optBoolean("shaderLowPrecision", false))
                    .put("highRefreshRate", prefs.optBoolean("highRefreshRate", true))
                    .put(
                        "astc",
                        app.com.tmlpocket.core.runtime.GameRuntime.resolveTextureMemorySaving(
                            preferences = prefs,
                            supportsAstc = rendererSupportsAstc(renderer),
                            recommendedTier = recommendedTier,
                            totalRamMiB = totalRamMiB,
                            is64Bit = is64Bit,
                        ).enabled,
                    )
                    .put("managedMemoryMode", prefs.optString("managedMemoryMode", "default"))
                    .put("managedHeapLimitMiB", prefs.optInt("managedHeapLimitMiB", 0))
                    .put("mobilePerfEnabled", mobilePerfEnabled)
                    .put("engineEffectsTier", effects.optString("tier", recommendedTier)),
            )
        }
        val diagnose = armed(context)
        if (diagnose) {
            sessionJson.put("renderDiagnostics", true)
            runCatching {
                val instances = GameStorage(context).instances()
                sessionJson.put("instance", instances.activeId())
                val enabled = File(instances.userData(), "Mods/enabled.json")
                if (enabled.length() <= 1024 * 1024) {
                    sessionJson.put("enabledMods", if (enabled.exists()) org.json.JSONArray(enabled.readText()) else org.json.JSONArray())
                }
            }.onFailure { Log.w(TAG, "Could not snapshot enabled mods", it) }
        }
        write(File(folder, "session.json"), sessionJson.toString())
        write(File(root(context), "current"), session)
        if (diagnose) check(diagnosticsState(context).edit().putBoolean("armed", false).putString("latest", session).commit())
        val pinned = latestDiagnostics(context)
        // Bound retained data. Never touch game worlds, players or other log directories.
        root(context).listFiles()?.filter { it.isDirectory && it.name != session && it.name != pinned }
            ?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.deleteRecursively() }
        startCapture(context, session, folder)
        return session
    }

    private fun startCapture(context: Context, session: String, folder: File) {
        runCatching {
            val command = buildList {
                addAll(listOf("logcat", "-b", "main", "-b", "crash", "-v", "threadtime"))
                // --uid was added in Android 10 (API 29); unprivileged logcat is already scoped to this app's UID.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add("--uid=${context.applicationInfo.uid}")
                addAll(listOf("-T", "1"))
            }
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            capture = process
            capturedSession = session
            Thread({
                try {
                    process.inputStream.bufferedReader().use { input ->
                        var file = File(folder, "logcat.log")
                        var output = file.outputStream().buffered(8192)
                        var size = 0
                        var pendingFlushBytes = 0
                        var lastFlushMs = System.currentTimeMillis()
                        try {
                            input.forEachLine { line ->
                                val bytes = (line.take(16000) + "\n").toByteArray(Charsets.UTF_8)
                                if (size + bytes.size > LIMIT) {
                                    output.flush()
                                    output.close()
                                    val previous = File(folder, "logcat-previous.log")
                                    previous.delete()
                                    check(file.renameTo(previous))
                                    output = file.outputStream().buffered(8192)
                                    size = 0
                                    pendingFlushBytes = 0
                                    lastFlushMs = System.currentTimeMillis()
                                }
                                output.write(bytes)
                                size += bytes.size
                                pendingFlushBytes += bytes.size
                                val now = System.currentTimeMillis()
                                val urgent = line.contains("FATAL") || line.contains(" E ") || line.contains(" F ")
                                if (urgent || pendingFlushBytes >= LOGCAT_FLUSH_BYTES || now - lastFlushMs >= LOGCAT_FLUSH_INTERVAL_MS) {
                                    output.flush()
                                    pendingFlushBytes = 0
                                    lastFlushMs = now
                                }
                            }
                        } finally {
                            runCatching { output.flush() }
                            output.close()
                        }
                    }
                } catch (failure: Exception) {
                    Log.w(TAG, "Game log capture ended: ${failure.javaClass.simpleName}")
                }
            }, "GameLogCapture").apply { isDaemon = true; start() }
        }.onFailure { Log.w(TAG, "Game log capture unavailable", it) }
    }

    internal fun shouldCapturePostMortemLogcat(
        liveCaptureAlive: Boolean,
        logcatLastModifiedMs: Long,
        exitTimestampMs: Long?,
    ): Boolean {
        if (!liveCaptureAlive) return true
        if (exitTimestampMs == null) return false
        return logcatLastModifiedMs <= 0L || (exitTimestampMs - logcatLastModifiedMs) > LOGCAT_POSTMORTEM_STALE_MS
    }

    private fun capturePostMortemLogcat(context: Context, folder: File) {
        val output = File(folder, "logcat-postmortem.log")
        if (output.isFile && output.length() > 0L) return
        runCatching {
            val command = buildList {
                addAll(listOf("logcat", "-d", "-b", "main", "-b", "crash", "-v", "threadtime"))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add("--uid=${context.applicationInfo.uid}")
                addAll(listOf("-t", LOGCAT_POSTMORTEM_LINES.toString()))
            }
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val staging = File(folder, "logcat-postmortem.tmp")
            var written = 0
            val reader = Thread({
                runCatching {
                    process.inputStream.use { input ->
                        staging.outputStream().buffered(8192).use { out ->
                            val buffer = ByteArray(8192)
                            while (written < LIMIT) {
                                val count = input.read(buffer, 0, minOf(buffer.size, LIMIT - written))
                                if (count <= 0) break
                                out.write(buffer, 0, count)
                                written += count
                            }
                        }
                    }
                }
            }, "GameLogPostMortem").apply { isDaemon = true; start() }
            if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
            reader.join(500)
            if (written > 0 && staging.isFile) {
                output.delete()
                if (!staging.renameTo(output)) staging.delete()
            } else {
                staging.delete()
            }
        }.onFailure { Log.w(TAG, "Post-mortem logcat capture unavailable", it) }
    }

    private fun stopCapture() {
        capture?.destroy()
        capture = null
        capturedSession = null
    }

    fun started(context: Context, session: String) {
        val folder = directory(context, session)
        stages?.close()
        val file = File(folder, "stage")
        stages = StartupStageJournal(session) { write(file, it) }
        write(File(folder, "process.json"), JSONObject()
            .put("pid", Process.myPid()).put("started", System.currentTimeMillis()).toString())
        stage(context, session, "Loading SDL, FNA3D and native libraries…")
    }

    fun startGameLog(context: Context, session: String): Boolean {
        val folder = directory(context, session)
        val diagnose = readSession(folder).optBoolean("renderDiagnostics")
        val file = File(folder, "game-process.log")
        if (!app.com.tmlpocket.core.platform.NativeCoreClr.nativeStartGameLog(file.absolutePath, diagnose))
            Log.w(TAG, "Could not open game process log")
        return diagnose
    }

    fun stage(context: Context, session: String, detail: String) {
        runCatching { write(File(directory(context, session), "stage"), detail.take(2000)) }
    }

    fun progress(session: String) = stages?.takeIf { it.session == session }

    fun firstFrame(context: Context, session: String) {
        progress(session)?.flush()
        runCatching { write(File(directory(context, session), "first-frame"), "presented") }
    }

    fun failed(context: Context, session: String, failure: Throwable) {
        progress(session)?.close()
        runCatching {
            write(File(directory(context, session), "exception.log"), failure.stackTraceToString().take(64000))
        }.onFailure { Log.e(TAG, "Could not save game exception", it) }
    }

    fun normalExit(context: Context, session: String) {
        progress(session)?.close()
        runCatching { write(File(directory(context, session), "normal-exit"), "returned") }
    }

    fun userExit(context: Context, session: String) {
        progress(session)?.close()
        runCatching { write(File(directory(context, session), "user-exit"), "exited") }
    }

    fun handled(context: Context, session: String) {
        write(File(directory(context, session), "handled"), "shown")
    }

    sealed class CollectResult {
        data object NoPendingSession : CollectResult()
        data object PendingExitInfo : CollectResult()
        data class Found(val report: Report) : CollectResult()
    }

    fun hasPendingSession(context: Context): Boolean {
        val session = read(File(root(context), "current")).trim()
        if (session.isBlank() || !session.matches(SESSION_REGEX)) return false
        val folder = directory(context, session)
        return folder.isDirectory && !File(folder, "handled").exists()
    }

    /** Called on a launcher worker, including after the launcher itself was recreated. */
    fun collect(context: Context): Report? = (collectResult(context) as? CollectResult.Found)?.report

    fun collectResult(context: Context): CollectResult {
        val current = File(root(context), "current")
        val session = read(current).trim()
        if (session.isBlank() || !session.matches(SESSION_REGEX)) return CollectResult.NoPendingSession
        val folder = directory(context, session)
        if (!folder.isDirectory || File(folder, "handled").exists()) return CollectResult.NoPendingSession
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (manager.runningAppProcesses?.any { it.processName == "${context.packageName}:game" } == true)
            return CollectResult.PendingExitInfo
        val metadata = readSession(folder)
        val process = CrashDiagnostics.metadata(read(File(folder, "process.json")))
        val now = System.currentTimeMillis()
        val started = CrashDiagnostics.startTime(metadata, process, now)
        // A journal timestamp can give the game time to start, but cannot identify an Android exit.
        if (now - (started ?: current.lastModified()) in 0L until 3000L) return CollectResult.PendingExitInfo
        val pid = process.optLong("pid").takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt() ?: 0
        val exit = if (Build.VERSION.SDK_INT >= 30 && started != null) runCatching {
            manager.getHistoricalProcessExitReasons(context.packageName, pid, 16).firstOrNull {
                it.processName == "${context.packageName}:game" &&
                    it.timestamp >= started && (pid == 0 || it.pid == pid)
            }
        }.onFailure { Log.w(TAG, "System exit history unavailable", it) }.getOrNull() else null
        val exception = read(File(folder, "exception.log"))
        val systemCrash = Build.VERSION.SDK_INT >= 30 && exit != null &&
            (exit.reason in setOf(ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR) ||
                (exit.reason == ApplicationExitInfo.REASON_SIGNALED && exit.status != 9))
        val expectedStop = Build.VERSION.SDK_INT >= 30 && when (exit?.reason) {
            ApplicationExitInfo.REASON_USER_REQUESTED,
            ApplicationExitInfo.REASON_PACKAGE_UPDATED -> true
            else -> false
        }
        val userExited = File(folder, "user-exit").exists()
        if (userExited || (exception.isBlank() && !systemCrash &&
            (expectedStop || File(folder, "normal-exit").exists()))) {
            handled(context, session)
            if (capturedSession == session) stopCapture()
            return CollectResult.NoPendingSession
        }
        val gamePid = if (Build.VERSION.SDK_INT >= 30 && exit != null) exit.pid else pid
        val liveLogcat = File(folder, "logcat.log")
        val liveCaptureAlive = capturedSession == session && capture?.isAlive == true
        if (shouldCapturePostMortemLogcat(
                liveCaptureAlive = liveCaptureAlive,
                logcatLastModifiedMs = if (liveLogcat.isFile) liveLogcat.lastModified() else 0L,
                exitTimestampMs = if (Build.VERSION.SDK_INT >= 30) exit?.timestamp else null,
            )
        ) {
            capturePostMortemLogcat(context, folder)
        }
        val summary = buildString {
            appendLine(if (File(folder, "first-frame").exists()) "The game process exited unexpectedly." else "The game closed before showing its first frame.")
            appendLine("tML: ${metadata.optString("version", "unknown")} / renderer: ${metadata.optString("renderer", "unknown")}")
            if (metadata.has("device")) appendLine("Device: ${metadata.optString("device")} / launcher: ${metadata.optString("launcher")}")
            appendLine("PID: $gamePid / started: ${started?.let { java.util.Date(it) } ?: "unknown"}")
            appendLine("Last stage: ${read(File(folder, "stage")).ifBlank { "Starting the game process…" }}")
            if (Build.VERSION.SDK_INT >= 30 && exit != null) {
                appendLine("Exited: ${java.util.Date(exit.timestamp)}")
                val reason = when (exit.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash (C/C++)"
                    ApplicationExitInfo.REASON_CRASH -> "Uncaught Java exception"
                    ApplicationExitInfo.REASON_SIGNALED -> "Terminated by signal"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Low system memory"
                    ApplicationExitInfo.REASON_ANR -> "Application not responding (ANR)"
                    ApplicationExitInfo.REASON_EXIT_SELF -> "Process exited voluntarily"
                    else -> "System exit reason ${exit.reason}"
                }
                appendLine("$reason / status or signal: ${exit.status}")
                if (exit.reason in setOf(
                        ApplicationExitInfo.REASON_LOW_MEMORY,
                        ApplicationExitInfo.REASON_SIGNALED,
                        ApplicationExitInfo.REASON_OTHER,
                    )) {
                    if (exit.pss > 0) appendLine("Last system PSS sample: ${exit.pss / 1024} MiB")
                    if (exit.rss > 0) appendLine("Last system RSS sample: ${exit.rss / 1024} MiB")
                }
                if (exit.reason in setOf(ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_CRASH_NATIVE)) {
                    val signal = when (exit.status) {
                        4 -> "SIGILL"
                        6 -> "SIGABRT"
                        7 -> "SIGBUS"
                        8 -> "SIGFPE"
                        9 -> "SIGKILL"
                        11 -> "SIGSEGV"
                        else -> "signal ${exit.status}"
                    }
                    appendLine("Signal: $signal")
                }
                appendLine(exit.description.orEmpty())
                runCatching {
                    val trace = File(folder, "system-exit-trace.bin")
                    val input = exit.traceInputStream
                    if (input == null) appendLine("System trace unavailable. Process logs follow.")
                    input?.use {
                        trace.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            var remaining = 4 * 1024 * 1024
                            while (remaining > 0) {
                                val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                remaining -= count
                            }
                            if (remaining == 0) appendLine("System trace reached the 4 MiB limit and may be truncated.")
                        }
                        appendLine("System trace saved as system-exit-trace.bin.")
                        if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE)
                            appendLine(NativeTombstone.describe(trace.readBytes()))
                        else if (exit.reason == ApplicationExitInfo.REASON_ANR) {
                            appendLine("\n--- ANR thread stacks ---")
                            appendLine(CrashDiagnostics.anrThreads(trace, gamePid))
                        }
                    }
                }.onFailure { appendLine("Access to system trace denied: ${it.javaClass.simpleName}") }
            } else {
                appendLine("No system exit record. The cause of termination is unknown.")
            }
            if (exception.isNotBlank()) appendLine("\n$exception")
            val directLogs = listOf("game-process.log.1", "game-process.log").map { File(folder, it) }.filter { it.isFile }
            if (directLogs.isNotEmpty()) {
                appendLine("\n--- Game process output ---")
                appendLine(CrashDiagnostics.processLog(directLogs))
            }
            appendLine("\n--- Game process exceptions and recent logs ---")
            appendLine(CrashDiagnostics.gameLog(listOf(File(folder, "logcat-previous.log"), File(folder, "logcat.log"), File(folder, "logcat-postmortem.log")), gamePid))
            appendLine("\nReport directory: ${folder.absolutePath}")
        }
        write(File(folder, "report.log"), summary)
        if (capturedSession == session) stopCapture()
        Log.e(TAG, "Game process exited unexpectedly; pid=$pid; report=${folder.absolutePath}")
        return CollectResult.Found(Report(session, summary))
    }

    fun mostRecentReport(context: Context): String =
        root(context).listFiles().orEmpty().filter { File(it, "report.log").isFile }
            .maxByOrNull { File(it, "report.log").lastModified() }?.name ?: error("No saved crash report")

    fun archiveFile(context: Context, session: String): File {
        val folder = directory(context, session)
        check(File(folder, "report.log").isFile)
        val file = File(folder, "tML-crash-$session.zip")
        if (!file.exists()) {
            val staging = File.createTempFile("report-", ".tmp", folder)
            try {
                ZipOutputStream(staging.outputStream().buffered()).use { zip ->
                    writeSessionLogs(zip, folder)
                }
                check(staging.renameTo(file))
            } finally { staging.delete() }
        }
        return file
    }

    fun archive(context: Context, session: String): android.net.Uri =
        androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.controlpacks",
            archiveFile(context, session),
        )

    fun readLogs(context: Context): String {
        val gameStorage = GameStorage(context)
        val gameRoot = gameStorage.packageRoot
        val roots =
            listOfNotNull(File(context.filesDir, "userdata"), runCatching { gameStorage.userData() }.getOrNull()).distinct() +
                File(gameRoot, "games").listFiles().orEmpty().filter {
                    it.isDirectory && (it.name == "tmodloader" || it.name.startsWith("tmodloader-"))
                }
        val logs =
            roots.flatMap { root ->
                root
                    .walkTopDown()
                    .maxDepth(5)
                    .filter { it.isFile && it.name.endsWith(".log") }
                    .take(15)
                    .toList()
            }
        val crashReports = File(context.filesDir, "userdata/Logs/game-crashes").listFiles()
            ?.filter { it.isDirectory }
            ?.map { File(it, "report.log") }
            ?.filter { it.isFile }.orEmpty()
        return (logs + crashReports).distinct()
            .sortedByDescending { it.lastModified() }
            .take(5)
            .mapNotNull { file ->
                // The game may rotate a log between listing it and opening it.
                try {
                    java.io.RandomAccessFile(file, "r").use { input ->
                        val end = input.length()
                        val size = minOf(end, 30_000L).toInt()
                        input.seek(end - size)
                        val bytes = ByteArray(size)
                        val count = input.read(bytes).coerceAtLeast(0)
                        "--- ${file.name} ---\n" + String(bytes, 0, count, Charsets.UTF_8)
                    }
                } catch (_: java.io.IOException) { null }
            }
            .joinToString("\n\n")
            .ifBlank { "Launch logs will appear here after you import game assets and start the game." }
    }

    fun shareIntent(uri: Uri, title: String): Intent {
        val send = Intent(Intent.ACTION_SEND).setType("application/zip")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        return Intent.createChooser(send, title)
    }

    fun shareRendering(context: Context): Uri {
        val folder = directory(context, requireNotNull(latestDiagnostics(context)))
        val cache = File(context.cacheDir, "game-diagnostics").apply { mkdirs() }
        val file = archiveRun(folder, RenderDiagnosticReport.describe(folder, context.resources), cache, "render-diagnostics.txt")
        return androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.controlpacks", file)
    }

    fun shareRun(context: Context): Uri {
        val current = read(File(root(context), "current")).trim()
        val folder = current.takeIf { it.isNotEmpty() }?.let { directory(context, it) }
        val cache = File(context.cacheDir, "game-diagnostics").apply { mkdirs() }
        val file = archiveRun(folder, readLogs(context), cache)
        return androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.controlpacks", file)
    }

    internal fun archiveRun(folder: File?, displayedLogs: String, cache: File, summaryName: String = "recent-logs.txt"): File {
        val file = File.createTempFile("tML-game-", ".zip", cache)
        try {
            ZipOutputStream(file.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(summaryName))
                zip.write(displayedLogs.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                if (folder != null) writeSessionLogs(zip, folder)
            }
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
        cache.listFiles().orEmpty().filter { it != file && it.extension == "zip" }
            .sortedByDescending { it.lastModified() }.drop(3).forEach { it.delete() }
        return file
    }

    private fun writeSessionLogs(zip: ZipOutputStream, folder: File) {
        for (name in listOf("report.log", "session.json", "process.json", "stage", "first-frame", "normal-exit", "user-exit",
            "render-device.log", "exception.log", "game-process.log.1", "game-process.log", "logcat-previous.log", "logcat.log", "logcat-postmortem.log", "system-exit-trace.bin")) {
            // An active session can append or rotate its logs during export.
            val input = try { File(folder, name).inputStream() } catch (_: java.io.FileNotFoundException) { continue }
            input.use {
                var remaining = it.channel.size()
                zip.putNextEntry(ZipEntry(name))
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (remaining > 0) {
                    val count = it.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (count <= 0) break
                    zip.write(buffer, 0, count)
                    remaining -= count
                }
                zip.closeEntry()
            }
        }
    }
}
