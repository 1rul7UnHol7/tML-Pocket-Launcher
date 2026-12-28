package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import app.com.tmlpocket.R
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Lives only in :deck. Keep the compositor attached until Steam and its helpers finish. */
internal class DeckSession(
    private val context: Context,
    private val runtime: File,
    private val meter: DeckProgress,
    @Volatile private var status: (DeckSetupState) -> Unit,
    @Volatile private var complete: (Boolean) -> Unit,
    @Volatile private var onlineReady: () -> Unit,
) {
    private val stopped = AtomicBoolean()
    private val play = AtomicBoolean()
    val launchPending get() = play.get() && !stopped.get()
    private val shuttingDown = AtomicBoolean()
    private val pidFile = File(runtime, "steam-session-${java.util.UUID.randomUUID()}.pid")
    @Volatile private var process: Process? = null
    private var worker: Thread? = null
    @Volatile private var installer: Thread? = null
    @Volatile var canRetry = false
        private set
    private val canGoOnline = SteamOnlineInstall.supported(context.applicationInfo.nativeLibraryDir)

    fun detach(onExit: () -> Unit) {
        status = {}
        onlineReady = {}
        complete = { onExit() }
    }

    @Synchronized fun start(width: Int, height: Int) {
        if (stopped.get() || worker != null && !canRetry) return
        canRetry = false
        meter.reset()
        worker = thread(name = "deck-session") {
            val failure = try {
                withDeckLock(context.noBackupFilesDir) {
                    try {
                        runSession(width, height)
                    } finally {
                        installer?.interrupt()
                        installer?.join()
                    }
                }
                null
            } catch (error: Exception) {
                error
            } finally {
                pidFile.delete()
            }
            if (failure != null && !stopped.get()) {
                android.util.Log.w("DeckSession", "Steam failed: ${failure.javaClass.simpleName}")
                canRetry = process == null
                status(DeckSetupState(error = context.deckFailure(failure), retry = canRetry))
            }
        }
    }

    private fun runSession(width: Int, height: Int) {
        check(!guestPids().any()) { "Previous Steam session is still running" }
        val root = GamescopeRuntime.ensure(context, download = { done, total ->
            meter.sample(done, total)?.let { status(DeckSetupState(DeckStep.RUNTIME, sample = it)) }
        }, report = { status(DeckSetupState(DeckStep.EXTRACT, extractedMiB = it)) })
        if (stopped.get()) return
        status(DeckSetupState(DeckStep.CLIENT))
        val download = DeckDownload(context.noBackupFilesDir, installing = { index, count ->
            meter.reset()
            status(DeckSetupState(DeckStep.CLIENT, packageIndex = index, packageCount = count))
        }) { done, total ->
            meter.sample(done, total)?.let { status(DeckSetupState(DeckStep.CLIENT, sample = it)) }
        }
        val channel = download.ensure()
        if (stopped.get()) return
        status(DeckSetupState(DeckStep.OPEN))
        val launched = SteamPeerLookup().use { lookup ->
            val login = SteamLoginEvents(File(download.client, "logs/steamui_login.txt"))
            DeckPlayServer(runtime, login::isLoggedIn) { requestPlay(login) }.use { bridge ->
                bridge.start(context, download.client)
                val guest = DeckGuest(context)
                val processes = guest.prepare(root, runtime, download.client, width, height, channel, lookup, pidFile)
                DeckPlayMonitor(download.client, canGoOnline) {
                    if (login.isLoggedIn()) requestPlay(login)
                }.use {
                    DeckGraphics(context.applicationInfo.nativeLibraryDir, runtime, context.cacheDir).use { graphics ->
                        graphics.start(processes)
                        runGuest(processes.steam, graphics)
                    }
                }
            }
        }
        if (!stopped.get()) complete(launched)
    }

    private fun runGuest(builder: ProcessBuilder, graphics: DeckGraphics): Boolean {
        val guest = synchronized(this) {
            if (stopped.get()) return false
            builder.redirectOutput(File("/dev/null")).start().also { process = it }
        }
        while (!guest.waitFor(500, TimeUnit.MILLISECONDS)) {
            if (stopped.get()) return false
            if (!graphics.running) {
                guest.destroy()
                throw DeckGraphicsFailure()
            }
        }
        val exitCode = guest.exitValue()
        graphics.stopDisplay()
        if (stopped.get()) return false
        if (!shuttingDown.get() && exitCode != 0) {
            android.util.Log.w("DeckSession", "Guest exited with code $exitCode")
            error("Steam guest failed")
        }
        // The shell recorded the Steam process group before exec.
        val group = pidFile.readText().trim().toInt()
        check(group > 1)
        repeat(100) {
            try {
                Os.kill(-group, 0)
            } catch (error: ErrnoException) {
                if (error.errno != OsConstants.ESRCH) throw error
                if (!guestPids().any()) return play.get() && shuttingDown.get() && !stopped.get()
            }
            Thread.sleep(50)
        }
        error("Steam processes still active")
    }

    // Steam WebHelper starts its own session and can outlive the Steam group.
    // Match only this APK's private loader. Never signal unrelated processes by name.
    private fun guestPids(): Sequence<Int> {
        val loader = File(context.applicationInfo.nativeLibraryDir, "libdeck_glibc_loader.so").canonicalPath
        val uid = android.os.Process.myUid()
        val processes = checkNotNull(File("/proc").list()) { "Cannot inspect Steam processes" }
        return processes.asSequence().mapNotNull { it.toIntOrNull() }.filter { pid ->
            try {
                Os.stat("/proc/$pid").st_uid == uid && Os.readlink("/proc/$pid/exe") == loader
            } catch (_: ErrnoException) {
                false // Exited or hidden by Android.
            }
        }
    }

    // The native Steam client handles SIGTERM by saving its state and shutting
    // down its helpers. Starting a second client with -shutdown requires X11.
    private fun requestSteamShutdown(): Boolean {
        val group = pidFile.readText().trim().toInt()
        check(group > 1)
        val steam = guestPids().firstOrNull { pid ->
            val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull()
            stat != null && isSessionClient(stat, group)
        } ?: return false
        Os.kill(steam, OsConstants.SIGTERM)
        return true
    }

    @Synchronized private fun requestPlay(login: SteamLoginEvents) {
        if (process?.isAlive != true || stopped.get() || shuttingDown.get()) return
        if (!play.compareAndSet(false, true)) return
        if (!canGoOnline) {
            shutdown()
            return
        }
        installer = thread(name = "deck-steamworks") {
            try {
                val storage = context.noBackupFilesDir
                SteamOnlineInstall.ensure(storage, DeckDownload(storage) { done, total ->
                    meter.sample(done, total)?.let { notice(context.deckProgress(it)) }
                })
                if (!launchPending || shuttingDown.get() || process?.isAlive != true) return@thread
                check(login.isLoggedIn()) { "Steam login ended before handoff" }
                onlineReady()
            } catch (error: Exception) {
                if (stopped.get() || shuttingDown.get()) return@thread
                android.util.Log.w("DeckSession", "Steamworks unavailable: ${error.javaClass.simpleName}")
                play.set(false)
                notice(context.getString(R.string.deck_online_failed))
            }
        }
    }

    private fun notice(message: String) = status(DeckSetupState(DeckStep.OPEN, notice = message))

    @Synchronized fun requestExit() {
        // Back also cancels a library request whose result is queued on the UI thread.
        play.set(false)
        shutdown()
    }

    private fun shutdown() {
        val guest = process
        if (guest == null || !guest.isAlive) {
            close()
            complete(false)
            return
        }
        if (!shuttingDown.compareAndSet(false, true)) return
        installer?.interrupt()
        notice(context.getString(R.string.deck_closing))
        thread(name = "deck-exit") {
            // Allow the compatibility tool to return before asking Steam to shut down.
            if (!guest.waitFor(750, TimeUnit.MILLISECONDS)) {
                for (attempt in 1..10) {
                    if (stopped.get() || !guest.isAlive) return@thread
                    if (runCatching { requestSteamShutdown() }.getOrDefault(false)) break
                    Thread.sleep(200)
                }
            }
            if (!guest.waitFor(5, TimeUnit.SECONDS) && !stopped.get()) {
                play.set(false)
                shuttingDown.set(false)
                notice(context.getString(R.string.deck_wait))
            }
        }
    }

    @Synchronized
    fun close() {
        if (!stopped.compareAndSet(false, true)) return
        process?.takeIf { it.isAlive }?.destroy()
        installer?.interrupt()
        worker?.interrupt()
    }
}


// /proc/PID/stat fields 2 to 6 are command, state, parent, process group and session.
internal fun isSessionClient(stat: String, group: Int): Boolean {
    if (group <= 1 || stat.substringAfter('(').substringBeforeLast(')') != "steam") return false
    val fields = stat.substringAfterLast(") ").split(' ', limit = 5)
    return fields.size >= 4 && fields[2].toIntOrNull() == group && fields[3].toIntOrNull() == group
}
