package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustSettingsState
import app.com.tmlpocket.feature.launcher.ui.params
import app.com.tmlpocket.feature.settings.LauncherSettings

internal fun handlePreferenceAction(action: String, ui: LauncherUi, rustCfg: RustSettingsState): Boolean {
    when {
        action.startsWith("pref.set:") -> {
            val rest = action.removePrefix("pref.set:")
            val eq = rest.indexOf('=')
            if (eq > 0) ui.save(rest.substring(0, eq), rest.substring(eq + 1))
        }
        action.startsWith("pref.int:") -> {
            val rest = action.removePrefix("pref.int:")
            val eq = rest.indexOf('=')
            if (eq > 0) rest.substring(eq + 1).toIntOrNull()?.let { raw ->
                val key = rest.substring(0, eq)
                val value = when (key) {
                    "uiResolutionPercent" -> raw.coerceIn(
                        LauncherSettings.MIN_UI_RESOLUTION_PERCENT,
                        LauncherSettings.MAX_UI_RESOLUTION_PERCENT,
                    )
                    "renderResolutionPercent" -> raw.coerceIn(
                        LauncherSettings.MIN_RENDER_RESOLUTION_PERCENT,
                        LauncherSettings.MAX_RENDER_RESOLUTION_PERCENT,
                    )
                    else -> raw
                }
                ui.save(key, value)
            }
        }
        action.startsWith("pref.bool:") -> {
            val rest = action.removePrefix("pref.bool:")
            val eq = rest.indexOf('=')
            if (eq > 0) ui.save(rest.substring(0, eq), rest.substring(eq + 1) == "1")
        }
        action == "settings.togglePerfDetails" -> rustCfg.perfDetailsExpanded = !rustCfg.perfDetailsExpanded
        action == "settings.togglePerfCustom" -> rustCfg.perfCustomExpanded = !rustCfg.perfCustomExpanded
        action.startsWith("perf.custom:") -> {
            val rest = action.removePrefix("perf.custom:")
            val eq = rest.indexOf('=')
            if (eq > 0) {
                val dim = rest.substring(0, eq)
                val value = rest.substring(eq + 1)
                val patch = customProfilePatch(ui.preferences, dim, value)
                ui.run { ui.request("settings.save", params("preferences" to patch)) }
            }
        }
        action == "settings.toggleEffectsExpand" -> rustCfg.engineEffectsExpanded = !rustCfg.engineEffectsExpanded
        action == "settings.toggleEffectsCustom" -> rustCfg.engineEffectsCustomOpen = !rustCfg.engineEffectsCustomOpen
        action == "settings.toggleLiquidControls" -> rustCfg.liquidControlsExpanded = !rustCfg.liquidControlsExpanded
        action == "settings.toggleAdvanced" -> rustCfg.advancedSettingsExpanded = !rustCfg.advancedSettingsExpanded
        action == "settings.toggleGpuAdvanced" -> rustCfg.gpuAdvancedExpanded = !rustCfg.gpuAdvancedExpanded
        action == "settings.toggleCpuAdvanced" -> rustCfg.cpuAdvancedExpanded = !rustCfg.cpuAdvancedExpanded
        action == "settings.toggleLoadingScreen" -> rustCfg.loadingScreenExpanded = !rustCfg.loadingScreenExpanded
        action == "settings.toggleResetSettings" -> rustCfg.resetSettingsExpanded = !rustCfg.resetSettingsExpanded
        action == "settings.toggleStoragePaths" -> rustCfg.storagePathsExpanded = !rustCfg.storagePathsExpanded
        action.startsWith("settings.applyRamRec:") -> {
            val rest = action.removePrefix("settings.applyRamRec:")
            val sep = rest.indexOf('|')
            if (sep > 0) {
                val gcMode = rest.substring(0, sep)
                val heap = rest.substring(sep + 1).toIntOrNull() ?: 0
                val patch = params("managedMemoryMode" to gcMode)
                if (android.os.Process.is64Bit()) patch.put("managedHeapLimitMiB", heap)
                ui.run {
                    ui.request("settings.save", params("preferences" to patch))
                    ui.notify("Applied suggested RAM settings")
                }
            }
        }
        action.startsWith("slider:heap:") -> {
            val v = action.removePrefix("slider:heap:").toIntOrNull()
            if (v != null && v > 0) ui.save("managedHeapLimitMiB", v)
        }
        else -> return false
    }
    return true
}
