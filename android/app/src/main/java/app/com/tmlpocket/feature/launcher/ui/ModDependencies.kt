package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.com.tmlpocket.feature.mods.ModRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal data class WorkshopDependency(
    val name: String,
    val title: String = name,
    val workshopId: String = "",
    val minimumVersion: String = "",
) {
    fun args() = params("appId" to 1281930, "title" to title).apply {
        if (name.isNotBlank()) put("expectedMod", name)
        if (workshopId.isNotBlank()) put("id", workshopId)
        if (minimumVersion.isNotBlank()) put("minimumVersion", minimumVersion)
    }

    fun satisfiedBy(version: String?) = version != null &&
        (minimumVersion.isBlank() || ModRepository.versionAtLeast(version, minimumVersion))
}

/** Steam can list the same requirement both as a child ID and as Name@version. */
internal fun mergeDependencies(children: List<WorkshopDependency>, references: String, parent: String): List<WorkshopDependency> {
    val result = linkedMapOf<String, WorkshopDependency>()
    children.forEach { child ->
        result[child.name.lowercase().ifBlank { "#${child.workshopId}" }] = child
    }
    references.split(',').forEach { reference ->
        val name = reference.substringBefore('@').trim()
        if (name.isEmpty() || name.equals(parent, true)) return@forEach
        val required = reference.substringAfter('@', "").trim()
        val key = name.lowercase()
        val dep = result[key] ?: WorkshopDependency(name)
        result[key] = if (required.isNotEmpty() && ModRepository.versionAtLeast(required, dep.minimumVersion))
            dep.copy(minimumVersion = required) else dep
    }
    return result.values.toList()
}

internal fun JSONObject.asDependency() = WorkshopDependency(
    name = getString("name"), title = optString("title").ifBlank { getString("name") },
    minimumVersion = optString("requiredVersion"),
)

internal fun StoreDownloads.pendingDependency(dep: WorkshopDependency): StoreTask? =
    matching("workshop.download", dep.args()) ?: tasks.find { task ->
        task.method == "workshop.download" && task.args.optInt("appId") == 1281930 &&
            (task.active || task.status == "paused") && task.instance == activeInstance &&
            dep.name.isNotEmpty() && task.args.optString("expectedMod").equals(dep.name, true) &&
            (dep.workshopId.isBlank() || !task.args.has("id") || task.args.optString("id") == dep.workshopId)
    }

@Composable
internal fun DependencyDialog(
    ui: LauncherUi,
    dependencies: List<WorkshopDependency>,
    message: String,
    close: () -> Unit,
    downloadParent: (() -> Unit)? = null,
) {
    val queue = LocalStoreDownloads.current
    val instance = ui.state.optString("activeInstance")
    val scope = rememberCoroutineScope()
    var detail by remember(instance) { mutableStateOf<ModDetailTarget?>(null) }
    var resolving by remember(instance) { mutableStateOf<WorkshopDependency?>(null) }
    var error by remember(instance) { mutableStateOf("") }
    val mods = ui.state.optJSONArray("mods")
    val local = remember(mods) { mods.objects().filter { it.libraryString("error").isBlank() }.associateBy { it.optString("id").lowercase() } }
    fun installed(dep: WorkshopDependency) = local[dep.name.lowercase()]?.optString("version")
    val needed = dependencies.filterNot { it.satisfiedBy(installed(it)) }
    fun open(dep: WorkshopDependency) {
        error = ""
        resolving = dep
        scope.launch {
            try {
                val id = dep.workshopId.ifBlank {
                    val candidate = params("id" to dep.name, "loader" to ui.state.libraryString("tml"))
                    val found = ui.request("workshop.checkMods", params("mods" to JSONArray().put(candidate))) as JSONObject
                    found.optJSONObject(dep.name)?.optString("id").orEmpty()
                }
                check(id.matches(Regex("[0-9]{1,20}"))) { ui.t("Could not find a unique Workshop match for the dependency: {detail}").replace("{detail}", dep.name) }
                if (ui.state.optString("activeInstance") == instance) {
                    detail = ModDetailTarget(workshopId = id, dependency = dep.copy(workshopId = id))
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = ui.t(e.message ?: "Failed to load Workshop item. Please retry.") }
            finally { resolving = null }
        }
    }
    fun finish() {
        close()
        if (instance == ui.state.optString("activeInstance")) downloadParent?.invoke()
    }
    LauncherAlertDialog(
        onDismissRequest = close,
        title = { Text(ui.t(if (downloadParent != null) "Required Mods" else "Required mods are missing")) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(message)
                dependencies.forEach { dep ->
                    val version = installed(dep)
                    val pending = queue.pendingDependency(dep)
                    val status = when {
                        dep.satisfiedBy(version) -> "Installed"
                        pending?.status == "paused" -> "Paused"
                        pending != null -> "Already in downloads"
                        version != null -> "Outdated"
                        else -> "Missing"
                    }
                    Row(Modifier.fillMaxWidth().clickable(enabled = resolving == null) { open(dep) }
                        .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(stripTerrariaAndBbCode(dep.title).ifBlank { dep.name.ifEmpty { dep.workshopId } } + " ↗",
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            if (dep.minimumVersion.isNotBlank()) Text(ui.t("Requires {version} or later").replace("{version}", dep.minimumVersion),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (resolving == dep) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text(ui.t(status), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            StoreAction(primary = true, onClick = {
                if (instance != ui.state.optString("activeInstance")) return@StoreAction
                for (dep in needed) {
                    val task = queue.pendingDependency(dep)
                    if (task?.status == "paused") queue.retry(task)
                    else if (task == null && queue.enqueue("workshop.download", dep.args(), dep.title, "tModLoader Workshop") == null)
                        return@StoreAction
                }
                finish()
            }) { Text(ui.t(when { needed.isNotEmpty() -> "Download all"; downloadParent != null -> "Download and install"; else -> "Close" })) }
        },
        dismissButton = {
            if (needed.isNotEmpty()) StoreAction(onClick = { finish() }) {
                Text(ui.t(if (downloadParent == null) "Not now" else "Download this mod only"))
            }
        },
    )
    detail?.let { ModDetailSheet(ui, it, onClose = { detail = null }) }
}
