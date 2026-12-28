package app.com.tmlpocket.feature.launcher.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.launcher.requests.DeckLaunchCheck
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.stores.deck.DeckActivity
import app.com.tmlpocket.feature.stores.deck.DeckManagerActivity
import app.com.tmlpocket.feature.stores.deck.SteamOnlineInstall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Only the launcher chooses the instance. A stale result after process recreation is discarded. */
internal class DeckLauncher(private val activity: ComponentActivity) {
    private class Pending(val ui: LauncherUi, val instance: String)
    private var pending: Pending? = null
    private var preparing = false
    private val strings by lazy { LauncherSettings(activity) }
    private val result = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val request = pending ?: return@registerForActivityResult
        pending = null
        val pid = it.data?.getIntExtra("deckPid", 0) ?: 0
        val online = it.data?.getBooleanExtra(SteamOnlineInstall.EXTRA, false) == true
        if (it.resultCode != Activity.RESULT_OK || pid <= 1) {
            request.ui.action("refresh")
            return@registerForActivityResult
        }
        activity.lifecycleScope.launch {
            val released = online || withContext(Dispatchers.IO) {
                val process = File("/proc/$pid")
                repeat(100) {
                    if (!process.exists()) return@withContext true
                    delay(50)
                }
                false
            }
            activity.lifecycle.withResumed {
                if (released) launchGame(request, online)
                else request.ui.notify(strings.localizedContext().getString(R.string.deck_wait))
            }
        }
    }

    fun manage(ui: LauncherUi) {
        if (preparing || pending != null || ui.launching) return
        ui.run {
            ui.request("store.deck.manage")
            activity.lifecycle.withResumed {
                activity.startActivity(Intent(activity, DeckManagerActivity::class.java))
            }
        }
    }

    fun open(ui: LauncherUi) {
        if (preparing || pending != null || ui.launching) return
        val labels = strings.localizedContext()
        if (!app.com.tmlpocket.BuildConfig.DECK_POCKET || !android.os.Process.is64Bit()) {
            ui.notify(labels.getString(R.string.deck_unavailable))
            return
        }
        preparing = true
        ui.run {
            var started = false
            try {
                val instance = ui.request("store.deck.prepare") as String
                activity.lifecycle.withResumed {
                    ui.goHome()
                    pending = Pending(ui, instance)
                    result.launch(Intent(activity, DeckActivity::class.java))
                    started = true
                }
            } finally {
                preparing = false
                if (!started) pending = null
            }
        }
    }

    private fun launchGame(request: Pending, online: Boolean) = request.ui.run {
        val args = params("instance" to request.instance)
        val check = request.ui.request("store.deck.check", args) as DeckLaunchCheck
        val error = when (check) {
            DeckLaunchCheck.Blocked.INSTANCE -> R.string.deck_missing
            DeckLaunchCheck.Blocked.TML -> R.string.deck_missing_tml
            DeckLaunchCheck.Blocked.TERRARIA -> R.string.deck_missing_terraria
            DeckLaunchCheck.Blocked.RUNTIME -> R.string.deck_missing_runtime
            DeckLaunchCheck.Blocked.VERIFICATION -> R.string.deck_verification
            is DeckLaunchCheck.Ready -> null
        }
        activity.lifecycle.withResumed {
            if (check is DeckLaunchCheck.Ready) {
                request.ui.action("launch", args.put("deckVersion", check.version)
                    .put(SteamOnlineInstall.EXTRA, online))
            } else {
                request.ui.notify(strings.localizedContext().getString(requireNotNull(error)))
            }
        }
    }
}
