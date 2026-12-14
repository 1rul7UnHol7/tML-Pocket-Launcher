package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import org.json.JSONArray
import kotlinx.coroutines.launch

@Composable
internal fun Modifier.tmlRim(shape: Shape): Modifier {
    val light = MaterialTheme.colorScheme.background.luminance() > .45f
    return this.background(if (light) Color(0x3324365c) else Color(0x80090e21), shape).padding(bottom = 2.dp)
}

@Composable
internal fun LauncherPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.()->Unit) {
    val skin = LocalLauncherSkin.current
    val shape = if (skin == "liquid") GlassSquircleShape(DefaultSquircleRadius) else MaterialTheme.shapes.medium
    val panel = if (skin == "liquid") Modifier.launcherGlass(GlassRole.Panel, DefaultSquircleRadius)
        else Modifier.background(MaterialTheme.colorScheme.surface,shape)
            .border(if (skin == "tml") 2.dp else 1.dp,if (skin == "tml" && MaterialTheme.colorScheme.background.luminance() > .45f) Color(0xff8b9bb6) else MaterialTheme.colorScheme.outline,shape)
    Column(modifier.then(if (skin == "tml") Modifier.tmlRim(shape) else Modifier).clip(shape)
        .then(panel).padding(if (skin == "tml") 2.dp else 0.dp),content = content)
}

@Composable
internal fun LaunchDock(ui: LauncherUi, narrow: Boolean) {
    val state = ui.state
    val selected = state.optJSONArray("instances").objects().find { it.optString("id") == state.optString("activeInstance") }
    val version = state.libraryString("tml")
    val colors = MaterialTheme.colorScheme
    val lightTml = LocalLauncherSkin.current == "tml" && colors.background.luminance() > .45f
    val shape = MaterialTheme.shapes.small
    val source = state.libraryString("terrariaSource")
    val sourceName = when (source) { "android" -> ui.t("Android 版"); "gog" -> "GOG"; else -> "Steam" }
    val openSources = { ui.gameTab = "terraria"; ui.navigate("games") }
    val gameReady = state.optBoolean("ready")
    val canPrepareAssets = !gameReady && version.isNotEmpty() && !state.optBoolean("peContentMismatch") &&
        state.libraryString("terraria").isEmpty() && ui.terrariaResourceReady
    Row(Modifier.fillMaxWidth().then(if (LocalLauncherSkin.current == "liquid") Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp) else Modifier).heightIn(min = if (narrow) 64.dp else 68.dp)
        .then(if (LocalLauncherSkin.current == "liquid") Modifier.launcherGlass(GlassRole.Dock, 34.dp, capsule = true)
            else Modifier.background(colors.surface,shape).border(2.dp,if (lightTml) Color(0xff8b9bb6) else colors.outline,shape))
        .padding(horizontal = if (narrow) 14.dp else 22.dp,vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!narrow) {
            Row(Modifier.clickable(onClick = openSources),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val circle = androidx.compose.foundation.shape.CircleShape
                Box(Modifier.size(34.dp).background(colors.primaryContainer,circle).border(1.dp,colors.outline,circle),contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.launcher_terraria),null,Modifier.size(26.dp))
                }
                Column {
                    Text(ui.t("Terraria 资源"),style = MaterialTheme.typography.titleSmall)
                    Text(if (source.isBlank()) ui.t("添加游戏资源") else listOf(sourceName,state.libraryString("terraria")).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 10.sp,color = colors.onSurfaceVariant,maxLines = 1)
                }
                Icon(painterResource(R.drawable.launcher_chevron),null,Modifier.size(13.dp),tint = colors.primary)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { ui.navigate("logs") },modifier = Modifier.size(44.dp)) {
                Icon(painterResource(R.drawable.launcher_file),ui.t("启动日志"),Modifier.size(13.dp),tint = colors.primary)
            }
        }
        LauncherButton(onClick = { ui.navigate("instances") },modifier = if (narrow) Modifier.weight(1f) else Modifier.width(180.dp)) {
            if (!narrow) Image(painterResource(R.drawable.launcher_tmodloader),null,Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                if (!narrow) Text(version.ifBlank { ui.t("尚未安装") },fontSize = 10.sp,lineHeight = 14.sp,color = colors.onSurfaceVariant,maxLines = 1)
                val instanceName = selected?.optString("name").orEmpty().ifBlank { "游戏实例" }
                Text(if (instanceName == "默认实例" || instanceName == "游戏实例") ui.t(instanceName) else instanceName,
                    fontSize = 12.sp,fontWeight = FontWeight.SemiBold,maxLines = 1,overflow = TextOverflow.Ellipsis)
            }
            Icon(painterResource(R.drawable.launcher_chevron),null,Modifier.size(13.dp),tint = colors.primary)
        }
        LauncherButton(onClick = {
            if (gameReady) ui.action("launch")
            else ui.startGuidedSetup()
        },enabled = canPrepareAssets || !state.optBoolean("launchBlocked",state.optBoolean("busy")), highlighted = true,modifier = Modifier.width(if(narrow) 128.dp else 140.dp).tutorialTarget(TutorialStep.Launch)) {
            Icon(painterResource(R.drawable.launcher_play),null,Modifier.size(15.dp))
            val action = when {
                state.optBoolean("ready") -> "启动游戏"
                ui.isDownloadingDotnetRuntime -> "下载中"
                ui.needsRuntimeSetup -> "运行环境"
                else -> "准备游戏"
            }
            Text(ui.t(action),fontWeight = FontWeight.SemiBold,maxLines = 1)
        }
    }
}

private val quickDetails = linkedMapOf("mods" to "启停与依赖","browse" to "浏览与更新","packs" to "保存启用清单",
    "patches" to "适配与扩展","controls" to "按键与输入","storage" to "资源与存档","tasks" to "进度与队列","accounts" to "Steam / GOG","logs" to "启动与排错","activity" to "本次使用记录")

@Composable
internal fun HomeDashboard(ui: LauncherUi,tab: String,narrow: Boolean) {
    var customize by remember { mutableStateOf(false) }
    val tools = ui.preferences.optJSONArray("quickTools")?.libraryStrings() ?: listOf("mods","browse","controls","storage")
    val state = ui.state
    val liquidHome = LocalLauncherSkin.current == "liquid"
    val perfFixesConflict = evaluatePerfFixesConflict(state)
    val missingRuntime = state.has("runtimeAvailability") && !ui.anyRuntimeInstalled && ui.canDownloadDotnetRuntime
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val availableHeight = maxHeight
    val fillLandscapeDashboard =
        liquidHome && !narrow && tab == "dashboard" && state.optBoolean("storageGranted") && state.isNull("error") && perfFixesConflict == null && !missingRuntime
    val dashboardHeight = availableHeight.coerceIn(212.dp, 280.dp)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = if (liquidHome) Arrangement.Center else Arrangement.Top,
    ) {
        if (!state.optBoolean("storageGranted")) Row(
            Modifier.fillMaxWidth().heightIn(min = 80.dp)
                .then(
                    if (liquidHome) Modifier.launcherGlass(GlassRole.Panel, 22.dp)
                    else Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = .65f), RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.launcher_folder),null,Modifier.size(18.dp))
            Text(ui.t("授予文件访问权限后，将自动创建共享游戏目录和模组文件夹。"),(if (narrow) Modifier.weight(1f) else Modifier.widthIn(max = 332.dp)).padding(horizontal = 10.dp),fontSize = 11.sp,lineHeight = 17.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
            LauncherButton(onClick = { ui.action("files.permission") },modifier = Modifier.width(if (narrow) 101.dp else 134.dp)) { Text(ui.t("授予文件访问权限"),textAlign = TextAlign.Center,fontSize = 12.sp,lineHeight = 17.sp) }
        }
        if (missingRuntime) {
            val colors = MaterialTheme.colorScheme
            val isLight = colors.background.luminance() > 0.45f
            val accent = colors.primary
            val bannerShape = if (liquidHome) GlassSquircleShape(18.dp) else RoundedCornerShape(12.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .background(accent.copy(alpha = if (isLight) 0.12f else 0.16f), bannerShape)
                    .border(1.dp, accent.copy(alpha = if (isLight) 0.45f else 0.50f), bannerShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    ui.t(if (ui.isDownloadingDotnetRuntime) ui.runtimeStatus else "尚未下载 .NET 运行时，请下载 .NET 10 或 .NET 11 以启动游戏和商店功能。"),
                    Modifier.weight(1f),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                LauncherButton(
                    onClick = { ui.openRuntimeSetup() },
                    highlighted = true,
                ) {
                    Text(ui.t(if (ui.isDownloadingDotnetRuntime) "查看进度" else "下载运行时"), fontSize = 11.sp, maxLines = 1)
                }
            }
        }
        if (perfFixesConflict != null) {
            val isLight = MaterialTheme.colorScheme.background.luminance() > 0.45f
            val warnTint = if (isLight) Color(0xFFB45309) else Color(0xFFF59E0B)
            val warnFill = Color(0xFFF59E0B).copy(alpha = if (isLight) 0.14f else 0.12f)
            val warnStroke = Color(0xFFF59E0B).copy(alpha = if (isLight) 0.55f else 0.45f)
            val bannerShape = if (liquidHome) GlassSquircleShape(18.dp) else RoundedCornerShape(12.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .background(warnFill, bannerShape)
                    .border(1.dp, warnStroke, bannerShape)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    ui.t("⚠ 检测到已启用「{mods}」模组，会与启动器内置的本地性能优化冲突。")
                        .replace("{mods}", perfFixesConflict.modNames.joinToString("、")),
                    Modifier.weight(1f),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = warnTint,
                    fontWeight = FontWeight.Medium,
                )
                LauncherButton(
                    onClick = { ui.disablePerfFixesMod(perfFixesConflict.modIds, perfFixesConflict.modNames) },
                    highlighted = true,
                ) {
                    Text(ui.t("禁用模组"), fontSize = 11.sp, maxLines = 1)
                }
            }
        }
        if (tab == "overview") LauncherPanel(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ui.t("配置概览"),style = MaterialTheme.typography.titleMedium)
                    Text(state.libraryString("tml").ifBlank { ui.t("尚未安装游戏版本") },style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { ui.navigate("games") }) {
                    Text(ui.t("管理"))
                    Icon(painterResource(R.drawable.launcher_chevron),null,Modifier.size(14.dp))
                }
            }
            val mods = state.optJSONArray("mods").objects()
            val tasks = LocalStoreDownloads.current.tasks.count { it.active }
            Row(Modifier.fillMaxWidth().padding(if (liquidHome) 14.dp else 12.dp),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("manage" to "启用模组","controls" to "控制布局包","downloads" to "下载任务").forEach { (id,label) ->
                    LauncherButton(
                        onClick = { ui.navigate(id) },
                        modifier = Modifier.weight(1f),
                        cornerRadius = if (liquidHome) 20.dp else null,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (id == "controls") Icon(painterResource(routeIcon(id)),null,Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                            else Text(if (id == "manage") "${mods.count { it.optBoolean("enabled") }} / ${mods.size}" else tasks.toString(),style = MaterialTheme.typography.titleLarge)
                            Text(ui.t(label),style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        } else if (narrow) {
            GameSetupPanel(ui,Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            HomeTools(ui,tools,Modifier.fillMaxWidth()) { customize = true }
        } else Row(
            if (fillLandscapeDashboard) Modifier.fillMaxWidth().height(dashboardHeight) else Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GameSetupPanel(
                ui,
                Modifier.weight(1.16f).then(if (fillLandscapeDashboard) Modifier.fillMaxHeight() else Modifier),
                fillHeight = fillLandscapeDashboard,
            )
            HomeTools(
                ui,
                tools,
                Modifier.weight(1f).then(if (fillLandscapeDashboard) Modifier.fillMaxHeight() else Modifier),
                fillHeight = fillLandscapeDashboard,
            ) { customize = true }
        }
        if (!state.isNull("error")) TextButton(onClick = { ui.navigate("downloads") }) { Text(ui.t(state.optString("error"))) }
    }
    }
    if (customize) ShortcutPicker(ui) { customize = false }
}

@Composable
internal fun ShortcutPicker(ui: LauncherUi, close: () -> Unit) {
    val narrow = LocalConfiguration.current.screenWidthDp <= 480
    val liquid = LocalLauncherSkin.current == "liquid"
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val tools = ui.preferences.optJSONArray("quickTools")?.libraryStrings() ?: listOf("mods","browse","controls","storage")
    val draft = remember { mutableStateListOf<String>().apply { addAll(tools) } }
    var full by remember { mutableStateOf(false) }
    val saveLayout = {
        ui.run {
            ui.request("settings.save", params("preferences" to params("quickTools" to JSONArray(draft.toList()))))
            close()
            ui.notify("已保存首页快捷入口。", "配置")
        }
    }
    LauncherPopup(close, LauncherPopupKind.Sheet) {
        if (liquid) {
            val hairline = colors.onSurface.copy(alpha = if (dark) 0.12f else 0.08f)
            val cardShape = GlassSquircleShape(18.dp)
            val iconShape = GlassSquircleShape(11.dp)
            val countPillColor = if (full) colors.error.copy(alpha = if (dark) 0.24f else 0.14f)
                else colors.primary.copy(alpha = if (dark) 0.20f else 0.12f)
            val countTextColor = if (full) colors.error else colors.primary
            Column(Modifier.fillMaxSize().padding(if (narrow) 20.dp else 24.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(ui.t("自定义常用工具"), style = MaterialTheme.typography.headlineSmall)
                        Text(ui.t("选择四项放在首页；显示顺序按选择顺序排列。"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = if (dark) 0.11f else 0.07f), CircleShape)
                            .launcherGlassPress(18.dp, capsule = true)
                            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = close),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.launcher_close), ui.t("关闭"), Modifier.size(16.dp), tint = colors.onSurface)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(
                        Modifier.clip(CircleShape).background(countPillColor, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            if (full) ui.t("已满 4 项，请先取消一项") else ui.t("已选择 {count} / 4").replace("{count}", draft.size.toString()),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = countTextColor,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = hairline)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickDetails.filterKeys { it != "patches" || it in draft }.entries.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (id, detail) ->
                                val orderIndex = draft.indexOf(id)
                                val selected = orderIndex >= 0
                                val dimmed = !selected && draft.size >= 4
                                val fill = if (selected) colors.primary.copy(alpha = if (dark) 0.22f else 0.13f)
                                    else colors.onSurface.copy(alpha = if (dark) 0.07f else 0.045f)
                                val stroke = if (selected) colors.primary.copy(alpha = if (dark) 0.58f else 0.42f)
                                    else colors.onSurface.copy(alpha = if (dark) 0.10f else 0.07f)
                                Row(
                                    Modifier.weight(1f).height(76.dp)
                                        .graphicsLayer { alpha = if (dimmed) 0.58f else 1f }
                                        .clip(cardShape)
                                        .background(fill, cardShape)
                                        .border(1.dp, stroke, cardShape)
                                        .launcherGlassPress(18.dp)
                                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Checkbox) {
                                            full = false
                                            if (id in draft) draft.remove(id) else if (draft.size < 4) draft.add(id) else full = true
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier.size(34.dp).clip(iconShape)
                                            .background(
                                                if (selected) colors.primary.copy(alpha = if (dark) 0.26f else 0.16f)
                                                else colors.onSurface.copy(alpha = if (dark) 0.09f else 0.06f),
                                                iconShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(routeIcon(id)),
                                            null,
                                            Modifier.size(17.dp),
                                            tint = if (selected) colors.primary else colors.onSurfaceVariant,
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            ui.t(quickLabel(id)),
                                            fontSize = 12.5.sp,
                                            lineHeight = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            ui.t(detail),
                                            fontSize = 10.sp,
                                            lineHeight = 13.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    if (selected) {
                                        Box(
                                            Modifier.size(22.dp).clip(CircleShape).background(colors.primary, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                (orderIndex + 1).toString(),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                HorizontalDivider(color = hairline)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        ui.t("先取消一项，即可替换。取消或关闭不会保存。"),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Box(
                        Modifier.height(40.dp).clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = if (dark) 0.11f else 0.07f), CircleShape)
                            .launcherGlassPress(20.dp, capsule = true)
                            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = close)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(ui.t("取消"), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                    }
                    val canSave = draft.size == 4
                    Box(
                        Modifier.height(40.dp)
                            .graphicsLayer { alpha = if (canSave) 1f else 0.42f }
                            .clip(CircleShape)
                            .background(colors.primary, CircleShape)
                            .then(if (canSave) Modifier.launcherGlassPress(20.dp, capsule = true) else Modifier)
                            .clickable(remember { MutableInteractionSource() }, null, enabled = canSave, role = Role.Button, onClick = saveLayout)
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(ui.t("保存布局"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(if (narrow) 20.dp else 30.dp),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.t("自定义常用工具"),Modifier.weight(1f),style = MaterialTheme.typography.headlineSmall)
                    IconButton(onClick = close) { Icon(painterResource(R.drawable.launcher_close),ui.t("关闭"),Modifier.size(18.dp)) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(ui.t("选择四项放在首页；显示顺序按选择顺序排列。"),Modifier.padding(top = 8.dp),style = MaterialTheme.typography.bodySmall)
                    Text(if (full) ui.t("已满 4 项，请先取消一项") else ui.t("已选择 {count} / 4").replace("{count}",draft.size.toString()),
                        Modifier.padding(top = 20.dp,bottom = 12.dp),style = MaterialTheme.typography.labelMedium,color = MaterialTheme.colorScheme.primary)
                    quickDetails.filterKeys { it != "patches" || it in draft }.entries.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 7.dp),horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            pair.forEach { (id,detail) ->
                                LauncherButton(onClick = {
                                    full = false
                                    if (id in draft) draft.remove(id) else if (draft.size < 4) draft.add(id) else full = true
                                },modifier = Modifier.weight(1f).height(76.dp), selected = id in draft, cornerRadius = 20.dp,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                                    Icon(painterResource(routeIcon(id)),null,Modifier.size(18.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(ui.t(quickLabel(id)),fontSize = 12.sp,fontWeight = FontWeight.Medium)
                                        Text(ui.t(detail),fontSize = 10.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (id in draft) Icon(painterResource(R.drawable.launcher_check),null,Modifier.size(14.dp),tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text(ui.t("先取消一项，即可替换。取消或关闭不会保存。"),Modifier.padding(vertical = 12.dp),style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(8.dp,Alignment.End)) {
                        LauncherButton(onClick = close) { Text(ui.t("取消")) }
                        LauncherButton(onClick = saveLayout, enabled = draft.size == 4, highlighted = true) { Text(ui.t("保存布局")) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameSetupPanel(ui: LauncherUi, modifier: Modifier, fillHeight: Boolean = false) {
    val state = ui.state
    var inspecting by remember { mutableStateOf(false) }
    var checkError by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ready = listOf(!state.libraryString("terraria").isBlank(),state.libraryString("tml").isNotBlank() && !state.optBoolean("peContentMismatch"),state.optBoolean("runtime"))
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp <= 480
    val liquid = LocalLauncherSkin.current == "liquid"
    LauncherPanel(modifier) {
        Box(Modifier.fillMaxWidth().height(if (compact) (config.screenHeightDp * .10f).coerceIn(56f, 84f).dp else if (liquid) 72.dp else 62.dp)) {
            Image(painterResource(R.drawable.launcher_forest),null,Modifier.matchParentSize(),contentScale = ContentScale.Crop)
            Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x2210212e),Color(0xec0a1a23)))))
            Column(Modifier.align(Alignment.BottomStart).padding(start = 14.dp,bottom = 5.dp)) {
                Text(ui.t("游戏准备"),color = Color.White,fontSize = 11.sp,lineHeight = 13.sp)
                Text("tModLoader",color = Color.White,fontSize = 24.sp,lineHeight = 27.sp,fontWeight = FontWeight.Bold)
            }
            val badgeShape = if (liquid) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(4.dp)
            Text(ui.t("{ready} / {total} 已就绪").replace("{ready}",ready.count { it }.toString()).replace("{total}","3"),
                Modifier.align(Alignment.BottomEnd).padding(end = 14.dp,bottom = if (compact) 8.dp else 6.dp).background(Color(0xc90e202a),badgeShape).border(1.dp,Color.White.copy(alpha = .26f),badgeShape).padding(horizontal = if (liquid) 10.dp else 7.dp,vertical = 3.dp),
                color = Color.White,style = MaterialTheme.typography.labelMedium)
        }
        val source = when (state.libraryString("terrariaSource")) {
            "android" -> ui.t("Android 版")
            "gog" -> "GOG"
            else -> "Steam"
        }
        val tml = state.libraryString("tml")
        val captions = listOf(state.libraryString("terraria").takeIf { it.isNotBlank() }?.let { "$it · $source" } ?: ui.t("添加 Steam、GOG 或 Android 版资源"),
            if (state.optBoolean("peContentMismatch")) ui.t("{version} 无法提供转换后的 PE 资源所需文件，请选择其他 tModLoader 版本。").replace("{version}",tml)
            else tml.ifBlank { ui.t("下载官方版本，或导入发行 ZIP") },
            ui.t(ui.runtimeStatus))
        val iconTileShape = if (liquid) GlassSquircleShape(12.dp) else MaterialTheme.shapes.small
        val rowHeight = if (compact) (config.screenHeightDp * .064f).coerceIn(46f, 56f).dp else (config.screenHeightDp * .076f).coerceIn(48f, 70f).dp
        listOf("Terraria","tModLoader","运行环境").forEachIndexed { index,label ->
            val rowMod =
                if (fillHeight) Modifier.fillMaxWidth().weight(1f)
                else Modifier.fillMaxWidth().heightIn(min = rowHeight - if (index > 0) 1.dp else 0.dp)
            Row((if (index == 0) rowMod.tutorialTarget(TutorialStep.AssetsEntry) else rowMod).clickable {
                when (index) {
                    0 -> { ui.gameTab = "terraria"; ui.navigate("games") }
                    1 -> ui.navigate("versions")
                    else -> if (!state.optBoolean("runtime") && ui.canDownloadDotnetRuntime) {
                        ui.openRuntimeSetup()
                    } else if (!checking) {
                        checking = true
                        scope.launch {
                            try {
                                ui.applySnapshot(ui.request("refresh") as org.json.JSONObject)
                                inspecting = true
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (failure: Exception) { checkError = failure.localizedMessage.orEmpty() }
                            finally { checking = false }
                        }
                    }
                }
            }.padding(horizontal = if (liquid) 14.dp else 12.dp,vertical = 4.dp),verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (liquid) .65f else 1f),iconTileShape),contentAlignment = Alignment.Center) {
                    if(index < 2) Image(painterResource(if(index == 0) R.drawable.launcher_terraria else R.drawable.launcher_tmodloader),null,Modifier.size(30.dp))
                else Icon(painterResource(R.drawable.launcher_patch),null,Modifier.size(18.dp),tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(ui.t(label),style = MaterialTheme.typography.titleSmall)
                    Text(captions[index],style = MaterialTheme.typography.labelMedium,color = MaterialTheme.colorScheme.onSurfaceVariant,maxLines = 2)
                }
                Icon(painterResource(if (ready[index]) R.drawable.launcher_check else R.drawable.launcher_chevron),null,Modifier.size(13.dp),tint = if (ready[index]) Color(0xff86bc75) else MaterialTheme.colorScheme.primary)
            }
            if (index < 2) HorizontalDivider(thickness = 1.dp,color = MaterialTheme.colorScheme.outline.copy(alpha = if (liquid) .28f else 1f))
        }
    }
    if (inspecting || checkError != null) {
        val close = { inspecting = false; checkError = null }
        LauncherPopup(close) {
            val padding = if (LocalConfiguration.current.screenWidthDp <= 480) 24.dp else 29.dp
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp),verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.t(if (inspecting) "运行环境检查" else "检查失败"),Modifier.weight(1f),fontSize = 21.sp,fontWeight = FontWeight.Bold)
                    IconButton(onClick = close, modifier = Modifier.size(40.dp)) {
                        Icon(painterResource(R.drawable.launcher_close),ui.t("关闭"),Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(15.dp))
                Text(ui.t(checkError ?: "根据设备中实际安装的资源检查。"),fontSize = 12.sp,lineHeight = 20.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (inspecting) {
                    Spacer(Modifier.height(22.dp))
                    val missing = ui.t("未安装或校验未通过")
                    val results = listOf(
                        "Terraria" to state.libraryString("terraria").ifBlank { missing },
                        "tModLoader" to state.libraryString("tml").ifBlank { missing },
                        "Android 运行时" to ui.t(ui.runtimeStatus),
                        "启动" to ui.t(if (state.optBoolean("ready")) "资源已就绪，启动时再次检查依赖" else "请先完成资源准备")
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        results.forEach { (label,value) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(ui.t(label),Modifier.width(90.dp),fontSize = 11.sp,lineHeight = 17.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value,fontSize = 11.sp,lineHeight = 17.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(11.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeTools(ui: LauncherUi, tools: List<String>, modifier: Modifier, fillHeight: Boolean = false, customize: () -> Unit) {
    val compact = LocalConfiguration.current.screenWidthDp <= 480
    val liquid = LocalLauncherSkin.current == "liquid"
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(if (compact) 32.dp else 30.dp).padding(horizontal = 4.dp),verticalAlignment = Alignment.CenterVertically) {
            Text(ui.t("常用工具"),Modifier.weight(1f),style = MaterialTheme.typography.titleMedium)
            TextButton(
                onClick = customize,
                modifier = if (liquid) Modifier.launcherGlass(GlassRole.Control, 15.dp, capsule = true).launcherGlassPress(15.dp, capsule = true) else Modifier,
                contentPadding = PaddingValues(horizontal = if (liquid) 10.dp else 6.dp, vertical = 0.dp),
            ) { Text(ui.t("自定义")); Spacer(Modifier.width(4.dp)); Icon(painterResource(R.drawable.launcher_sliders),null,Modifier.size(13.dp)) }
        }
        Spacer(Modifier.height(6.dp))
        tools.chunked(2).forEachIndexed { index,pair ->
            if (index > 0) Spacer(Modifier.height(8.dp))
            val rowModifier =
                if (fillHeight) Modifier.fillMaxWidth().weight(1f)
                else Modifier.fillMaxWidth().height(IntrinsicSize.Min)
            Row(rowModifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { id ->
                    LauncherButton(
                        onClick = { ui.navigate(quickRoutes[id] ?: id) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        cornerRadius = 20.dp,
                        contentPadding = PaddingValues(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 10.dp else 8.dp),
                    ) {
                        val icon = @Composable { Icon(painterResource(routeIcon(id)),null,Modifier.size(if (compact) 19.dp else 19.dp),tint = MaterialTheme.colorScheme.primary) }
                        val caption = @Composable {
                            Column {
                                Text(
                                    ui.t(quickLabel(id)),
                                    fontSize = if (compact) 12.5.sp else 13.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    ui.t(quickDetails[id].orEmpty()),
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (compact) Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(10.dp),verticalAlignment = Alignment.CenterVertically) {
                            icon()
                            caption()
                        } else Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            icon()
                            caption()
                        }
                    }
                }
            }
        }
    }
}
