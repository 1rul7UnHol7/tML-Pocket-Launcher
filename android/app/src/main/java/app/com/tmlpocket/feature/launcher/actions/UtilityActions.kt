package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.installation.platform.GameInstances.ResetTarget
import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustSettingsState
import app.com.tmlpocket.feature.launcher.ui.objects
import app.com.tmlpocket.feature.launcher.ui.params

internal fun handleUtilityAction(action: String, ui: LauncherUi, rustCfg: RustSettingsState): Boolean {
    when {
        // Storage & About
        action == "storage.clearCache" -> rustCfg.clearCache(ui)
        action.startsWith("storage.resetInput:") -> rustCfg.resetGameConfig(ui, action.substringAfter(':'), ResetTarget.INPUT)
        action.startsWith("storage.resetGame:") -> rustCfg.resetGameConfig(ui, action.substringAfter(':'), ResetTarget.GAME_AND_INPUT)
        action.startsWith("storage.resetMods:") -> rustCfg.resetGameConfig(ui, action.substringAfter(':'), ResetTarget.MOD_CONFIGS)
        action.startsWith("storage.open:") -> ui.action("storage.openFolder", params("folder" to action.removePrefix("storage.open:")))
        action == "storage.enableShared" -> rustCfg.enableSharedStorage(ui)
        action == "about.checkUpdate" -> rustCfg.checkLauncherUpdate(ui)
        action == "about.channels" -> rustCfg.overlayChannelReleases = true
        action == "about.notice" -> rustCfg.overlayNotice = true

        // Controls Pack Library
        action == "controls.new" -> rustCfg.overlayControlNew = true
        action == "controls.import" -> rustCfg.overlayControlFileMode = "import"
        action.startsWith("controls.export:") -> rustCfg.overlayControlFileMode = "export"
        action.startsWith("controls.select:") -> rustCfg.selectControlPack(ui, action.removePrefix("controls.select:"))
        action == "controls.refresh" -> rustCfg.loadControlPacks(ui)
        action == "controls.toggleBg" -> rustCfg.toggleControlBg()
        action.startsWith("controls.apply:") -> rustCfg.runControlPackAction(ui, "apply", params("id" to action.removePrefix("controls.apply:")))
        action.startsWith("controls.delete:") -> rustCfg.runControlPackAction(ui, "delete", params("id" to action.removePrefix("controls.delete:")))
        action.startsWith("controls.copy:") -> {
            val id = action.removePrefix("controls.copy:")
            val name = rustCfg.controlListing?.optJSONArray("packs").objects().find { it.optString("id") == id }?.optString("name").orEmpty()
            rustCfg.runControlPackAction(ui, "copy", params("id" to id, "name" to name))
        }

        // Logs, Activity & News
        action == "logs.refresh" -> rustCfg.loadLogs(ui)
        action == "logs.shareGame" -> ui.action("gameDiagnostics.share")
        action == "logs.shareCrash" -> ui.action("crashReport.shareLatest")
        action == "logs.shareLauncher" -> ui.action("crashReport.shareLauncher")
        action.startsWith("logs.filter:") -> {
            action.removePrefix("logs.filter:").toIntOrNull()?.let { rustCfg.logsFilter = it.coerceIn(0, 3) }
        }
        action.startsWith("activity.filter:") -> {
            action.removePrefix("activity.filter:").toIntOrNull()?.let { rustCfg.activityFilter = it.coerceIn(0, 3) }
        }
        action == "activity.clear" -> {
            ui.history.clear()
            rustCfg.activityFilter = 0
        }
        action == "news.refresh" -> rustCfg.loadNews(ui, force = true)
        else -> return false
    }
    return true
}
