package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustLibraryState
import app.com.tmlpocket.feature.launcher.ui.importKinds
import app.com.tmlpocket.feature.launcher.ui.libraryCall
import app.com.tmlpocket.feature.launcher.ui.libraryString
import app.com.tmlpocket.feature.launcher.ui.params

internal fun libraryImportKind(action: String): String? {
    if (!action.startsWith("import:")) return null
    val kind = action.removePrefix("import:")
    return kind.takeIf { it == "vulkan-driver" || importKinds.any { (id, _) -> id == kind } }
}

internal fun handleLibraryFileAction(action: String, ui: LauncherUi, rustLib: RustLibraryState): Boolean {
    when {
        // Local Textures
        action == "textures.refresh" -> rustLib.loadTextures(ui)
        action.startsWith("textures.manage:") -> {
            val rest = action.removePrefix("textures.manage:")
            val opSep = rest.lastIndexOf('|')
            val prefix = if (opSep > 0) rest.substring(0, opSep) else ""
            val archSep = prefix.lastIndexOf('|')
            if (opSep > 0 && archSep > 0) {
                val file = prefix.substring(0, archSep)
                val archived = prefix.substring(archSep + 1) == "1"
                val op = rest.substring(opSep + 1)
                val instance = ui.state.libraryString("activeInstance")
                ui.run {
                    ui.libraryCall {
                        ui.request("textures.manage", params("instance" to instance, "file" to file, "archived" to archived, "action" to op))
                        rustLib.loadTextures(ui)
                    }
                }
            }
        }

        // Backups
        action == "backups.create" -> ui.run {
            ui.libraryCall {
                ui.request("backups.create")
                rustLib.loadBackups(ui)
            }
        }
        action == "backups.refresh" -> rustLib.loadBackups(ui)
        action.startsWith("backups.restore:") -> {
            val id = action.removePrefix("backups.restore:")
            ui.run {
                ui.libraryCall {
                    ui.request("backups.restore", params("id" to id))
                    rustLib.loadBackups(ui)
                }
            }
        }
        action.startsWith("backups.delete:") -> {
            val id = action.removePrefix("backups.delete:")
            ui.run {
                ui.libraryCall {
                    ui.request("backups.delete", params("id" to id))
                    rustLib.loadBackups(ui)
                }
            }
        }
        action.startsWith("backups.export:") -> {
            val id = action.removePrefix("backups.export:")
            rustLib.overlayExportBackup = rustLib.backupsEntries.firstOrNull { it.optString("id") == id }
        }

        // File Imports & Patches
        action.startsWith("import:") -> rustLib.overlayImportKind = libraryImportKind(action) ?: return false
        action.startsWith("patches.scope:") -> ui.patchScope = action.removePrefix("patches.scope:")
        action.startsWith("patches.settings:") -> rustLib.overlayPatchId = action.removePrefix("patches.settings:")
        action.startsWith("patches.toggle:") -> {
            val rest = action.removePrefix("patches.toggle:")
            val eq = rest.lastIndexOf('=')
            if (eq > 0) {
                ui.action("patches.toggle", params("id" to rest.substring(0, eq), "enabled" to (rest.substring(eq + 1) == "1")))
            }
        }
        else -> return false
    }
    return true
}
