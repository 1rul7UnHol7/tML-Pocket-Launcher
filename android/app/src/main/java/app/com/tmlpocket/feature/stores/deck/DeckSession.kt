package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import app.com.tmlpocket.R
import app.com.tmlpocket.core.platform.regionalReleaseSource
import app.com.tmlpocket.feature.installation.domain.SteamTmlInstall
import app.com.tmlpocket.feature.installation.platform.GameStorage
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Lives only in :deck. Keep the compositor attached until Steam and its helpers finish. */
internal class DeckSession(
    private val context: Context,
    private val runtime: File,
    private val meter: DeckProgress,
    private val canGoOnline: Boolean,
    @Volatile private var status: (DeckSetupState) -> Unit,
    @Volatile private var complete: (Boolean) -> Unit,
    @Volatile private var onlineReady: () -> Unit,
) {
    private val stopped = AtomicBoolean()
    private val play = AtomicBoolean()
    val launchPending get() = play.get() && !stopped.get()
    private val shuttingDown = AtomicBoolean()
    val canDisplay get() = launchPending && !shuttingDown.get() && process?.isAlive == true
    private val pidFile = File(runtime, "steam-session-${java.util.UUID.randomUUID()}.pid")
    @Volatile private var process: Process? = null
    @Volatile private var playServer: DeckPlayServer? = null
    private var worker: Thread? = null
    @Volatile var canRetry = false
        private set

    @Synchronized fun detach(onExit: () -> Unit) {
        // Once the game owns the binding there is no setup screen to handle a fatal error.
        status = { if (it.error != null) onExit() }
        onlineReady = {}
        complete = { onExit() }
    }

    // Resume the existing compositor and client. Only a new library action may launch the next game.
    @Synchronized fun resumeLibrary(
        report: (DeckSetupState) -> Unit,
        finished: (Boolean) -> Unit,
        launch: () -> Unit,
    ): Boolean {
        if (stopped.get() || shuttingDown.get() || process?.isAlive != true) return false
        status = report
        complete = finished
        onlineReady = launch
        play.set(false)
        playServer?.allowNextLaunch()
        return true
    }

    @Synchronized fun start(width: Int, height: Int) {
        if (stopped.get() || worker != null && !canRetry) return
        canRetry = false
        meter.reset()
        worker = thread(name = "deck-session") {
            val failure = try {
                withDeckLock(context.noBackupFilesDir) { runSession(width, height) }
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

    private fun setupDownload(step: DeckStep, source: SteamTransfers): DeckDownload {
        meter.reset()
        status(DeckSetupState(step))
        return DeckDownload(context.noBackupFilesDir, source = source, installing = { index, count ->
            meter.reset()
            status(DeckSetupState(step, packageIndex = index, packageCount = count))
        }) { done, total ->
            meter.sample(done, total)?.let { status(DeckSetupState(step, sample = it)) }
        }
    }

    private fun runSession(width: Int, height: Int) {
        check(!guestPids().any()) { "Previous Steam session is still running" }
        val root = GamescopeRuntime.ensure(context, download = { done, total ->
            meter.sample(done, total)?.let { status(DeckSetupState(DeckStep.RUNTIME, sample = it)) }
        }, report = { status(DeckSetupState(DeckStep.EXTRACT, extractedMiB = it)) })
        if (stopped.get()) return
        val source = SteamTransfers(context.regionalReleaseSource())
        if (canGoOnline) {
            SteamOnlineInstall.ensure(context.noBackupFilesDir, setupDownload(DeckStep.ONLINE, source))
            if (stopped.get()) return
        }
        val download = setupDownload(DeckStep.CLIENT, source)
        val channel = download.ensure()
        if (stopped.get()) return
        try {
            val games = GameStorage(context)
            SteamTmlInstall(context.noBackupFilesDir).install(games.packageRoot, games.instances().versionId(), stopped::get)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Keep Steam accessible for repair or a normal download if the local copy fails.
            android.util.Log.w("DeckSession", "Could not prepare local tModLoader: ${error.javaClass.simpleName}")
        }
        if (stopped.get()) return
        status(DeckSetupState(DeckStep.OPEN))
        val launched = SteamPeerLookup().use { lookup ->
            val login = SteamLoginEvents(File(download.client, "logs/steamui_login.txt"))
            DeckPlayServer(runtime, login::isLoggedIn, ::requestPlay).use { bridge ->
                bridge.start(context, download.client)
                playServer = bridge
                val guest = DeckGuest(context)
                val processes = guest.prepare(root, runtime, download.client, width, height, channel, lookup, pidFile)
                DeckPlayMonitor(download.client, canGoOnline) {
                    if (login.isLoggedIn()) requestPlay()
                }.use {
                    DeckGraphics(context.applicationInfo.nativeLibraryDir, runtime, context.cacheDir).use { graphics ->
                        graphics.start(processes)
                        DeckNetwork(context).use { network ->
                            network.start(processes.steam)
                            runGuest(processes.steam, graphics)
                        }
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
        while (!guest.waitFor(500L, TimeUnit.MILLISECONDS)) {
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
        // setsid and exec preserve the PID. Verify the recorded leader directly, even on
        // devices where Android hides executable symlinks in the process directory.
        val stat = File("/proc/$group/stat")
        if (Os.stat(stat.path).st_uid != android.os.Process.myUid() || !isSessionClient(stat.readText(), group)) return false
        Os.kill(group, OsConstants.SIGTERM)
        android.util.Log.i("DeckSession", "Requested Steam session shutdown")
        return true
    }

    // Both request sources verify the current login before handing off to Android.
    @Synchronized private fun requestPlay() {
        if (process?.isAlive != true || stopped.get() || shuttingDown.get()) return
        if (!play.compareAndSet(false, true)) return
        if (canGoOnline) onlineReady() else shutdown()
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
                android.util.Log.w("DeckSession", "Steam session has not finished shutting down")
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
        worker?.interrupt()
    }
}


// /proc/PID/stat fields 2 to 6 are command, state, parent, process group and session.
internal fun isSessionClient(stat: String, group: Int): Boolean {
    if (group <= 1 || stat.substringAfter('(').substringBeforeLast(')') != "steam") return false
    val fields = stat.substringAfterLast(") ").split(' ', limit = 5)
    return fields.size >= 4 && fields[2].toIntOrNull() == group && fields[3].toIntOrNull() == group
}
