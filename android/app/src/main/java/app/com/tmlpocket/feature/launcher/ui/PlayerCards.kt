package app.com.tmlpocket.feature.launcher.ui

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.installation.*
import app.com.tmlpocket.feature.launcher.MobileControlsSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private data class Card(val player: PlayerCardData, val art: List<Bitmap?>, val labels: List<String>)
private data class Panel(val card: Card, val bank: Int)
private const val RENAME = -1
private const val DELETE = -2
private const val EQUIPMENT = -3
private val containers = listOf("背包", "猪猪存钱罐", "保险箱", "虚空袋", "护卫熔炉")

@Composable
internal fun PlayerCards(ui: LauncherUi, library: PlayerLibrary, entries: List<SaveEntry>, editable: Boolean,
                        favorites: Set<String>, setFavorite: (SaveEntry, Boolean) -> Unit,
                        rename: (SaveEntry,String) -> Unit, delete: (SaveEntry) -> Unit) {
    var current by rememberSaveable { mutableStateOf<String?>(null) }
    var panel by remember(library) { mutableStateOf<Panel?>(null) }
    val ordered = remember(entries, favorites) { entries.sortedByDescending { it.fileName in favorites } }
    LibraryList {
        items(ordered, key = { it.fileName }) { entry ->
            var card by remember(library,entry) { mutableStateOf<Card?>(null) }
            var failed by remember(library,entry) { mutableStateOf(false) }
            LaunchedEffect(library,entry) {
                try {
                    card = withContext(Dispatchers.IO) {
                        val p = library.load(entry)
                        Card(p, library.controls(p), listOf(ui.t("背包")) + library.labels(p).mapIndexed { i, label ->
                            label.ifBlank { ui.t(containers[i+1]) }
                        })
                    }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
            }
            val c = card
            if (c == null) {
                if (failed) LibraryCard(entry.name,ui.t("无法读取角色存档")) else CatalogLoading(entry.name)
            } else {
                val favorite = entry.fileName in favorites
                CharacterRow(ui,c,entry.fileName == current,favorite,editable,
                    select = { current = entry.fileName },
                    toggle = { setFavorite(entry, !favorite) },
                    open = { current = entry.fileName; panel = Panel(c,it) })
            }
        }
    }
    val open = panel ?: return
    val p = open.card.player
    val close = { panel = null }
    when (open.bank) {
        EQUIPMENT -> EquipmentWindow(ui, library, p, close)
        RENAME -> {
            var name by remember(open) { mutableStateOf(p.name) }
            LauncherAlertDialog(onDismissRequest = close, title = { Text(ui.t("重命名")) },
                text = { OutlinedTextField(name,{ if (it.length <= 20) name = it },singleLine = true,
                    label = { Text(ui.t("角色名称")) }, modifier = Modifier.fillMaxWidth()) },
                dismissButton = { TextButton(onClick = close) { Text(ui.t("取消")) } },
                confirmButton = { Button(enabled = editable && name.isNotBlank() && name.trim() != p.name,
                    onClick = { close(); rename(p.entry,name.trim()) }) { Text(ui.t("确定")) } })
        }
        DELETE -> LauncherAlertDialog(onDismissRequest = close,
            icon = { Image(painterResource(R.drawable.player_delete),null,Modifier.padding(end=10.dp).size(32.dp)) },
            title = { Text(ui.t("确认删除角色？")) },
            text = { Text("${p.name}  ·  ${p.entry.fileName}\n\n${ui.t("将永久删除角色及其关联存档，此操作无法撤销。")}") },
            dismissButton = { TextButton(onClick = close) { Text(ui.t("取消")) } },
            confirmButton = { Button(enabled=editable, colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error),
                onClick = { close(); delete(p.entry) }) { Text(ui.t("确认删除")) } })
        else -> StorageWindow(ui,library,open,close)
    }
}

@Composable
private fun Pixel(image: Bitmap?, size: Dp, icon: Int = 0, fallback: String = "?") {
    when {
        image != null -> Image(image.asImageBitmap(),null,Modifier.size(size),contentScale=ContentScale.Fit,filterQuality=FilterQuality.None)
        icon != 0 -> Image(painterResource(icon),null,Modifier.size(size))
        else -> Box(Modifier.size(size), contentAlignment=Alignment.Center) { Text(fallback, fontWeight=FontWeight.Bold, maxLines=1, fontSize=(size.value * .49f).sp) }
    }
}

@Composable
private fun CharacterRow(ui: LauncherUi, card: Card, selected: Boolean, favorite: Boolean, editable: Boolean,
                         select: () -> Unit, toggle: () -> Unit, open: (Int) -> Unit) {
    val p = card.player
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(11.dp)
    Surface(Modifier.fillMaxWidth().clip(shape).clickable(onClick=select).semantics { this.selected = selected },shape=shape,
        border=BorderStroke(if (selected) 2.dp else 1.dp,if (selected) cs.primary else cs.outlineVariant),
        color=if (selected) androidx.compose.ui.graphics.lerp(cs.surface,cs.primary,.07f) else cs.surface) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=5.dp,vertical=7.dp)) {
            val compact = maxWidth < 625.dp
            val identity: @Composable RowScope.() -> Unit = {
                Column(Modifier.weight(34f).clip(shape).clickable(enabled=p.readable, role=Role.Button,
                    onClickLabel=ui.t("查看装备")) { open(EQUIPMENT) },horizontalAlignment=Alignment.CenterHorizontally) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        if (selected) Text("✓ ",color=cs.primary,fontWeight=FontWeight.Bold)
                        Text(p.name,fontWeight=FontWeight.Bold,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(4.dp))
                    if (p.image != null) Image(p.image.asImageBitmap(),null,Modifier.fillMaxWidth(.94f).height(73.dp),contentScale=ContentScale.Fit,filterQuality=FilterQuality.None)
                    else Icon(painterResource(R.drawable.launcher_user),null,Modifier.size(66.dp),tint=cs.onSurfaceVariant)
                    Image(painterResource(R.drawable.player_island),null,Modifier.size(78.dp,17.dp))
                    if (p.readable) Text(ui.t("查看装备") + " ›", color=cs.primary, fontWeight=FontWeight.SemiBold,
                        fontSize=11.sp, lineHeight=15.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
                }
                VerticalDivider(Modifier.height(72.dp))
                Column(Modifier.weight(52f).padding(horizontal=5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        repeat(2) { i ->
                            Row(Modifier.weight(1f).background(Color(0xff26304e),RoundedCornerShape(8.dp)).height(30.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                                CompositionLocalProvider(LocalContentColor provides Color.White) {
                                    Pixel(card.art[i],17.dp,fallback=if (i==0) "♥" else "★")
                                    val value = (if (i==0) p.hp else p.mp).takeIf { it >= 0 }?.toString() ?: "—"
                                    Text(" $value",fontWeight=FontWeight.Bold,fontSize=if(value.length>3) 11.sp else 14.sp,maxLines=1)
                                    Text(if (i==0) " HP" else " MP",fontSize=9.sp,maxLines=1)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        repeat(2) { i ->
                            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                                Text(ui.t(if(i==0) "难度" else "游戏时间"),fontSize=10.sp,color=cs.onSurfaceVariant,maxLines=1)
                                val value = if (i==0) ui.t(listOf("经典","中核","硬核","旅行").getOrNull(p.difficulty) ?: "—") else
                                    if (p.seconds < 0) "—" else String.format(Locale.ROOT,"%02d:%02d:%02d",p.seconds/3600,p.seconds/60%60,p.seconds%60)
                                Text(value,fontSize=if(value.length>9) 11.sp else 13.sp,fontWeight=FontWeight.Bold,maxLines=1)
                            }
                        }
                    }
                    if (!p.readable || p.partial) Text(ui.t(if (!p.readable) "无法读取角色存档" else "模组数据不完整"),fontSize=10.sp,color=cs.error)
                }
            }
            val controls: @Composable RowScope.() -> Unit = {
                repeat(5) { i ->
                    val label = card.labels[i]
                    CardButton(Modifier.weight(14.6f),label,cs.onSurface,cs.outlineVariant,p.readable,{ open(i) }) {
                        Pixel(if(i==0) null else card.art[i+1],29.dp,if(i==0) R.drawable.player_bag else 0,label.take(1))
                    }
                }
                VerticalDivider(Modifier.height(72.dp))
                SaveActions(ui, favorite, editable, p.offline != null, toggle, { open(RENAME) }, { open(DELETE) })
            }
            val offline = p.readable && p.snapshot == null
            val inlineHint = !compact && !p.partial && ui.language == "zh" &&
                androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.2f
            val hint: @Composable (Modifier) -> Unit = { modifier ->
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = cs.primary, fontWeight = FontWeight.SemiBold)) { append(ui.t("离线预览")) }
                    append("  ·  ")
                    append(ui.t("使用该角色进入游戏，保存并退出后同步角色数据"))
                }, modifier, color = cs.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp)
            }
            Column {
                if (compact) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,content=identity)
                    HorizontalDivider(Modifier.padding(vertical=5.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).width(maxOf(this@BoxWithConstraints.maxWidth,426.dp)),verticalAlignment=Alignment.CenterVertically,content=controls)
                } else Box {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        identity(); VerticalDivider(Modifier.height(72.dp)); controls()
                    }
                    if (offline && inlineHint) {
                        // Align with the HP column, beside the equipment link under the portrait.
                        val portraitWidth = (this@BoxWithConstraints.maxWidth - 3.dp) * (34f / 199.5f)
                        hint(Modifier.align(Alignment.BottomStart).padding(start = portraitWidth + 6.dp))
                    }
                }
                if (offline && !inlineHint) hint(Modifier.padding(start = 6.dp, end = 6.dp, top = 5.dp))
            }
        }
    }
}

@Composable
internal fun RowScope.SaveActions(ui: LauncherUi, favorite: Boolean, editable: Boolean, canRename: Boolean,
                                   toggle: () -> Unit, rename: () -> Unit, delete: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    repeat(3) { i ->
        val color = when { i==2 -> cs.error; i==0 && favorite -> Color(0xffbf8522); else -> cs.primary }
        val label = ui.t(when (i) { 0 -> if(favorite) "已收藏" else "收藏"; 1 -> "重命名"; else -> "删除" })
        val icon = when(i) { 0 -> if (favorite) R.drawable.player_star_on else R.drawable.player_star_off; 1 -> R.drawable.player_rename; else -> R.drawable.player_delete }
        CardButton(Modifier.weight(13.5f),label,if(i==2) color else cs.onSurface,color.copy(alpha=.38f),
            (editable && (i != 1 || canRename)) || (i == 2 && favorite), {
                when {
                    i == 0 -> toggle()
                    i == 1 -> rename()
                    favorite -> ui.notify(SaveFavorites.PROTECTED)
                    else -> delete()
                }
            }) {
            Pixel(null,28.dp,icon)
        }
    }
}

@Composable
internal fun CardButton(modifier: Modifier, label: String, tint: Color, outline: Color, enabled: Boolean,
                       click: () -> Unit, framed: Boolean = true, icon: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(9.dp)).clickable(enabled=enabled,role=Role.Button,onClick=click).padding(vertical=6.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        val shape = RoundedCornerShape(9.dp)
        val frame = if (framed) Modifier.background(cs.surface,shape).border(1.dp,outline,shape) else Modifier
        Box(Modifier.size(38.dp).then(frame),contentAlignment=Alignment.Center) { icon() }
        Spacer(Modifier.height(6.dp))
        Text(label,fontSize=if (label.length>=5) 9.sp else 10.sp,color=if(enabled) tint else cs.onSurfaceVariant.copy(.6f),
            lineHeight=12.sp,maxLines=2,textAlign=TextAlign.Center,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun EquipmentWindow(ui: LauncherUi, library: PlayerLibrary, p: PlayerCardData, close: () -> Unit) {
    var equipment by remember(p) { mutableStateOf<List<WornItem>?>(null) }
    var failed by remember(p) { mutableStateOf(false) }
    var selected by remember(p) { mutableIntStateOf(0) }
    var tryOn by remember(p) { mutableStateOf(false) }
    var trial by remember(p) { mutableStateOf<Bitmap?>(null) }
    var trialFailed by remember(p) { mutableStateOf(false) }
    LaunchedEffect(p, library) {
        try { equipment = withContext(Dispatchers.IO) { library.equipment(p) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    LaunchedEffect(p, library, tryOn) {
        if (!tryOn || trial != null) return@LaunchedEffect
        trialFailed = false
        try { trial = withContext(Dispatchers.IO) { library.showWings(p) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { trial = null }
        if (trial == null) { tryOn = false; trialFailed = true }
    }
    LauncherPopup(close, LauncherPopupKind.WideModal) {
        val cs = MaterialTheme.colorScheme
        val rows = equipment
        val canTry = rows.orEmpty().any { it.wing && (it.hidden || !p.drawnWing) }
        Column(Modifier.fillMaxSize().padding(horizontal=14.dp, vertical=8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                Text(ui.t("穿戴装备"), fontWeight=FontWeight.Bold, fontSize=17.sp)
                Text("  ·  ${p.name}", Modifier.weight(1f), maxLines=1, overflow=TextOverflow.Ellipsis, color=cs.onSurfaceVariant)
                Text(ui.t("只读"), fontSize=12.sp, color=cs.primary)
                IconButton(onClick=close) { Text("×", Modifier.semantics { contentDescription = ui.t("关闭") }, fontSize=24.sp) }
            }
            HorizontalDivider()
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=6.dp)) {
                val narrow = maxWidth < 560.dp
                val portrait: @Composable () -> Unit = {
                    val picture = if (tryOn) trial ?: p.image else p.image
                    val status = when {
                        trialFailed -> "未能生成翅膀预览"
                        tryOn && trial == null -> "正在试穿…"
                        tryOn -> "试穿中，不改存档"
                        p.drawnWing -> "翅膀已显示"
                        rows == null -> ""
                        rows.any { it.wing && it.hidden } -> "翅膀已隐藏"
                        rows.any { it.wing } -> "已装备，翅膀未显示"
                        !p.hasCatalog && !p.fromGame -> "尚无模组索引"
                        else -> "未识别到翅膀"
                    }
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Text(ui.t(if (tryOn) "试穿预览" else if (p.fromGame) "游戏快照" else "离线预览"),
                            color=cs.onSurfaceVariant, fontSize=12.sp)
                        if (picture != null) Image(picture.asImageBitmap(), p.name,
                            Modifier.fillMaxWidth().height(if (narrow) 106.dp else 135.dp),
                            contentScale=ContentScale.Fit, filterQuality=FilterQuality.None)
                        else Icon(painterResource(R.drawable.launcher_user), null, Modifier.size(72.dp))
                        if (status.isNotBlank()) Text(ui.t(status), color=if (trialFailed) cs.error else cs.onSurfaceVariant,
                            fontSize=11.sp, lineHeight=15.sp, textAlign=TextAlign.Center)
                        if (canTry) TextButton(onClick={ tryOn = !tryOn }) {
                            Text(ui.t(if (tryOn) "恢复原样" else "试穿翅膀"), fontSize=12.sp)
                        }
                        if (canTry && !tryOn) Text(ui.t("仅预览，不改存档"), fontSize=11.sp, color=cs.onSurfaceVariant)
                        if (p.partial) Text(ui.t("模组数据不完整"), color=cs.error, fontSize=11.sp)
                    }
                }
                val list: @Composable () -> Unit = {
                    when {
                        failed -> Text(ui.t("读取物品失败"), color=cs.error)
                        rows == null -> CatalogLoading(ui.t("正在读取存档…"))
                        rows.isEmpty() -> Text(ui.t("未读取到穿戴装备"), color=cs.onSurfaceVariant)
                        else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            itemsIndexed(rows) { index, worn ->
                                if (rows.getOrNull(index - 1)?.group != worn.group) {
                                    Text(ui.t(worn.group), Modifier.padding(vertical=4.dp), fontSize=12.sp,
                                        fontWeight=FontWeight.Bold, color=cs.primary)
                                }
                                val active = selected == index
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .background(if (active) cs.primaryContainer else cs.surfaceVariant.copy(alpha=.45f))
                                    .semantics { this.selected = active }.clickable { selected = index }
                                    .padding(horizontal=7.dp, vertical=5.dp), verticalAlignment=Alignment.CenterVertically) {
                                    Pixel(worn.item.icon, 32.dp, fallback=worn.item.name.take(1))
                                    Spacer(Modifier.width(7.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(listOfNotNull(ui.t(worn.label), if (worn.wing) ui.t("翅膀") else null,
                                            if (worn.hidden) ui.t("已隐藏") else null).joinToString(" · "),
                                            fontSize=11.sp, lineHeight=15.sp, color=if (worn.hidden) cs.error else cs.primary)
                                        Text(worn.item.name, maxLines=2, overflow=TextOverflow.Ellipsis,
                                            fontSize=13.sp, lineHeight=17.sp, fontWeight=if (active) FontWeight.Bold else FontWeight.Normal)
                                    }
                                }
                            }
                        }
                    }
                }
                val detail: @Composable () -> Unit = {
                    val worn = rows?.getOrNull(selected)
                    key(selected) { ItemDescription(ui, worn?.item, worn?.label.orEmpty(), EQUIPMENT) }
                }
                if (narrow) Column(Modifier.fillMaxSize(), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().weight(1.25f), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(.8f)) { portrait() }
                        Box(Modifier.weight(1.2f)) { list() }
                    }
                    if (!rows.isNullOrEmpty()) Box(Modifier.fillMaxWidth().weight(1f)) { detail() }
                } else Row(Modifier.fillMaxSize(), horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(.82f)) { portrait() }
                    Box(Modifier.weight(1.15f)) { list() }
                    if (!rows.isNullOrEmpty()) Box(Modifier.weight(1.25f)) { detail() }
                }
            }
        }
    }
}

@Composable
private fun StorageWindow(ui: LauncherUi, library: PlayerLibrary, panel: Panel, close: () -> Unit) {
    val p = panel.card.player
    val bank = panel.bank
    val bag = bank == 0
    var layout by remember(panel) { mutableStateOf(PlayerStorageGrid(bank)) }
    var contents by remember(panel) { mutableStateOf<Map<Int,StorageItem>?>(null) }
    var failed by remember(panel) { mutableStateOf(false) }
    var selected by remember(panel) { mutableIntStateOf(-1) }
    LaunchedEffect(panel,library) {
        try {
            val (grid, read) = withContext(Dispatchers.IO) {
                val horizontal = bag && runCatching {
                    MobileControlsSettings(library.data).snapshot().horizontalHotbar
                }.getOrDefault(false)
                PlayerStorageGrid(bank, horizontal) to library.contents(p, bank)
            }
            layout = grid
            contents = read
            selected = read.keys.minOrNull() ?: -1
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    LauncherPopup(close,LauncherPopupKind.WideModal) {
        val cs = MaterialTheme.colorScheme
        Column(Modifier.fillMaxSize().padding(horizontal=15.dp,vertical=10.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Pixel(if(bag) null else panel.card.art[bank+1],30.dp,if (bag) R.drawable.player_bag else 0)
                Text("  "+panel.card.labels[bank],fontWeight=FontWeight.Bold,fontSize=17.sp)
                Text("  ·  ${p.name}",Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,color=cs.onSurfaceVariant)
                val capacity = layout.capacity
                contents?.let { items -> Text("${items.keys.count { it < capacity }} / $capacity",fontSize=13.sp) }
                IconButton(onClick=close) { Text("×",fontSize=24.sp) }
            }
            HorizontalDivider()
            val slots = contents
            if (p.partial) Text(ui.t("模组数据不完整"),color=cs.error,fontSize=11.sp)
            if (failed) Text(ui.t("读取物品失败"),color=cs.error)
            else if (slots==null) CatalogLoading(ui.t("正在读取存档…"))
            else BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(vertical=6.dp)) {
                val portrait = maxWidth < 525.dp
                val grid: @Composable () -> Unit = {
                    BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                        val cell = with(androidx.compose.ui.platform.LocalDensity.current) {
                            minOf(constraints.maxWidth / layout.columns, constraints.maxHeight / layout.rows)
                                .toDp().coerceIn(28.dp, 56.dp)
                        }
                        Column(Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                            repeat(layout.rows) { row ->
                                Row {
                                    repeat(layout.columns) { column ->
                                        val slot = layout.slotAt(row, column)
                                        if (slot == null) {
                                            Box(Modifier.size(cell), contentAlignment = Alignment.BottomCenter) {
                                                Text(ui.t(if (column == layout.mainColumns) "钱币" else "弹药"),
                                                    fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        } else {
                                            ItemCell(slots[slot], cell, selected == slot, bag && slot < 10, slot) {
                                                selected = slot
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val item = slots[selected]
                if(portrait) Column { Box(Modifier.weight(1f)) { grid() }; Box(Modifier.weight(.8f)) { ItemDescription(ui,item,panel.card.labels[bank],bank) } }
                else Row(verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.weight(2.5f)) { grid() }; Spacer(Modifier.width(12.dp)); Box(Modifier.weight(1f)) { ItemDescription(ui,item,panel.card.labels[bank],bank) }
                }
            }
        }
    }
}

@Composable
private fun ItemCell(item: StorageItem?, size: Dp, selected: Boolean, quick: Boolean, index: Int, click: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size).padding(1.5.dp).clip(shape).background(androidx.compose.ui.graphics.lerp(cs.surface,cs.primary,
        if (selected) .2f else if(quick) .11f else .06f)).border(if(selected) 2.dp else 1.dp,if(selected) cs.primary else cs.outlineVariant,shape)
        .semantics { this.selected = selected; contentDescription = if(item==null) "${index+1}" else "${item.name} × ${item.amount}" }
        .clickable(enabled=item!=null,onClick=click),contentAlignment=Alignment.Center) {
        if (item!=null) {
            Pixel(item.icon,size*.66f,fallback=item.name.take(1))
            if (item.favorite) Image(painterResource(R.drawable.player_star_on),null,Modifier.align(Alignment.TopStart).size(10.dp))
            if(item.amount>1) Text(item.amount.toString(),Modifier.align(Alignment.BottomEnd).background(Color(0xb6202d47),RoundedCornerShape(3.dp)).padding(horizontal=1.dp),
                fontSize=if(item.amount>999) 8.sp else 10.sp,lineHeight=11.sp,color=Color.White,fontWeight=FontWeight.Bold,maxLines=1)
        }
    }
}

@Composable
private fun ItemDescription(ui: LauncherUi, item: StorageItem?, container: String, bank: Int) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.lerp(cs.surface,cs.primary,.07f),RoundedCornerShape(11.dp))
        .verticalScroll(key(item?.slot) { rememberScrollState() }).padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Text(ui.t("物品详情"),fontWeight=FontWeight.Bold,color=cs.onSurfaceVariant)
        if (item==null) { Text(ui.t("暂无物品")); return@Column }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Pixel(item.icon,36.dp,fallback=item.name.take(1)); Spacer(Modifier.width(7.dp))
            Text(item.name,fontSize=15.sp,fontWeight=FontWeight.Bold,color=cs.primary)
        }
        HorizontalDivider()
        if (bank == EQUIPMENT) Text("${ui.t("槽位")}   ${ui.t(container)}",fontSize=12.sp)
        else Text("${ui.t("数量")}   ${item.amount}",fontSize=12.sp)
        Text("${ui.t("来源")}   ${item.source.ifBlank { ui.t("泰拉瑞亚原版") }}",fontSize=12.sp)
        if (item.prefix.isNotBlank()) Text("${ui.t("前缀")}   ${item.prefix}",fontSize=12.sp)
        if (item.id > 0) Text("ID   ${item.id}",fontSize=11.sp,color=cs.onSurfaceVariant)
        HorizontalDivider()
        Text(ui.t("物品说明"),fontWeight=FontWeight.Medium,color=cs.onSurfaceVariant,fontSize=12.sp)
        if (item.defense > 0) Text("${ui.t("防御力")}   ${item.defense}", fontSize=13.sp)
        if (item.tip.isNotBlank() || (!item.pending && item.defense <= 0)) Text(item.tip.ifBlank {
            val slot = item.slot
            val location = when {
                bank != 0 -> "$container · ${slot+1}"
                slot < 10 -> "${ui.t("快捷栏")} · ${slot+1}"
                slot in 50..53 -> "${ui.t("钱币")} · ${slot-49}"
                slot in 54..57 -> "${ui.t("弹药")} · ${slot-53}"
                else -> "$container · ${slot+1}"
            }
            val kind = when {
                item.source.isNotBlank() && bank == EQUIPMENT && container in listOf("头部", "上身", "腿部") -> container + "装备"
                item.source.isNotBlank() -> "该物品暂无额外说明。"
                item.id in VanillaEquipSlots.wings -> "翅膀"
                item.id in VanillaEquipSlots.head -> "头部装备"
                item.id in VanillaEquipSlots.body -> "身体装备"
                item.id in VanillaEquipSlots.legs -> "腿部装备"
                else -> "该物品没有额外说明。"
            }
            if (bank == EQUIPMENT) ui.t(kind) else "$location\n${ui.t(kind)}"
        },fontSize=13.sp)
        if (item.bonus.isNotBlank()) {
            HorizontalDivider()
            Text(ui.t(if (item.bonusPreview) "套装奖励预览" else "套装奖励"),
                color=cs.primary, fontWeight=FontWeight.Bold, fontSize=13.sp)
            Text(item.bonus,fontSize=13.sp)
        }
        if (item.pending) Text(ui.t("部分效果待同步。用此角色进入世界并保存退出后可更新。"),
            color=cs.onSurfaceVariant, fontSize=12.sp, lineHeight=17.sp)
    }
}
