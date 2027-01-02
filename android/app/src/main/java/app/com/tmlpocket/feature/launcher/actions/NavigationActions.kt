package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.GuidedSetupStage
import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustLibraryState
import app.com.tmlpocket.feature.launcher.ui.hosterSite
import app.com.tmlpocket.feature.launcher.ui.quickRoutes

internal fun handleNavigationAction(action: String, ui: LauncherUi, rustLib: RustLibraryState): Boolean {
    when {
        // Navigation & Back
        action == "sys.back" -> when {
            rustLib.saves.detail != null && ui.page in setOf("players", "worlds") -> rustLib.saves.closeDetails()
            ui.returnToGame != null && ui.page == "manage" -> ui.returnToGame?.invoke()
            ui.page == "games" && ui.gameTab == "tml" && rustLib.gamesCatalogExpanded -> {
                rustLib.gamesCatalogExpanded = false
            }
            ui.pages.size > 1 -> ui.back()
            else -> ui.rustLocalModal = "exit"
        }
        action == "returnToGame" -> ui.returnToGame?.invoke()
        action == "nav:home" -> {
            if (ui.guidedSetupStage == GuidedSetupStage.ChooseTml) ui.cancelGuidedSetup()
            ui.goHome()
        }
        action == "nav:games" -> ui.navigate("games")
        action == "nav:games_terraria" -> {
            ui.gameTab = "terraria"
            ui.navigate("games")
        }
        action == "nav:mods" -> ui.navigate("mods")
        action == "nav:workshop" -> ui.navigate("workshop")
        action == "nav:workshop-resources" -> ui.navigate("workshop-resources")
        action == "nav:mod-projects" -> ui.navigate("mod-projects")
        action == "nav:steam" -> ui.navigate("steam")
        action == "nav:gog" -> ui.navigate("gog")
        action == "nav:manage" -> ui.navigate("manage")
        action == "nav:controls" -> ui.navigate("controls")
        action == "nav:settings" -> ui.navigate("settings")
        action == "nav:downloads" -> ui.navigate("downloads")
        action == "nav:logs" -> ui.navigate("logs")
        action == "nav:instances" -> ui.navigate("instances")
        action == "nav:versions" -> ui.navigate("versions")
        action == "nav:installed-versions" -> ui.navigate("installed-versions")
        action == "nav:packs" -> ui.navigate("packs")
        action == "nav:players" -> ui.navigate("players")
        action == "nav:worlds" -> ui.navigate("worlds")
        action == "nav:textures" -> ui.navigate("textures")
        action == "nav:backups" -> ui.navigate("backups")
        action == "nav:files" -> ui.navigate("files")
        action == "nav:patches" -> ui.navigate("patches")
        action == "nav:storage" -> ui.navigate("storage")
        action == "nav:about" -> ui.navigate("about")
        action == "nav:activity" -> ui.navigate("activity")
        action == "nav:news" -> ui.navigate("news")
        action.startsWith("openUrl:") -> ui.open(action.removePrefix("openUrl:"))
        action.startsWith("nav:quick:") -> {
            val id = action.removePrefix("nav:quick:")
            if (id == "hoster") ui.open(hosterSite) else ui.navigate(quickRoutes[id] ?: id)
        }
        else -> return false
    }
    return true
}
