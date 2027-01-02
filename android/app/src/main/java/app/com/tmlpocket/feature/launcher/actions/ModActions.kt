package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.ModDetailTarget
import app.com.tmlpocket.feature.launcher.ui.RustLibraryState
import app.com.tmlpocket.feature.launcher.ui.SharedPack
import app.com.tmlpocket.feature.launcher.ui.libraryCall
import app.com.tmlpocket.feature.launcher.ui.libraryString
import app.com.tmlpocket.feature.launcher.ui.libraryStrings
import app.com.tmlpocket.feature.launcher.ui.objects
import app.com.tmlpocket.feature.launcher.ui.params
import org.json.JSONArray
import org.json.JSONObject

internal fun handleModAction(action: String, ui: LauncherUi, rustLib: RustLibraryState): Boolean {
    when {
        // Local Mod Manager
        action.startsWith("mods.filter:") -> rustLib.modsFilter = action.removePrefix("mods.filter:")
        action == "mods.sort.cycle" -> rustLib.cycleModsSort()
        action == "mods.toggleView" -> rustLib.modsCompact = !rustLib.modsCompact
        action == "mods.resetFilter" -> {
            rustLib.modsQuery = ""
            rustLib.modsFilter = "all"
        }
        action.startsWith("mods.toggle:") -> {
            val rest = action.removePrefix("mods.toggle:")
            val sep = rest.lastIndexOf('|')
            if (sep > 0) {
                val id = rest.substring(0, sep)
                val enabled = rest.substring(sep + 1) == "1"
                ui.run {
                    ui.libraryCall {
                        val res = ui.request("mods.enable", params("ids" to JSONArray(listOf(id)), "enabled" to enabled))
                        rustLib.overlayMissingDeps = (res as? JSONObject)?.optJSONObject("missingDependencies")
                    }
                }
            }
        }
        action == "mods.enableAll" || action == "mods.disableAll" -> {
            val enabled = action == "mods.enableAll"
            val ids = ui.state.optJSONArray("mods").objects()
                .filter { !it.optBoolean("builtin") && it.libraryString("error").isEmpty() }
                .map { it.getString("id") }
            if (ids.isNotEmpty()) {
                ui.run {
                    ui.libraryCall {
                        val res = ui.request("mods.enable", params("ids" to JSONArray(ids), "enabled" to enabled))
                        rustLib.overlayMissingDeps = (res as? JSONObject)?.optJSONObject("missingDependencies")
                    }
                }
            }
        }
        action == "mods.updateAction" -> {
            val pending = rustLib.pendingModUpdates(ui)
            if (pending.isNotEmpty()) {
                rustLib.overlayConfirmModUpdates = true
            } else {
                rustLib.ensureModUpdateChecks(ui, force = true)
            }
        }
        action.startsWith("mods.detail:") -> {
            val rest = action.removePrefix("mods.detail:")
            val sep = rest.lastIndexOf('|')
            if (sep > 0) {
                val id = rest.substring(0, sep)
                val tab = rest.substring(sep + 1)
                val localMod = ui.state.optJSONArray("mods").objects().firstOrNull { it.optString("id") == id }
                if (localMod != null) {
                    val match = rustLib.modsMatches[id]
                    val wsId = localMod.libraryString("workshopId").ifBlank { match?.optString("id").orEmpty() }
                    rustLib.overlayModDetail = ModDetailTarget(
                        appId = 1281930,
                        workshopId = wsId,
                        localMod = localMod,
                        localIconData = rustLib.modsIconData[id].orEmpty(),
                        initialWorkshopItem = match,
                        updateMatch = match,
                        initialTab = tab,
                    )
                }
            }
        }

        // Mod Packs
        action == "packs.sort.cycle" -> {
            rustLib.packsSort = if (rustLib.packsSort == "name") "size" else "name"
        }
        action.startsWith("packs.apply:") -> {
            ui.action("packs.apply", params("name" to action.removePrefix("packs.apply:")))
        }
        action.startsWith("packs.delete:") -> {
            ui.action("packs.delete", params("name" to action.removePrefix("packs.delete:")))
        }
        action == "packs.shareCurrent" -> {
            val enabledMods = ui.state.optJSONArray("mods").objects()
                .filter { (it.isNull("error") || it.optString("error").isBlank()) && it.optBoolean("enabled") && !it.optBoolean("builtin") }
                .map { it.getString("id") }
            if (enabledMods.isNotEmpty()) {
                rustLib.overlaySharePack = SharedPack("Multiplayer Pack", enabledMods)
            }
        }
        action.startsWith("packs.share:") -> {
            val name = action.removePrefix("packs.share:")
            val pack = ui.state.optJSONArray("packs").objects().firstOrNull { it.optString("name") == name }
            val mods = pack?.optJSONArray("mods").libraryStrings()
            if (mods.isNotEmpty()) rustLib.overlaySharePack = SharedPack(name, mods)
        }
        action == "packs.importCode" -> rustLib.overlayImportShareCode = true
        action.startsWith("packs.export:") -> {
            val name = action.removePrefix("packs.export:")
            rustLib.overlayExportPack = ui.state.optJSONArray("packs").objects().firstOrNull { it.optString("name") == name }
        }
        else -> return false
    }
    return true
}
