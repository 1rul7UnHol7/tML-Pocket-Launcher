package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job

/** Main-thread ownership of the loading screen, including the wait for Steam to exit. */
internal class GameLaunchTransition {
    var active by mutableStateOf(false)
        private set
    private var steamCheck: Job? = null

    suspend fun prepareSteam(block: suspend () -> Unit) {
        if (active) return
        val job = currentCoroutineContext().job
        steamCheck = job
        active = true
        try {
            block()
        } finally {
            // A warning, a failed check or cancellation returns control to the previous page.
            if (steamCheck === job) finish()
        }
    }

    fun cancelSteamCheck(): Boolean {
        val job = steamCheck ?: return false
        job.cancel()
        return true
    }

    fun beginLaunch() {
        steamCheck = null
        active = true
    }

    fun finish() {
        steamCheck = null
        active = false
    }
}
