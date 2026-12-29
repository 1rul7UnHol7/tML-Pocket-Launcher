package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.feature.launcher.ui.LauncherUi
import app.com.tmlpocket.feature.launcher.ui.RustLibraryState
import app.com.tmlpocket.feature.launcher.ui.objects
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun handleDownloadAction(
    action: String,
    ui: LauncherUi,
    rustLib: RustLibraryState,
    lifecycleScope: CoroutineScope,
): Boolean {
    when {
        // Downloads Manager
        action.startsWith("downloads.limit:") -> {
            action.removePrefix("downloads.limit:").toIntOrNull()?.let { ui.storeDownloads?.changeDownloadLimit(it) }
        }
        action == "downloads.clearAll" -> ui.storeDownloads?.clearRecords()
        action.startsWith("downloads.cancel:") -> {
            val id = action.removePrefix("downloads.cancel:").toLongOrNull()
            if (id != null) {
                lifecycleScope.launch {
                    ui.storeDownloads?.let { q -> q.tasks.find { it.id == id }?.let { q.cancel(it) } }
                }
            }
        }
        action.startsWith("downloads.retry:") -> {
            val id = action.removePrefix("downloads.retry:").toLongOrNull()
            if (id != null) ui.storeDownloads?.let { q -> q.tasks.find { it.id == id }?.let { q.retry(it) } }
        }
        action.startsWith("downloads.remove:") -> {
            val id = action.removePrefix("downloads.remove:").toLongOrNull()
            if (id != null) ui.storeDownloads?.let { q -> q.tasks.find { it.id == id }?.let { q.remove(it) } }
        }
        action.startsWith("downloads.deps:") -> {
            val modId = action.removePrefix("downloads.deps:")
            val mod = ui.state.optJSONArray("mods").objects().find { it.optString("id") == modId }
            if (mod != null) {
                val missingObj = JSONObject()
                mod.optJSONArray("dependencies").objects()
                    .filter { it.optString("status") in setOf("missing", "outdated") }
                    .forEach { dep ->
                        val name = dep.optString("name")
                        if (name.isNotBlank()) missingObj.put(name, dep.optString("requiredVersion"))
                    }
                if (missingObj.length() > 0) rustLib.overlayMissingDeps = missingObj
            }
        }
        else -> return false
    }
    return true
}
