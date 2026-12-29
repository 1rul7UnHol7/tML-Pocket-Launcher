package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.GuidedSetupStage
import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustLibraryState
import app.com.tmlpocket.feature.launcher.ui.libraryCall
import app.com.tmlpocket.feature.launcher.ui.libraryString
import app.com.tmlpocket.feature.launcher.ui.objects
import app.com.tmlpocket.feature.launcher.ui.params

internal fun handleCatalogAction(action: String, ui: LauncherUi, rustLib: RustLibraryState): Boolean {
    when {
        // Games & Editions
        action == "games.tab:terraria" -> ui.gameTab = "terraria"
        action == "games.tab:tml" -> ui.gameTab = "tml"
        action.startsWith("edition.manage:") -> {
            rustLib.overlayEditionManage = action.removePrefix("edition.manage:")
        }
        action.startsWith("edition.primary:") -> when (val src = action.removePrefix("edition.primary:")) {
            "steam" -> ui.navigate("steam")
            "gog" -> ui.navigate("gog")
            "android" -> {
                val inspection = rustLib.peInspection
                val packages = inspection?.optJSONArray("packages").objects()
                val compatible = packages.filter { it.optString("status") == "unity" }
                if (compatible.size > 1) {
                    rustLib.overlayEditionManage = "android"
                } else {
                    val activePkg = ui.state.libraryString("androidPackage")
                    val target = compatible.firstOrNull { it.optString("packageName") == activePkg } ?: compatible.firstOrNull()
                    if (target != null) {
                        if (ui.guidedSetupActive) ui.startGuidedAndroidSetup(target)
                        else ui.action("terraria.mobile.use", params("packageName" to target.getString("packageName")))
                    } else {
                        rustLib.overlayEditionManage = "android"
                    }
                }
            }
            else -> rustLib.overlayEditionManage = src
        }
        action == "edition.secondary:gog" -> rustLib.overlayImportKind = "terraria-gog"
        action == "edition.secondary:android" -> rustLib.overlayEditionManage = "android"

        // tModLoader Release Catalog & Installed Versions
        action == "catalog.expand" -> {
            rustLib.gamesCatalogExpanded = true
            if (rustLib.catalogEntries.isEmpty()) rustLib.loadCatalog(ui, reset = true)
        }
        action == "catalog.collapse" -> rustLib.gamesCatalogExpanded = false
        action == "catalog.refresh" -> rustLib.loadCatalog(ui, reset = true)
        action == "catalog.more" -> {
            rustLib.catalogPage++
            rustLib.loadCatalog(ui, reset = false)
        }
        action.startsWith("catalog.channel:") -> {
            rustLib.catalogChannel = action.removePrefix("catalog.channel:")
        }
        action == "catalog.sort.cycle" -> rustLib.cycleCatalogSort()
        action == "catalog.source.cycle" -> rustLib.cycleCatalogSource(ui)
        action.startsWith("catalog.download:") -> {
            val id = action.removePrefix("catalog.download:")
            val entry = rustLib.catalogEntries.firstOrNull { it.optString("id") == id }
            val tag = entry?.optString("tag").orEmpty().ifBlank { id }
            val provider = if (id.startsWith("gitee-")) "Gitee" else "GitHub"
            val queue = ui.storeDownloads
            if (queue != null) {
                val taskId = queue.enqueue("download", params("id" to id), "tModLoader $tag", provider)
                if (taskId != null && ui.guidedSetupStage == GuidedSetupStage.ChooseTml) {
                    queue.guidedDownloadId = taskId
                    ui.guidedSetupStage = GuidedSetupStage.DownloadingTml
                }
                ui.notify("${ui.t("Added to the download queue")}：tModLoader $tag")
            } else {
                ui.action("download", params("id" to id))
            }
        }
        action.startsWith("versions.select:") -> {
            val id = action.removePrefix("versions.select:")
            ui.run {
                ui.libraryCall {
                    ui.request("versions.select", params("id" to id))
                    if (ui.guidedSetupStage == GuidedSetupStage.ChooseTml) ui.onGuidedTmlReady()
                }
            }
        }
        action.startsWith("versions.uninstall:") -> {
            ui.action("versions.uninstall", params("id" to action.removePrefix("versions.uninstall:")))
        }

        // Instances
        action.startsWith("instances.select:") -> {
            ui.action("instances.select", params("id" to action.removePrefix("instances.select:")))
        }
        action.startsWith("instances.archive:") -> {
            val rest = action.removePrefix("instances.archive:")
            val sep = rest.lastIndexOf('|')
            if (sep > 0) {
                val id = rest.substring(0, sep)
                val archived = rest.substring(sep + 1) == "1"
                ui.action("instances.archive", params("id" to id, "archived" to archived))
            }
        }
        action.startsWith("instances.delete:") -> {
            ui.action("instances.delete", params("id" to action.removePrefix("instances.delete:")))
        }
        else -> return false
    }
    return true
}
