package app.com.tmlpocket.feature.stores.deck

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.Process

/** Main-thread ownership across the launcher, game binding and delayed shutdown. */
internal class DeckHandoff<T : Any>(
    private val schedule: (Runnable, Long) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val exit: (T) -> Unit,
) {
    var active: T? = null
        private set
    var bound = false
        private set
    private var shutdown: Runnable? = null

    fun retain(session: T) {
        check(active == null)
        active = session
        // Allow time for the launcher's installation and runtime checks.
        deferExit(180_000)
    }

    fun bind() {
        cancelExit()
        bound = true
    }

    fun unbind() {
        bound = false
        // Let Steam finish game-close notifications unless the user reopens the library.
        deferExit(20_000)
    }

    fun reclaim(attach: (T) -> Boolean): T? {
        val session = active ?: return null
        if (bound || !attach(session)) return null
        cancelExit()
        active = null
        return session
    }

    fun destroy() {
        bound = false
        cancelExit()
        active?.let(exit)
    }

    private fun cancelExit() {
        shutdown?.let(cancel)
        shutdown = null
    }

    private fun deferExit(delay: Long) {
        cancelExit()
        val task = object : Runnable {
            override fun run() {
                if (shutdown !== this) return
                shutdown = null
                active?.let(exit)
            }
        }
        shutdown = task
        schedule(task, delay)
    }
}

/** Retain the logged-in guest across the Activity result and the launcher's game checks.
 * Android releases the game binding even if the game crashes. Only :deck owns the guest. */
class DeckOnlineService : Service() {
    private val binder = Binder()

    companion object {
        private val handler = Handler(Looper.getMainLooper())
        private val handoff = DeckHandoff<DeckSession>(
            { task, delay -> handler.postDelayed(task, delay) },
            handler::removeCallbacks,
            DeckSession::requestExit,
        )

        internal fun retain(context: Context, session: DeckSession) {
            check(!running())
            checkNotNull(context.startService(Intent(context, DeckOnlineService::class.java)))
            handoff.retain(session)
            session.detach {
                // The compositor has process lifetime. Exit only after the guest has shut down.
                Process.killProcess(Process.myPid())
            }
        }

        internal fun running() = handoff.active != null
        internal fun canDisplay() = handoff.bound && handoff.active?.canDisplay == true
        internal fun reclaim(attach: (DeckSession) -> Boolean) = handoff.reclaim(attach)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running()) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent): Binder? {
        if (handoff.active?.canDisplay != true) return null
        handoff.bind()
        return binder
    }

    override fun onUnbind(intent: Intent): Boolean {
        handoff.unbind()
        return true
    }

    override fun onRebind(intent: Intent) {
        handoff.bind()
    }

    override fun onDestroy() {
        handoff.destroy()
        super.onDestroy()
    }
}
