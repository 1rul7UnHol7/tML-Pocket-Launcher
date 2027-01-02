package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustStoreState
import app.com.tmlpocket.feature.launcher.ui.params

internal fun handleStoreAction(action: String, ui: LauncherUi, rustStore: RustStoreState): Boolean {
    when {
        action == "steam.manage" -> ui.manageSteam?.invoke()
        action.startsWith("gog.panel:") -> if (ui.page == "gog") {
            val p = action.removePrefix("gog.panel:").split(':').mapNotNull(String::toIntOrNull)
            if (p.size == 4 && p[2] > p[0] && p[3] > p[1]) {
                rustStore.gogPanel = android.graphics.Rect(p[0], p[1], p[2], p[3])
            }
        }
        action == "gog.authorize" -> rustStore.initGogAccount(ui)
        action == "gog.logout" -> rustStore.logoutGog(ui)
        action.startsWith("gog.selectInstaller:") -> rustStore.gogSelectedInstallerId = action.removePrefix("gog.selectInstaller:")
        action == "gog.refreshInstallers" -> rustStore.loadGogInstallers(ui)
        action == "gog.download" -> if (rustStore.gogSelectedInstallerId.isNotBlank()) {
            ui.storeDownloads?.enqueue(
                "store.gog.download",
                params("id" to rustStore.gogSelectedInstallerId),
                "Terraria",
                "GOG · Linux game assets",
            )
            ui.navigate("downloads")
        }
        else -> return false
    }
    return true
}
