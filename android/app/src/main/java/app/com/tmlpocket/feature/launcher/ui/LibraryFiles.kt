package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val importKinds = listOf(
    "terraria-steam" to "Steam ZIP", "terraria-gog" to "GOG Linux .sh", "tml" to "tModLoader ZIP",
    "mod" to "游戏模组", "texture" to "材质包 · ZIP", "pack" to "模组包 · JSON", "patch" to "补丁 · JSON / CS / TMLPATCH",
    "backup-import" to "导入备份",
)

private fun isTerrariaImport(kind: String) = kind == "terraria" || kind == "terraria-steam" || kind == "terraria-gog"

private fun LauncherUi.fileOperationReady(kind: String) =
    if (isTerrariaImport(kind)) terrariaResourceReady else !state.optBoolean("busy")

@Composable
internal fun LibraryImports(ui: LauncherUi) {
    LibraryList {
        items(importKinds, key = { it.first }) { (kind, label) ->
            LibraryImportButton(ui, kind, label)
        }
    }
}

@Composable
internal fun LibraryImportMenu(ui: LauncherUi) {
    val t = ui::t
    var choosing by rememberSaveable { mutableStateOf(false) }
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    val liquid = LocalLauncherSkin.current == "liquid"
    val enabled = !ui.state.optBoolean("busy")
    if (liquid) {
        val colors = MaterialTheme.colorScheme
        val dark = colors.background.luminance() < .45f
        val input = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val shape = androidx.compose.foundation.shape.CircleShape
        Box(
            Modifier
                .height(40.dp)
                .graphicsLayer { alpha = if (enabled) 1f else .5f }
                .launcherGlass(GlassRole.TopBar, 28.dp, capsule = true)
                .background(colors.primary.copy(alpha = if (dark) .24f else .14f), shape)
                .then(if (enabled) Modifier.launcherGlassPress(28.dp, capsule = true) else Modifier)
                .clickable(input, null, enabled, role = Role.Button) { choosing = true }
                .padding(horizontal = 15.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(painterResource(R.drawable.launcher_download), null, Modifier.size(15.dp), tint = colors.primary)
                Text(t("导入"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.primary)
            }
        }
    } else {
        FilledTonalButton(onClick = { choosing = true }, enabled = enabled,
            contentPadding = PaddingValues(horizontal = 16.dp)) {
            Icon(painterResource(R.drawable.launcher_download), null, Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
            Text(t("导入"), fontSize = 12.sp)
        }
    }
    if (choosing) LauncherImportScreen({ choosing = false }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val padding = when {
                maxWidth < 346.dp -> 12.dp
                maxWidth < 500.dp -> 24.dp
                else -> 29.dp
            }
            val columns = 2
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("导入"), Modifier.weight(1f), fontSize = 21.sp,fontWeight = FontWeight.Bold)
                    IconButton(onClick = { choosing = false }, modifier = Modifier.size(40.dp)) {
                        Icon(painterResource(R.drawable.launcher_close), t("关闭"), Modifier.size(16.dp))
                    }
                }
                Text(t("选择要导入的文件类型。"), Modifier.padding(top = 15.dp,bottom = 3.dp),
                    fontSize = 12.sp,lineHeight = 20.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
                val options = listOf(
                    Triple("mod", "导入模组", "本地 .tmod 文件，可多选"),
                    Triple("texture", "导入材质", "Terraria 材质包 ZIP"),
                    Triple("pack", "导入整合包", "启动器模组包清单 JSON"),
                    Triple("save", "导入存档", "角色、地图、ZIP 或文件夹"),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (id,title,detail) ->
                                LauncherButton(onClick = { choosing = false; kind = id }, modifier = Modifier.weight(1f),
                                    cornerRadius = 20.dp,
                                    contentPadding = PaddingValues(horizontal = 14.dp,vertical = 10.dp)) {
                                    Icon(painterResource(R.drawable.launcher_folder), null, Modifier.size(20.dp))
                                    Column(Modifier.weight(1f).heightIn(min = 56.dp).padding(start = 5.dp),verticalArrangement = Arrangement.Center) {
                                        Text(t(title),fontSize = 13.sp,lineHeight = 20.sp,fontWeight = FontWeight.SemiBold)
                                        Text(t(detail),fontSize = 11.sp,lineHeight = 17.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
    kind?.let { selected -> LibraryImportPicker(ui,selected,{ kind = null }) {} }
}

@Composable
internal fun LibraryImportButton(ui: LauncherUi, kind: String, label: String = "导入", onComplete: () -> Unit = {}) {
    val t = ui::t
    var show by rememberSaveable { mutableStateOf(false) }
    LibraryButton(t(label), ui.fileOperationReady(kind)) { show = true }
    var showSteam by rememberSaveable { mutableStateOf(false) }
    if (show) LibraryImportPicker(ui,kind,{ show = false }) {
        if (kind == "terraria-steam") showSteam = true
        onComplete()
    }
    if (showSteam) LauncherAlertDialog(onDismissRequest = { showSteam = false }, title = { Text(t("Steam 资源已导入")) },
        text = { Text(t("启动前需要登录拥有 Terraria 的 Steam 账户。每次启动都会在线验证游戏所有权。")) },
        confirmButton = { Button(onClick = { showSteam = false; ui.navigate("steam") }) { Text(t("前往 Steam")) } },
        dismissButton = { TextButton(onClick = { showSteam = false }) { Text(t("关闭")) } })
}

@Composable
internal fun LibraryImportPicker(ui: LauncherUi, kind: String, dismiss: () -> Unit, onComplete: () -> Unit) {
    val t = ui::t
    val queue = LocalStoreDownloads.current
    val instance = rememberSaveable(kind) { ui.state.optString("activeInstance") }
    LibraryFilePicker(ui, kind, dismiss) { files, _ ->
        if (kind == "save") {
            ui.request("saves.import", params("instance" to instance, "files" to files))
            ui.saveImportRevision++
        } else if (kind == "backup-import") ui.request("backups.import", params("files" to files))
        else {
            val result = ui.request("import", params("kind" to kind, "files" to files))
            if (kind == "pack") {
                val installed = ui.state.optJSONArray("mods").objects()
                    .filter { it.isNull("error") || it.optString("error").isBlank() }
                    .map { it.getString("id").lowercase() }.toSet()
                for (id in (result as JSONArray).storeStrings().distinctBy { it.lowercase() }) {
                    if (id.lowercase() !in installed)
                        queue.enqueue("workshop.download", params("appId" to 1281930, "expectedMod" to id, "title" to id), id, t("tModLoader 创意工坊"))
                }
            }
        }
        if (kind != "terraria-steam") ui.notify(t(when (kind) {
            "save" -> "存档已导入。"
            "backup-import" -> "存档备份已导入。"
            "terraria-gog" -> "GOG 资源已导入并校验，无需登录即可启动。"
            "vulkan-driver" -> "Vulkan 驱动已导入并设为当前驱动。"
            else -> "文件已导入并校验。"
        }))
        onComplete()
    }
}

@Composable
internal fun LibraryFilePicker(
    ui: LauncherUi,
    kind: String,
    onDismiss: () -> Unit,
    suggestedName: String = "",
    chooseDirectory: Boolean = false,
    onChoose: suspend (files: JSONArray, destination: JSONObject) -> Unit,
) {
    SharedFilePicker(kind, onDismiss, suggestedName, chooseDirectory,
        language = ui.language, t = ui::t, granted = ui.state.optBoolean("storageGranted"),
        rootsRequest = { ui.request("files.roots") as JSONObject },
        listRequest = { request ->
            if (kind == "save") request.put("kind", "backup-import")
            ui.request("files.list", request) as JSONObject
        },
        requestPermission = { ui.action("files.permission") }, ready = ui.fileOperationReady(kind),
        operationMessage = ui.state.libraryString("message"), importRunning = ui.operationRunning("import"),
        cancelTask = { if (isTerrariaImport(kind)) ui.action("cancel", params("operation" to "import")) else ui.action("cancel") },
        onChoose = onChoose)
}

@Composable
internal fun SharedFilePicker(
    kind: String, onDismiss: () -> Unit, suggestedName: String = "", chooseDirectory: Boolean = false,
    language: String, t: (String) -> String, granted: Boolean,
    rootsRequest: suspend () -> JSONObject, listRequest: suspend (JSONObject) -> JSONObject,
    requestPermission: () -> Unit, ready: Boolean = true, operationMessage: String = "",
    importRunning: Boolean = false, cancelTask: (() -> Unit)? = null,
    onChoose: suspend (files: JSONArray, destination: JSONObject) -> Unit,
) {
    var root by rememberSaveable(kind) { mutableStateOf("") }
    var path by rememberSaveable(kind) { mutableStateOf("") }
    var query by rememberSaveable(kind) { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("name") }
    var name by rememberSaveable(kind) { mutableStateOf(suggestedName) }
    var offset by remember { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    var access by remember { mutableStateOf<JSONObject?>(null) }
    var listing by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf(false) }
    // Preserve tap order when multiple archives contain the same save.
    var selected by remember(kind) { mutableStateOf<Map<Pair<String, String>, Boolean>>(emptyMap()) }
    val mixed = kind == "backup-import" || kind == "save"
    fun toggle(file: Pair<String, String>, directory: Boolean) {
        when {
            file in selected -> selected = selected - file
            !mixed && kind != "mod" -> selected = mapOf(file to directory)
            selected.size < 100 -> selected = selected + (file to directory)
            else -> error = t("最多可选择 100 项")
        }
    }
    val scope = rememberCoroutineScope()
    val destinationMode = chooseDirectory || kind in listOf("export", "backup-export", "control-layout-folder")
    val needsName = suggestedName.isNotEmpty() || kind == "export"
    fun go(newRoot: String, newPath: String) {
        root = newRoot
        path = newPath
        offset = 0
        query = ""
    }
    LaunchedEffect(granted, revision) {
        try {
            val result = rootsRequest()
            access = result
            val roots = result.optJSONArray("roots").objects()
            val accessible = roots.map { it.optString("id") }.toSet()
            selected = selected.filterKeys { it.first in accessible }
            if (roots.none { it.optString("id") == root }) {
                val preferred = roots.firstOrNull { it.optString("id") == "storage" } ?: roots.firstOrNull()
                go(preferred?.optString("id").orEmpty(), "")
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.localizedMessage.orEmpty() }
    }
    LaunchedEffect(root, path, kind, query, sort, offset, revision) {
        listing = null
        if (root.isEmpty()) return@LaunchedEffect
        error = ""
        if (query.isNotEmpty()) delay(200)
        try {
            listing = listRequest(params("root" to root, "path" to path, "kind" to kind,
                "query" to query.trim(), "sort" to sort, "offset" to offset))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.localizedMessage.orEmpty() }
    }
    val roots = access?.optJSONArray("roots").objects().map {
        val label = it.optString("label")
        it.optString("id") to if (label.startsWith("外部存储 ")) t("外部存储 {number}").replace("{number}", label.substringAfterLast(' ')) else t(label)
    }
    val locations = if (roots.any { it.first == "storage" }) roots + listOf("@Download" to t("下载目录"), "@Documents" to t("文档目录")) else roots
    val location = if (root == "storage" && path in listOf("Download", "Documents")) "@" + path else root
    var info by rememberSaveable { mutableStateOf(false) }
    val dismissPicker = { if (!pending) onDismiss() }
    val picker: @Composable () -> Unit = {
        val label = t(when (kind) {
            "terraria-steam" -> "Steam 资源 · ZIP"
            "terraria-gog" -> "GOG 安装包 · .sh"
            "image" -> "背景 · PNG / JPG / WebP"
            "vulkan-driver" -> "Vulkan 驱动 · ZIP"
            "save" -> "角色、地图、ZIP 或文件夹"
            "backup-import" -> "导入存档 · ZIP 或文件夹"
            "backup-export" -> "导出存档备份 · ZIP"
            "export" -> "导出模组包 · JSON"
            else -> importKinds.find { it.first == kind }?.second.orEmpty()
        })
        val colors = MaterialTheme.colorScheme
        val rootPath = access?.optJSONArray("roots").objects().find { it.optString("id") == root }?.optString("path").orEmpty()
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t(if (destinationMode) "保存文件" else "选择文件"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(label, Modifier.weight(1f), color = colors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FileIcon(R.drawable.launcher_close, t("关闭"), !pending, onClick = onDismiss)
            }
            val pathBar: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FileChoice(t("存储位置"), location, locations, !pending) {
                        if (it.startsWith('@')) go("storage", it.drop(1)) else go(it, "")
                    }
                    FileIcon(R.drawable.launcher_arrow, t("上一级目录"), path.isNotEmpty() && !pending, reverse = true) {
                        go(root, path.substringBeforeLast('/', ""))
                    }
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        if (path.isEmpty()) Text(t("根目录"), color = colors.onSurfaceVariant, fontSize = 11.sp)
                        val segments = path.split('/').filter { it.isNotEmpty() }
                        segments.forEachIndexed { i, part ->
                            Text("/", color = colors.onSurfaceVariant)
                            Text(part, Modifier.clickable(enabled = !pending) { go(root, segments.take(i+1).joinToString("/")) }
                                .padding(6.dp), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    FileIcon(R.drawable.launcher_info, t("存储说明")) { info = !info }
                    FileIcon(R.drawable.launcher_reset, t("刷新文件"), !pending && listing != null) { revision++ }
                }
            }
            val tools: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompactInputField(t("搜索当前目录"), query, !pending, Modifier.weight(1f)) { query = it; offset = 0 }
                    FileChoice(t("文件排序"), sort,
                        listOf("name" to t("名称"), "modified" to t("最近修改"), "size" to t("文件大小")), !pending) {
                        sort = it; offset = 0
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val viewportWidth = maxWidth + 32.dp
                if (viewportWidth <= 600.dp) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { pathBar(); tools() }
                else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { pathBar() }
                    Box(Modifier.width(if (viewportWidth <= 800.dp) 220.dp else 320.dp)) { tools() }
                }
            }
            if (access?.optBoolean("granted") == false) {
                Row(Modifier.fillMaxWidth().background(colors.secondaryContainer.copy(alpha = .45f), RoundedCornerShape(9.dp)).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(t("需要授权才能浏览手机共享文件"), Modifier.weight(1f), fontSize = 11.sp)
                    LibraryButton(t("授予文件访问权限"), !pending, onClick = requestPermission)
                }
            }
            if (mixed) Text(t(if (kind == "save") "可多选 .plr、.wld 和配套文件。ZIP 或文件夹请另行导入，会覆盖同名存档。"
                else "仅导入 Players 和 Worlds 中的存档，同名文件会被覆盖。"),
                color = colors.onSurfaceVariant, fontSize = 11.sp)
            if (info) Text(listOf(t(access?.libraryString("restricted").orEmpty()),
                if (root == "launcher") t("当前目录：{path}").replace("{path}", rootPath) else "").filter { it.isNotBlank() }.joinToString("\n"),
                color = colors.onSurfaceVariant, fontSize = 11.sp)
            if (error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t(error), Modifier.weight(1f), color = colors.error, fontSize = 12.sp)
                LibraryButton(t("重新读取"), !pending) { revision++ }
            }
            val entries = listing?.optJSONArray("entries").objects()
            val date = remember(language) { DateFormat.getDateInstance(DateFormat.SHORT, Locale.forLanguageTag(language)) }
            val listShape = RoundedCornerShape(12.dp)
            key(root, path, query, sort, offset) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().clip(listShape).border(1.dp, colors.outlineVariant, listShape)) {
                    if (entries.isEmpty()) item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(t(when {
                                error.isNotEmpty() -> "暂时无法显示文件"
                                listing == null -> "正在读取目录…"
                                query.isNotEmpty() -> "当前目录中没有匹配项"
                                else -> "当前目录没有支持的文件"
                            }), fontSize = 13.sp)
                            Text(label + if (kind == "mod") t(" · 可多选，最多 100 个") else "", fontSize = 11.sp)
                        }
                    }
                    items(entries, key = { it.optString("path") }) { entry ->
                        val folder = entry.optBoolean("directory")
                        val entryPath = entry.getString("path")
                        val file = root to entryPath
                        val checked = file in selected
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).background(if (checked) colors.secondaryContainer else Color.Transparent)
                            .clickable(enabled = !pending && (folder || !destinationMode)) {
                                if (folder) go(root, entryPath) else toggle(file, false)
                            }.padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(30.dp,34.dp).background(if (folder) colors.tertiaryContainer else colors.secondaryContainer, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center) {
                                Icon(painterResource(if (folder) R.drawable.launcher_folder else R.drawable.launcher_file), null, Modifier.size(18.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(entry.optString("name"), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val modified = entry.optLong("modified")
                                Text((if (folder) t("文件夹") else librarySize(entry.optLong("size"))) +
                                    if (modified > 0) " · " + date.format(Date(modified)) else "", color = colors.onSurfaceVariant, fontSize = 11.sp)
                            }
                            if (mixed) {
                                Checkbox(checked = checked, onCheckedChange = { toggle(file, folder) },
                                    enabled = !pending && entry.optBoolean("selectable", true),
                                    modifier = Modifier.semantics { contentDescription = entry.optString("name") })
                            }
                            if (folder || (!mixed && checked)) Icon(painterResource(if (folder) R.drawable.launcher_chevron else R.drawable.launcher_check),
                                null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                            else if (!mixed) Text("+", color = colors.onSurfaceVariant)
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
            }
            if (needsName) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t("文件名"), fontSize = 12.sp)
                CompactInputField(t("导出文件名"), name, !pending, Modifier.weight(1f)) { name = it.take(128) }
            }
            val terrariaImport = isTerrariaImport(kind)
            val handlingSelection = pending && (!terrariaImport || importRunning)
            if (handlingSelection && operationMessage.isNotBlank()) Text(t(operationMessage), fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val summary = when {
                    selected.isNotEmpty() -> t("已选 {count} 个").replace("{count}", selected.size.toString())
                    listing != null -> t("{count} 项").replace("{count}", listing?.optInt("total").toString())
                    else -> t("读取中")
                }
                Text(summary, Modifier.weight(1f), color = colors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (selected.isNotEmpty()) FileIcon(R.drawable.launcher_close, t("清空选择"), !pending) { selected = emptyMap() }
                if ((listing?.optInt("total") ?: 0) > 100) {
                    FileIcon(R.drawable.launcher_arrow, t("上一页文件"), !pending && offset > 0, reverse = true) { offset = (offset - 100).coerceAtLeast(0) }
                    FileIcon(R.drawable.launcher_arrow, t("下一页文件"), !pending && listing?.optBoolean("hasMore") == true) { offset += 100 }
                }
                LibrarySurfaceButton(t(if (pending && cancelTask != null) "取消任务" else "取消"), enabled = !pending || (handlingSelection && cancelTask != null), onClick = {
                    if (!pending) onDismiss() else cancelTask?.invoke()
                }, modifier = Modifier.height(38.dp), compact = true)
                Button(enabled = !pending && ready && listing != null &&
                    (if (destinationMode) !needsName || name.isNotBlank() else selected.isNotEmpty()), onClick = {
                        if (pending || !ready) return@Button
                        pending = true
                        scope.launch {
                            try {
                                val files = JSONArray(selected.map { (file, folder) ->
                                    params("root" to file.first, "path" to file.second).apply { if (mixed) put("directory", folder) }
                                })
                                val destination = params("root" to root, "path" to path).apply { if (needsName) put("name", name) }
                                onChoose(files, destination)
                                onDismiss()
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = e.localizedMessage.orEmpty() }
                            finally { pending = false }
                        }
                    }) {
                    val confirm = when {
                        pending -> t("正在处理…")
                        destinationMode -> t("保存到此目录")
                        mixed -> t("导入")
                        kind == "image" -> t("使用此图片")
                        selected.isNotEmpty() -> t("导入 {count} 个文件").replace("{count}", selected.size.toString())
                        else -> t("导入")
                    }
                    Text(confirm, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
    if (destinationMode && kind != "backup-export") LauncherPopup(dismissPicker, LauncherPopupKind.Files, picker)
    else LauncherImportScreen(dismissPicker, picker)
}

@Composable
private fun FileIcon(icon: Int, label: String, enabled: Boolean = true, reverse: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(36.dp)) {
        Icon(painterResource(icon), label, Modifier.size(17.dp).rotate(if (reverse) 180f else 0f))
    }
}

@Composable
private fun FileChoice(label: String, value: String, choices: List<Pair<String,String>>, enabled: Boolean, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.widthIn(min = 100.dp, max = 150.dp)) {
        LibrarySurfaceButton(choices.find { it.first == value }?.second ?: label, enabled = enabled,
            onClick = { open = true }, modifier = Modifier.height(36.dp).semantics { contentDescription = label }, compact = true)
        LauncherSelectMenu(open, { open = false }) {
            choices.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { open = false; change(id) }) }
        }
    }
}

@Composable
internal fun CompactInputField(label: String, value: String, enabled: Boolean, modifier: Modifier, change: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(value, change, modifier.height(38.dp).border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp))
        .semantics { contentDescription = label }.padding(horizontal = 10.dp), enabled = enabled, singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface),
        decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(label, color = colors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
            inner()
        } })
}
