package app.com.tmlpocket.feature.launcher.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.installation.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class WorldCard(val entry: SaveEntry, val name: String, val icon: Bitmap?, val header: WorldHeader?,
                             val date: String, val mod: File?, val difficulty: String)
private enum class WorldAction { Map, Rename, Delete }

private fun worldCard(entry: SaveEntry, content: File?, cache: File?): WorldCard {
    val art = SavePreviewReader.read(entry.file, content, cache)
    val h = try { WorldFile.read(entry.file) } catch (_: Exception) { null }
    val mod = File(entry.file.parentFile, entry.name + ".twld").takeIf { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
    val difficulty = try { mod?.let(WorldMods::difficulty) } catch (_: Exception) { null }
    val date = h?.created?.let { SimpleDateFormat("yyyy/M/d", Locale.ROOT).format(Date(it)) } ?: "—"
    return WorldCard(entry, h?.name ?: art.name, art.icon, h, date, mod,
        difficulty ?: listOf("经典", "专家", "大师", "旅行").getOrNull(h?.mode ?: -1) ?: "—")
}

@Composable
internal fun WorldCards(ui: LauncherUi, content: File?, cache: File?, entries: List<SaveEntry>, editable: Boolean,
                        favorites: Set<String>, setFavorite: (SaveEntry, Boolean) -> Unit,
                        rename: (SaveEntry, String) -> Unit, delete: (SaveEntry) -> Unit) {
    var current by rememberSaveable { mutableStateOf<String?>(null) }
    var dialog by remember(entries) { mutableStateOf<Pair<WorldCard, WorldAction>?>(null) }
    val ordered = remember(entries, favorites) { entries.sortedByDescending { it.fileName in favorites } }
    LibraryList {
        items(ordered, key = { it.fileName }) { entry ->
            val data by produceState<WorldCard?>(null, entry, content, cache) {
                value = withContext(Dispatchers.IO) { worldCard(entry, content, cache) }
            }
            val card = data
            if (card == null) CatalogLoading(entry.name) else {
                val favorite = entry.fileName in favorites
                WorldRow(ui, card, current == entry.fileName, favorite, editable,
                    select = { current = entry.fileName },
                    toggle = { setFavorite(entry, !favorite) },
                    open = { current = entry.fileName; dialog = card to it })
            }
        }
    }
    val (card, action) = dialog ?: return
    val close = { dialog = null }
    when (action) {
        WorldAction.Map -> WorldMapWindow(ui, card.entry, close)
        WorldAction.Rename -> {
            var name by remember(card) { mutableStateOf(card.name) }
            LauncherAlertDialog(onDismissRequest = close, title = { Text(ui.t("重命名")) }, text = {
                OutlinedTextField(name, { if (it.length <= 40) name = it }, singleLine = true,
                    label = { Text(ui.t("世界名称")) }, modifier = Modifier.fillMaxWidth())
            }, dismissButton = { TextButton(onClick = close) { Text(ui.t("取消")) } },
                confirmButton = { Button(enabled = editable && name.isNotBlank() && name.trim() != card.name,
                    onClick = { close(); rename(card.entry, name.trim()) }) { Text(ui.t("确定")) } })
        }
        WorldAction.Delete -> LauncherAlertDialog(onDismissRequest = close,
            icon = { Image(painterResource(R.drawable.player_delete), null, Modifier.size(32.dp)) },
            title = { Text(ui.t("确认删除世界？")) },
            text = { Text("${card.name}  ·  ${card.entry.fileName}\n\n${ui.t("将永久删除世界及其关联存档，此操作无法撤销。")}") },
            dismissButton = { TextButton(onClick = close) { Text(ui.t("取消")) } },
            confirmButton = { Button(enabled = editable, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = { close(); delete(card.entry) }) { Text(ui.t("确认删除")) } })
    }
}

@Composable
private fun WorldRow(ui: LauncherUi, card: WorldCard, selected: Boolean, favorite: Boolean, editable: Boolean,
                     select: () -> Unit, toggle: () -> Unit, open: (WorldAction) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val shape = RoundedCornerShape(11.dp)
    val h = card.header
    val size = when (h?.width) { 4200 -> "小"; 6400 -> "中"; 8400 -> "大"; null -> "—"; else -> "自定义" }
    Surface(Modifier.fillMaxWidth().clip(shape).clickable(onClick = select).semantics { this.selected = selected }, shape = shape,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outlineVariant),
        color = if (selected) lerp(cs.surface, cs.primary, .07f) else cs.surface) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 7.dp)) {
            val compact = maxWidth < 625.dp
            val identity: @Composable RowScope.() -> Unit = {
                Column(Modifier.weight(42f).padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text((if (selected) "✓ " else "") + card.name, fontWeight = FontWeight.Bold, fontSize = if (compact) 12.sp else 15.sp,
                        maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(5.dp))
                    if (card.icon == null) Icon(painterResource(R.drawable.launcher_wallpaper), null, Modifier.size(46.dp))
                    else Image(card.icon.asImageBitmap(), ui.t("世界预览"), Modifier.size(if (compact) 48.dp else 57.dp), filterQuality = FilterQuality.None)
                }
                VerticalDivider(Modifier.height(72.dp))
                Column(Modifier.weight(40f).padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${ui.t("创建日期")}  ${card.date}", fontSize = 11.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (h == null) Text(ui.t("世界存档已损坏或格式不受支持。"), fontSize = 10.sp, color = cs.error)
                    else Row(Modifier.clip(RoundedCornerShape(6.dp)).background(cs.primary.copy(alpha = .08f))
                        .clickable(enabled = h.seed.isNotEmpty(), role = Role.Button, onClickLabel = ui.t("复制种子")) {
                            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(ui.t("种子"), h.seed))
                            ui.notify(ui.t("已复制种子"))
                        }.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${ui.t("种子")}  ${h.seed.ifEmpty { "—" }}", fontSize = 11.sp, color = cs.primary,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(2) { i ->
                    Column(Modifier.weight(if (i == 0) 18f else 26f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(ui.t(if (i == 0) "难度" else "大小"), fontSize = 10.sp, color = cs.onSurfaceVariant, maxLines = 1)
                        Spacer(Modifier.height(8.dp))
                        Text(ui.t(if (i == 0) card.difficulty else size), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            color = if (i == 0 && card.difficulty in listOf("复仇", "死亡")) cs.error else cs.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val controls: @Composable RowScope.() -> Unit = {
                CardButton(Modifier.weight(if (compact) 16f else 33f), ui.t("地图"), cs.primary, cs.primary.copy(.38f), h != null, { open(WorldAction.Map) }, framed = false) {
                    Image(painterResource(R.drawable.world_map), null, Modifier.size(28.dp))
                }
                VerticalDivider(Modifier.height(72.dp))
                SaveActions(ui, favorite, editable, h?.canRename == true, toggle, { open(WorldAction.Rename) }, { open(WorldAction.Delete) })
            }
            if (compact) Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = identity)
                HorizontalDivider(Modifier.padding(vertical = 5.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = controls)
            } else Row(Modifier.fillMaxWidth().heightIn(min = 99.dp), verticalAlignment = Alignment.CenterVertically) {
                identity(); VerticalDivider(Modifier.height(72.dp)); controls()
            }
        }
    }
}
