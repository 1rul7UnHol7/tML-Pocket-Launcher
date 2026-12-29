package app.com.tmlpocket.feature.launcher.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.withResumed
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.launcher.requests.DeckLaunchCheck
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.stores.deck.DeckActivity
import app.com.tmlpocket.feature.stores.deck.DeckManagerActivity
import app.com.tmlpocket.feature.stores.deck.SteamOnlineInstall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

internal const val LAUNCH_STEAM_CLIENT = "Launch Steam client"

/** Only a live request can launch an instance. Even a recreated launcher can rescan finished downloads. */
internal class DeckLauncher(private val activity: ComponentActivity, private val refreshLibrary: () -> Unit) {
    private class Pending(val ui: LauncherUi, val instance: String, val retry: Boolean)
    private var pending: Pending? = null
    private var preparing = false
    private val strings by lazy { LauncherSettings(activity) }
    private val result = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val request = pending
        pending = null
        val pid = it.data?.getIntExtra("deckPid", 0) ?: 0
        val online = it.data?.getBooleanExtra(SteamOnlineInstall.EXTRA, false) == true
        if (request != null && it.resultCode == DeckActivity.REOPEN_AFTER_EXIT && pid > 1) {
            if (request.retry) request.ui.notify(strings.localizedContext().getString(R.string.deck_wait))
            else open(request.ui, pid)
            return@registerForActivityResult
        }
        if (request == null || it.resultCode != Activity.RESULT_OK || pid <= 1) {
            refreshLibrary()
            return@registerForActivityResult
        }
        request.ui.launchFromSteam {
            val released = online || awaitExit(pid, 5_000)
            activity.lifecycle.withResumed { Unit }
            if (released) checkGame(request, online)
            else {
                request.ui.notify(strings.localizedContext().getString(R.string.deck_wait))
                null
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

    private suspend fun awaitExit(pid: Int, timeoutMs: Int) = withContext(Dispatchers.IO) {
        val process = File("/proc/$pid")
        repeat(timeoutMs / 50) {
            if (!process.exists()) return@withContext true
            delay(50)
        }
        !process.exists()
    }

    fun open(ui: LauncherUi) = open(ui, 0)

    private fun open(ui: LauncherUi, closingPid: Int) {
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
                if (closingPid > 1) {
                    ui.notify(labels.getString(R.string.deck_closing))
                    // A slow shutdown can time out and leave a live client available to reclaim.
                    awaitExit(closingPid, 13_000)
                    if (ui.launching) return@run
                }
                val instance = ui.request("store.deck.prepare") as String
                activity.lifecycle.withResumed {
                    if (ui.launching) return@withResumed
                    pending = Pending(ui, instance, retry = closingPid > 1)
                    result.launch(Intent(activity, DeckActivity::class.java))
                    started = true
                }
            } finally {
                preparing = false
                if (!started) pending = null
            }
        }
    }

    private suspend fun checkGame(request: Pending, online: Boolean): JSONObject? {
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
        return activity.lifecycle.withResumed {
            if (check is DeckLaunchCheck.Ready) {
                args.put("deckVersion", check.version).put(SteamOnlineInstall.EXTRA, online)
            } else {
                request.ui.notify(strings.localizedContext().getString(requireNotNull(error)))
                null
            }
        }
    }
}
