package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustSettingsState
import app.com.tmlpocket.feature.launcher.ui.librarySize
import app.com.tmlpocket.feature.launcher.ui.params
import app.com.tmlpocket.feature.settings.LauncherSettings
import org.json.JSONObject

internal fun handleRenderingAction(action: String, ui: LauncherUi, rustCfg: RustSettingsState): Boolean {
    when {
        // Engine Effects (PerfConfig)
        action.startsWith("effects.masterToggle:") -> {
            val parts = action.removePrefix("effects.masterToggle:").split('|')
            val enabled = parts.getOrNull(0) == "1"
            val recTier = parts.getOrNull(1).orEmpty().ifBlank { "mid" }
            val exists = ui.state.optJSONObject("engineEffects")?.optBoolean("exists") == true
            if (enabled && !exists) ui.action("engineEffects.save", params("tier" to recTier))
            else ui.action("patches.toggle", params("id" to "mobile-perf", "enabled" to enabled))
        }
        action.startsWith("effects.tier:") -> {
            ui.action("engineEffects.save", params("tier" to action.removePrefix("effects.tier:")))
        }
        action.startsWith("slider:dust:") -> {
            action.removePrefix("slider:dust:").toIntOrNull()?.let { ui.action("engineEffects.save", params("MaxActiveDustBudget" to it)) }
        }
        action.startsWith("effects.int:") -> {
            val rest = action.removePrefix("effects.int:")
            val eq = rest.indexOf('=')
            if (eq > 0) rest.substring(eq + 1).toIntOrNull()?.let { ui.action("engineEffects.save", params(rest.substring(0, eq) to it)) }
        }
        action.startsWith("effects.str:") -> {
            val rest = action.removePrefix("effects.str:")
            val eq = rest.indexOf('=')
            if (eq > 0) ui.action("engineEffects.save", params(rest.substring(0, eq) to rest.substring(eq + 1)))
        }
        action.startsWith("effects.bool:") -> {
            val rest = action.removePrefix("effects.bool:")
            val eq = rest.indexOf('=')
            if (eq > 0) ui.action("engineEffects.save", params(rest.substring(0, eq) to (rest.substring(eq + 1) == "1")))
        }
        action.startsWith("effects.pair:") -> {
            val rest = action.removePrefix("effects.pair:")
            val eq = rest.indexOf('=')
            if (eq > 0) {
                val keys = rest.substring(0, eq).split(',')
                val v = rest.substring(eq + 1) == "1"
                if (keys.size == 2) ui.action("engineEffects.save", params(keys[0] to v, keys[1] to v))
            }
        }

        // Renderer & Resolution
        action.startsWith("renderer.download:") -> {
            val rest = action.removePrefix("renderer.download:")
            val sep = rest.indexOf('|')
            val id = if (sep > 0) rest.substring(0, sep) else rest
            val name = if (sep > 0) rest.substring(sep + 1) else id
            ui.run {
                ui.request("renderers.download", params("id" to id))
                ui.notify(ui.t("Start downloading renderer plugin") + "：$name")
            }
        }
        action == "settings.rendererPlugins" -> rustCfg.overlayRendererPlugins = true
        action == "settings.turnipDrivers" -> rustCfg.overlayTurnipDrivers = true
        action == "cache.clearShaders" -> ui.run {
            val res = ui.request("cache.clearShaders") as? JSONObject
            val freed = res?.optLong("freedBytes", 0L) ?: 0L
            val suffix = if (freed > 0L) " (${librarySize(freed)})" else ""
            ui.notify(ui.t("Shader cache cleared.") + suffix)
        }
        action.startsWith("turnip.delete:") -> {
            val key = action.removePrefix("turnip.delete:")
            ui.run {
                ui.request("turnip.delete", params("key" to key))
                ui.notify("Custom driver deleted.")
            }
        }
        action.startsWith("renderDiag.arm:") -> {
            ui.action("renderDiagnostics.arm", params("enabled" to (action.removePrefix("renderDiag.arm:") == "1")))
        }
        action == "renderDiag.share" -> ui.action("renderDiagnostics.share")
        action.startsWith("slider:res:") || action.startsWith("res.percent:") -> {
            val pct = action.substringAfterLast(':').toIntOrNull()
                ?.coerceIn(LauncherSettings.MIN_RENDER_RESOLUTION_PERCENT, LauncherSettings.MAX_RENDER_RESOLUTION_PERCENT)
            if (pct != null) {
                ui.action(
                    "settings.save",
                    params("preferences" to params("fixed1080p" to false, "customResolutionEnabled" to false, "renderResolutionPercent" to pct)),
                )
            }
        }
        action.startsWith("slider:uires:") -> {
            action.substringAfterLast(':').toIntOrNull()?.let {
                ui.save("uiResolutionPercent", it.coerceIn(LauncherSettings.MIN_UI_RESOLUTION_PERCENT, LauncherSettings.MAX_UI_RESOLUTION_PERCENT))
            }
        }
        action.startsWith("slider:fpsCap:") -> {
            action.substringAfterLast(':').toIntOrNull()?.let {
                ui.save("gameFrameRateCap", it.coerceIn(LauncherSettings.MIN_FRAME_RATE_CAP, LauncherSettings.MAX_FRAME_RATE_CAP))
            }
        }
        action == "res.1600" -> ui.action(
            "settings.save",
            params(
                "preferences" to params(
                    "customResolutionEnabled" to true,
                    "customResolutionWidth" to LauncherSettings.DEFAULT_CUSTOM_RESOLUTION_WIDTH,
                    "customResolutionHeight" to LauncherSettings.DEFAULT_CUSTOM_RESOLUTION_HEIGHT,
                ),
            ),
        )
        action == "res.1080p" -> ui.action(
            "settings.save",
            params("preferences" to params("fixed1080p" to true, "customResolutionEnabled" to false)),
        )
        action == "res.custom" -> rustCfg.overlayCustomResolution = true
        else -> return false
    }
    return true
}
