package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun LibraryInstances(ui: LauncherUi) {
    val versions = ui.state.optJSONArray("installedVersions").objects().associate { it.getString("id") to it.optString("version") }
    val entries = ui.state.optJSONArray("instances").objects()
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    val ready = !ui.state.optBoolean("busy")
    val scope = rememberCoroutineScope()
    LibraryList {
        item { LibraryActions {
            LibraryButton(ui.t("创建实例"), ready) { editId = ""; name = "" }
            LibraryButton(ui.t("存档备份")) { ui.navigate("backups") }
        } }
        items(entries, key = { it.getString("id") }) { entry ->
            val id = entry.getString("id")
            val title = entry.optString("name").let { if (id == "default") ui.t(it) else it }
            val active = entry.optBoolean("active")
            val archived = entry.optBoolean("archived")
            val editable = ready && !entry.optBoolean("deleting")
            val detail = listOfNotNull(versions[entry.libraryString("versionId")] ?: ui.state.libraryString("tml").takeIf { active },
                ui.t("当前实例").takeIf { active }, ui.t("已归档").takeIf { archived }).joinToString(" · ")
            LibraryCard(title, detail) {
                LibraryActions {
                    if (!active && !archived) LibraryButton(ui.t("切换实例"), editable) { ui.action("instances.select", params("id" to id)) }
                    LibraryButton(ui.t("重命名"), editable) { editId = id; name = entry.optString("name") }
                    if (id != "default") {
                        LibraryButton(ui.t(if (archived) "取消归档" else "归档实例"), editable) {
                            ui.action("instances.archive", params("id" to id, "archived" to !archived))
                        }
                        LibraryConfirm(ui, if (entry.optBoolean("deleting")) "继续删除" else "删除实例", title, ui.t("将永久删除此实例的角色、世界、模组、设置及实例内备份。"), ready) {
                            ui.action("instances.delete", params("id" to id))
                        }
                    }
                }
            }
        }
    }
    editId?.let { id ->
        val label = ui.t(if (id.isEmpty()) "创建实例" else "重命名")
        LauncherAlertDialog(onDismissRequest = { editId = null }, title = { Text(label) },
            text = { LibraryField(ui.t("实例名称"), name) { name = it } },
            confirmButton = { Button(enabled = ready && name.isNotBlank(), onClick = {
                scope.launch { ui.libraryCall {
                    ui.request(if (id.isEmpty()) "instances.create" else "instances.rename", params("id" to id, "name" to name.trim()))
                    editId = null
                } }
            }) { Text(label) } },
            dismissButton = { TextButton(onClick = { editId = null }) { Text(ui.t("取消")) } })
    }
}

@Composable
internal fun LibraryBackups(ui: LauncherUi) {
    var revision by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<JSONObject>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var export by remember { mutableStateOf<JSONObject?>(null) }
    var exportCurrent by rememberSaveable { mutableStateOf(false) }
    val ready = !ui.state.optBoolean("busy") && !loading
    val scope = rememberCoroutineScope()
    fun run(method: String, arguments: JSONObject = JSONObject()) {
        scope.launch { ui.libraryCall {
            ui.request(method, arguments)
            revision++
        } }
    }
    LaunchedEffect(revision) {
        loading = true
        error = ""
        try {
            entries = (ui.request("backups.list") as org.json.JSONArray).objects()
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (e: Exception) { error = e.localizedMessage.orEmpty() }
        finally { loading = false }
    }
    LibraryList {
        item {
            LibraryActions {
                LibraryButton(ui.t("备份角色和世界"), ready) { run("backups.create") }
                LibraryButton(ui.t("导出备份"), ready) { exportCurrent = true }
                LibraryImportButton(ui, "backup-import", "导入备份") { revision++ }
                LibraryButton(ui.t("刷新"), ready) { revision++ }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(ui.t(error), color = MaterialTheme.colorScheme.error)
            if (entries?.isEmpty() == true) Text(ui.t("还没有存档备份"))
        }
        items(entries.orEmpty(), key = { it.getString("id") }) { entry ->
            val id = params("id" to entry.getString("id"))
            val title = DateFormat.getDateTimeInstance().format(Date(entry.optLong("created")))
            LibraryCard(title, librarySize(entry.optLong("size"))) {
                LibraryActions {
                    LibraryConfirm(ui, "恢复存档", title, ui.t("恢复会替换当前角色和世界，并先备份当前存档。"), ready) { run("backups.restore", id) }
                    LibraryButton(ui.t("导出"), ready) { export = entry }
                    LibraryConfirm(ui, "删除备份", title, ui.t("确定删除这份备份？"), ready) { run("backups.delete", id) }
                }
            }
        }
    }
    if (exportCurrent) {
        LibraryFilePicker(ui, "backup-export", { exportCurrent = false }) { _, destination ->
            ui.request("backups.exportCurrent", destination)
            ui.notify(ui.t("存档备份已导出。"))
            revision++
        }
    }
    export?.let { backup ->
        LibraryFilePicker(ui, "backup-export", { export = null }, backup.getString("name") + ".zip") { _, destination ->
            ui.request("backups.export", destination.put("id", backup.getString("id")))
            ui.notify(ui.t("存档备份已导出。"))
        }
    }
}
