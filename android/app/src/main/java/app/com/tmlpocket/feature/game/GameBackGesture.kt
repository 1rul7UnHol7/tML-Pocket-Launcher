package app.com.tmlpocket.feature.game

/** Hold the first Back until the system double-tap window closes. Runs on the UI thread. */
internal class GameBackGesture(
    private val schedule: (Runnable) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val onSingle: () -> Unit,
    private val onDouble: () -> Unit,
) {
    private var pending: Runnable? = null

    fun press() {
        if (pending != null) {
            cancel()
            onDouble()
            return
        }
        val single = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                onSingle()
            }
        }
        pending = single
        schedule(single)
    }

    fun cancel() {
        val single = pending ?: return
        pending = null
        remove(single)
    }
}
