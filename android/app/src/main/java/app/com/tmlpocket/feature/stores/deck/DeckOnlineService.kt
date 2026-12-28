package app.com.tmlpocket.feature.stores.deck

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.Process

/** Retain the logged-in guest across the Activity result and the launcher's game checks.
 * Android releases the game binding even if the game crashes. Only :deck owns the guest. */
class DeckOnlineService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val binder = Binder()
    private val shutdown = Runnable { active?.requestExit() ?: stopSelf() }
    private var bound = false

    companion object {
        private var active: DeckSession? = null

        internal fun retain(context: Context, session: DeckSession) {
            check(active == null)
            checkNotNull(context.startService(Intent(context, DeckOnlineService::class.java)))
            active = session
            session.detach {
                // The compositor has process lifetime. Exit only after the guest has shut down.
                Process.killProcess(Process.myPid())
            }
        }

        internal fun running() = active != null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (active == null) stopSelf()
        else if (!bound) handler.postDelayed(shutdown, 180_000)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent): Binder? {
        if (active == null) return null
        bound = true
        handler.removeCallbacks(shutdown)
        return binder
    }

    override fun onUnbind(intent: Intent): Boolean {
        bound = false
        // Allow Steam to finish the game-close notifications before asking it to exit normally.
        handler.postDelayed(shutdown, 20_000)
        return true
    }

    override fun onRebind(intent: Intent) {
        bound = true
        handler.removeCallbacks(shutdown)
    }

    override fun onDestroy() {
        handler.removeCallbacks(shutdown)
        active?.requestExit()
        super.onDestroy()
    }
}
