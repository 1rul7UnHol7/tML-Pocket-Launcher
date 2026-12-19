package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import app.com.tmlpocket.R
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun SteamCloudImportSheet(
    ui: LauncherUi,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(4.dp)
    val scope = rememberCoroutineScope()
    val queue = LocalStoreDownloads.current
    val gameRunning = ui.state.optBoolean("gameRunning")

    var activeTab by rememberSaveable { mutableStateOf("worlds") } // "worlds" | "players" | "mods"
    var loading by remember { mutableStateOf(true) }
    var importing by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    var resultMsg by remember { mutableStateOf("") }

    var worlds by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var players by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var subscribedMods by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var diagnostics by remember { mutableStateOf<List<String>>(emptyList()) }

    val installedModIds = remember(ui.state) {
        ui.state.optJSONArray("mods").objects()
            .mapTo(mutableSetOf()) { it.optString("id").lowercase(Locale.ROOT) }
    }

    val selectedCloudKeys = remember { mutableStateMapOf<String, JSONObject>() }
    val selectedModIds = remember { mutableStateMapOf<String, JSONObject>() }

    fun cloudKey(item: JSONObject) = "${item.optInt("appId")}:${item.optString("filename")}"
    fun cloudFamily(item: JSONObject) = Triple(
        item.optInt("appId"), item.optString("kind"), item.optString("filename").replace('\\', '/').substringBeforeLast('.'),
    )

    val families = remember(worlds, players) { (worlds + players).groupBy(::cloudFamily) }

    fun loadCloud() {
        scope.launch {
            loading = true
            errorMsg = ""
            diagnostics = emptyList()
            try {
                val data = ui.request("steam.cloud.list", JSONObject()) as JSONObject
                worlds = data.optJSONArray("worlds").objects()
                players = data.optJSONArray("players").objects()
                subscribedMods = data.optJSONArray("subscribedMods").objects()
                    .filter { it.optString("id").isNotBlank() }
                    .distinctBy { it.optString("id") }
                selectedModIds.keys.retainAll(subscribedMods.map { it.optString("id") }.toSet())
                val selected = selectedCloudKeys.values.mapTo(hashSetOf(), ::cloudFamily)
                selectedCloudKeys.clear()
                (worlds + players).filter { cloudFamily(it) in selected }.forEach { selectedCloudKeys[cloudKey(it)] = it }
                diagnostics = data.optJSONArray("diagnostics").storeStrings()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMsg = e.message ?: ui.t("读取 Steam Cloud 列表失败")
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { loadCloud() }

    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    LauncherPopup(onClose, LauncherPopupKind.SteamCloud) {
        Column(Modifier.fillMaxSize().background(Color(0xff101923))
            .border(1.dp, Color(0xff37536b), RoundedCornerShape(6.dp))) {
            Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xff234563), Color(0xff192634))))
                .padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.steam_icon), null, Modifier.size(24.dp), tint = Color.White)
                Text("Steam Cloud", Modifier.weight(1f).padding(start = 9.dp), fontWeight = FontWeight.SemiBold,
                    color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = ::loadCloud, enabled = !loading && !importing, modifier = Modifier.size(42.dp)) {
                    StoreIcon("refresh", label = ui.t("刷新"))
                }
                IconButton(onClick = onClose, modifier = Modifier.size(42.dp)) {
                    StoreIcon("close", Modifier.size(21.dp), ui.t("关闭"))
                }
            }
            Row(Modifier.fillMaxWidth().background(Color(0xff192634)).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
                CloudTab(ui.t("世界"), worlds.size, activeTab == "worlds") { activeTab = "worlds" }
                CloudTab(ui.t("角色"), players.size, activeTab == "players") { activeTab = "players" }
                CloudTab(ui.t("订阅模组"), subscribedMods.size, activeTab == "mods") { activeTab = "mods" }
            }
            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (activeTab != "mods" && !gameRunning) {
                    Text(ui.t("单向导入（Steam Cloud → 本机）。覆盖同名文件前将自动创建本地备份。"),
                        fontSize = 11.sp, lineHeight = 15.sp, color = colors.onSurfaceVariant)
                }

                if (gameRunning && activeTab != "mods") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(colors.errorContainer, shape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ui.t("游戏正在运行：请先关闭游戏再导入云端世界或角色（订阅模组仍可加入下载队列）。"),
                            fontSize = 12.sp,
                            color = colors.onErrorContainer,
                        )
                    }
                }

                if (resultMsg.isNotEmpty() || errorMsg.isNotEmpty() || diagnostics.isNotEmpty()) {
                    Column(Modifier.heightIn(max = 52.dp).verticalScroll(rememberScrollState())) {
                        if (resultMsg.isNotEmpty()) {
                            Text(resultMsg, fontSize = 12.sp, color = colors.primary, fontWeight = FontWeight.Medium)
                        }
                        if (errorMsg.isNotEmpty()) {
                            Text(errorMsg, fontSize = 12.sp, color = colors.error)
                        }
                        if (diagnostics.isNotEmpty()) {
                            Text(
                                diagnostics.joinToString(" · "),
                                fontSize = 11.sp,
                                color = colors.error,
                            )
                        }
                    }
                }
                when {
                    loading -> {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                                Text(ui.t("正在读取 Steam Cloud 与订阅列表…"), fontSize = 12.sp, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    activeTab == "mods" -> {
                        if (subscribedMods.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(ui.t("未找到已订阅的 tModLoader 创意工坊模组。"), fontSize = 13.sp, color = colors.onSurfaceVariant)
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(5),
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                                contentPadding = PaddingValues(vertical = 2.dp),
                            ) {
                                items(subscribedMods, key = { it.getString("id") }) { mod ->
                                    val id = mod.getString("id")
                                    val name = mod.optJSONObject("keyValues")?.optString("name").orEmpty()
                                    val title = stripTerrariaAndBbCode(mod.optString("title")).ifBlank { name.ifBlank { id } }
                                    val installed = name.isNotBlank() && name.lowercase(Locale.ROOT) in installedModIds
                                    CloudModTile(title, mod.optString("previewUrl").ifBlank { mod.optString("bannerUrl") },
                                        if (installed) ui.t("已安装") else null, selectedModIds.containsKey(id)) { checked ->
                                        if (checked) selectedModIds[id] = mod else selectedModIds.remove(id)
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val list = if (activeTab == "worlds") worlds else players
                        if (list.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text(
                                    ui.t(if (activeTab == "worlds") "Steam Cloud 中未找到世界文件（.wld / .twld）。" else "Steam Cloud 中未找到角色文件（.plr / .tplr）。"),
                                    fontSize = 13.sp,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                list.forEach { file ->
                                    val key = cloudKey(file)
                                    val checked = selectedCloudKeys.containsKey(key)
                                    val leaf = File(file.optString("filename").replace('\\', '/')).name
                                    val ts = file.optLong("timestamp")
                                    val dateStr = if (ts > 0) dateFmt.format(Date(ts * 1000L)) else ""
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(shape)
                                            .background(if (checked) Color(0xff1c4663) else Color(0xff1b2b3b))
                                            .border(1.dp, if (checked) steamBlue else Color.Transparent, shape)
                                            .toggleable(checked, enabled = !importing, role = Role.Checkbox) {
                                                val checkedNow = it
                                                for (member in families.getValue(cloudFamily(file))) {
                                                    if (checkedNow) selectedCloudKeys[cloudKey(member)] = member
                                                    else selectedCloudKeys.remove(cloudKey(member))
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = null,
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(leaf, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                SettingsBadge(file.optString("appName", "Terraria"))
                                            }
                                            Text(
                                                listOf(librarySize(file.optLong("fileSize")), dateStr).filter(String::isNotBlank).joinToString(" · "),
                                                fontSize = 11.sp,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

            }
            HorizontalDivider(color = Color(0xff345169))

            // Footer actions
            Row(
                Modifier.fillMaxWidth().background(Color(0xff192634)).padding(horizontal = 10.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (activeTab == "mods") {
                    val uninstalledMods = subscribedMods.filter { mod ->
                        val internalName = mod.optJSONObject("keyValues")?.optString("name").orEmpty()
                        internalName.isBlank() || internalName.lowercase(Locale.ROOT) !in installedModIds
                    }
                    val targetBatch = if (uninstalledMods.isNotEmpty()) uninstalledMods else subscribedMods
                    val allSelected = targetBatch.isNotEmpty() && targetBatch.all { selectedModIds.containsKey(it.optString("id")) }
                    TextButton(
                        onClick = {
                            if (allSelected) selectedModIds.clear()
                            else targetBatch.forEach { selectedModIds[it.optString("id")] = it }
                        },
                        enabled = subscribedMods.isNotEmpty() && !loading,
                    ) {
                        Text(ui.t(if (allSelected) "取消全选" else "全选模组"), fontSize = 12.sp)
                    }
                    CloudAction(
                        onClick = {
                            val chosen = selectedModIds.values.toList()
                            chosen.forEach { mod ->
                                val id = mod.optString("id")
                                val title = stripTerrariaAndBbCode(mod.optString("title")).ifBlank { id }
                                queue.enqueue(
                                    "workshop.download",
                                    params("appId" to 1281930, "id" to id, "title" to title),
                                    title,
                                    "tModLoader 创意工坊",
                                )
                            }
                            selectedModIds.clear()
                            resultMsg = ui.t("已将 {count} 个订阅模组加入下载队列。").replace("{count}", chosen.size.toString())
                            ui.notify(resultMsg)
                        },
                        enabled = selectedModIds.isNotEmpty() && !loading,
                    ) {
                        Text("${ui.t("加入下载队列")} (${selectedModIds.size})", fontSize = 12.sp)
                    }
                } else {
                    val currentList = if (activeTab == "worlds") worlds else players
                    TextButton(
                        onClick = {
                            val allSelected = currentList.isNotEmpty() && currentList.all { selectedCloudKeys.containsKey(cloudKey(it)) }
                            if (allSelected) currentList.forEach { selectedCloudKeys.remove(cloudKey(it)) }
                            else currentList.forEach { selectedCloudKeys[cloudKey(it)] = it }
                        },
                        enabled = currentList.isNotEmpty() && !importing && !loading,
                    ) {
                        Text(ui.t("全选当前列表"), fontSize = 12.sp)
                    }
                    CloudAction(
                        onClick = {
                            val filesArr = JSONArray()
                            selectedCloudKeys.values.forEach { filesArr.put(it) }
                            scope.launch {
                                importing = true
                                errorMsg = ""
                                resultMsg = ""
                                try {
                                    val res = ui.request("steam.cloud.import", params("files" to filesArr)) as JSONObject
                                    val imported = res.optInt("imported")
                                    val backedUp = res.optInt("backedUp")
                                    val errs = res.optJSONArray("errors").storeStrings()
                                    selectedCloudKeys.clear()
                                    if (errs.isNotEmpty()) errorMsg = errs.joinToString("\n")
                                    if (imported > 0 || errs.isEmpty()) {
                                        resultMsg = ui.t("已导入 {count} 个云存档（自动备份 {backup} 个原有文件）。")
                                            .replace("{count}", imported.toString())
                                            .replace("{backup}", backedUp.toString())
                                        ui.notify(resultMsg)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    errorMsg = e.message ?: ui.t("云存档导入失败")
                                } finally {
                                    importing = false
                                }
                            }
                        },
                        enabled = selectedCloudKeys.isNotEmpty() && !importing && !gameRunning && !loading,
                    ) {
                        Text(
                            if (importing) ui.t("正在导入…") else "${ui.t("导入所选存档")} (${selectedCloudKeys.size})",
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudTab(label: String, count: Int, active: Boolean, onClick: () -> Unit) {
    val ink = if (active) steamBlue else MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.selectable(active, role = Role.Tab, onClick = onClick)
        .background(if (active) Color(0xff203950) else Color.Transparent).width(IntrinsicSize.Max)) {
        Row(Modifier.height(35.dp).padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
            Text(count.toString(), color = ink, fontSize = 11.sp)
        }
        Spacer(Modifier.fillMaxWidth().height(2.dp).background(if (active) steamBlue else Color.Transparent))
    }
}

@Composable
private fun CloudModTile(title: String, preview: String, installed: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Column(Modifier.fillMaxWidth().clip(shape)
        .background(if (checked) Color(0xff1c4663) else Color(0xff213346))
        .border(if (checked) 2.dp else 1.dp, if (checked) steamBlue else Color(0xff30475c), shape)
        .toggleable(checked, role = Role.Checkbox, onValueChange = onChange)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.65f).background(Color(0xff162534)), contentAlignment = Alignment.Center) {
            StoreImage(preview, null, Modifier.fillMaxSize()) {
                StoreIcon("mod", Modifier.size(22.dp), color = Color(0xff68869f))
            }
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(17.dp)
                .background(if (checked) steamBlue else Color(0xb3101923), RoundedCornerShape(3.dp))
                .border(1.dp, if (checked) steamBlue else Color(0xbbe1eaf2), RoundedCornerShape(3.dp)),
                contentAlignment = Alignment.Center) {
                if (checked) Icon(painterResource(R.drawable.launcher_check), null, Modifier.size(15.dp), tint = Color(0xff0b2134))
            }
            if (installed != null) Text(installed, Modifier.align(Alignment.BottomStart).background(Color(0xeb132a2b))
                .padding(horizontal = 4.dp, vertical = 1.dp), color = Color(0xfface28a), fontSize = 10.sp,
                lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(title, Modifier.padding(horizontal = 6.dp, vertical = 5.dp), color = Color(0xffe5edf5),
            fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium,
            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CloudAction(onClick: () -> Unit, enabled: Boolean, content: @Composable RowScope.() -> Unit) {
    val fill = if (enabled) listOf(Color(0xff087fac), Color(0xff2259bc)) else listOf(Color(0xff283c4d), Color(0xff283c4d))
    CompositionLocalProvider(LocalContentColor provides if (enabled) Color.White else Color(0xff95a8b7)) {
        Row(Modifier.clip(RoundedCornerShape(3.dp)).background(Brush.horizontalGradient(fill))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            StoreIcon("download", Modifier.size(16.dp))
            content()
        }
    }
}
