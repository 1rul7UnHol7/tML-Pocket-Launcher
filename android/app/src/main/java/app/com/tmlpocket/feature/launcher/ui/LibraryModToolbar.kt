package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import app.com.tmlpocket.R

@Composable
internal fun LibraryModToolbar(
    ui: LauncherUi,
    query: String,
    change: (String) -> Unit,
    filter: String,
    setFilter: (String) -> Unit,
    sort: String,
    setSort: (String) -> Unit,
    updateLabel: String,
    canUpdate: Boolean,
    update: () -> Unit,
    canManage: Boolean,
    manage: (Boolean) -> Unit,
    viewMode: String = "cards",
    onToggleViewMode: () -> Unit = {},
    updateCount: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val skin = LocalLauncherSkin.current
    val liquid = skin == "liquid"
    val pillShape = RoundedCornerShape(if (skin == "tml") 6.dp else 999.dp)
    val pillBg = if (liquid) colors.surface.copy(alpha = 0.68f) else colors.surface

    val subTabsPill: @Composable () -> Unit = {
        Row(
            Modifier
                .height(34.dp)
                .clip(pillShape)
                .background(pillBg)
                .border(1.dp, colors.outline, pillShape)
                .padding(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                ui.t("模组"),
                Modifier
                    .clip(pillShape)
                    .background(colors.primaryContainer)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.primary,
            )
            Text(
                ui.t("资源"),
                Modifier
                    .clip(pillShape)
                    .clickable { ui.navigate("textures") }
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurfaceVariant,
            )
        }
    }

    val searchPill: @Composable (Modifier) -> Unit = { mod ->
        val searchHint = ui.t("搜索模组名称、作者或 ID…")
        Row(
            mod
                .height(34.dp)
                .tutorialTarget(TutorialStep.ManageMods)
                .clip(pillShape)
                .background(pillBg)
                .border(1.dp, colors.outline, pillShape)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val ink = colors.onSurfaceVariant
            Canvas(Modifier.size(13.dp)) {
                drawCircle(ink, 4.2.dp.toPx(), Offset(5.2.dp.toPx(), 5.2.dp.toPx()), style = Stroke(1.3.dp.toPx()))
                drawLine(ink, Offset(8.5.dp.toPx(), 8.5.dp.toPx()), Offset(12.2.dp.toPx(), 12.2.dp.toPx()), 1.3.dp.toPx())
            }
            BasicTextField(
                value = query,
                onValueChange = change,
                modifier = Modifier.weight(1f).semantics { contentDescription = searchHint },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface, fontSize = 12.sp),
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) Text(searchHint, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1)
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                Text(
                    "×",
                    Modifier
                        .clip(pillShape)
                        .clickable { change("") }
                        .padding(horizontal = 4.dp),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }

    @Composable
    fun RowScope.ActionPills(wide: Boolean) {
        ManageDropdownPill(
            ui = ui,
            value = filter,
            options = listOf("all" to "全部", "on" to "已启用", "off" to "已停用", "updates" to "可更新"),
            highlighted = filter != "all",
            shape = pillShape,
            onSelect = setFilter,
        )
        ManageDropdownPill(
            ui = ui,
            value = sort,
            options = listOf(
                "name" to "按名称排序",
                "enabled" to "已启用优先",
                "updates" to "可更新优先",
                "size" to "按大小排序",
                "updated" to "最近变更优先",
            ),
            shortDisplay = if (!wide) when (sort) {
                "name" -> ui.t("名称")
                "enabled" -> ui.t("已启用")
                "updates" -> ui.t("更新")
                "size" -> ui.t("大小")
                else -> ui.t("最近")
            } else null,
            highlighted = sort != "name",
            shape = pillShape,
            onSelect = setSort,
        )
        val updText = ui.t(updateLabel) + if (updateCount > 0) " · $updateCount" else ""
        ManageActionPill(
            label = updText,
            icon = "refresh",
            contentDesc = ui.t(updateLabel),
            highlighted = updateCount > 0,
            enabled = canUpdate,
            shape = pillShape,
            onClick = update,
        )
        ManageActionPill(
            label = ui.t(if (wide) "一键启用" else "全开"),
            contentDesc = ui.t("一键启用"),
            highlighted = false,
            enabled = canManage,
            shape = pillShape,
            onClick = { manage(true) },
        )
        ManageActionPill(
            label = ui.t(if (wide) "一键停用" else "全关"),
            contentDesc = ui.t("一键停用"),
            highlighted = false,
            enabled = canManage,
            shape = pillShape,
            onClick = { manage(false) },
        )
        ManageActionPill(
            label = "",
            icon = if (viewMode == "cards") "compact-list" else "card-grid",
            contentDesc = ui.t(if (viewMode == "cards") "切换紧凑视图" else "切换卡片视图"),
            highlighted = false,
            enabled = true,
            shape = pillShape,
            onClick = onToggleViewMode,
        )
    }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        val wide = maxWidth >= 680.dp
        if (wide) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                subTabsPill()
                searchPill(Modifier.weight(1f))
                ActionPills(wide = true)
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    subTabsPill()
                    searchPill(Modifier.weight(1f))
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ActionPills(wide = false)
                }
            }
        }
    }
}

@Composable
private fun ManageDropdownPill(
    ui: LauncherUi,
    value: String,
    options: List<Pair<String, String>>,
    shortDisplay: String? = null,
    highlighted: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val liquid = LocalLauncherSkin.current == "liquid"
    var open by remember { mutableStateOf(false) }
    val selectedText = shortDisplay ?: ui.t(options.firstOrNull { it.first == value }?.second ?: value)
    Box {
        Row(
            Modifier
                .height(34.dp)
                .clip(shape)
                .background(
                    when {
                        highlighted && liquid -> colors.primary
                        highlighted -> colors.primaryContainer
                        liquid -> colors.surface.copy(alpha = 0.68f)
                        else -> colors.surface
                    },
                )
                .border(1.dp, if (highlighted) colors.primary else colors.outline, shape)
                .clickable { open = true }
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                "$selectedText ⌄",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = when {
                    highlighted && liquid -> colors.onPrimary
                    highlighted -> colors.primary
                    else -> colors.onSurface
                },
                maxLines = 1,
            )
        }
        LauncherSelectMenu(open, { open = false }) {
            options.forEach { (key, label) ->
                DropdownMenuItem(
                    text = { Text(ui.t(label), fontSize = 12.sp) },
                    onClick = { open = false; onSelect(key) },
                )
            }
        }
    }
}

@Composable
private fun ManageActionPill(
    label: String,
    contentDesc: String,
    highlighted: Boolean,
    enabled: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    icon: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val liquid = LocalLauncherSkin.current == "liquid"
    val ink = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.65f)
        highlighted && liquid -> colors.onPrimary
        highlighted -> colors.primary
        else -> colors.onSurface
    }
    Row(
        Modifier
            .height(34.dp)
            .then(when {
                icon == null -> Modifier
                label.isEmpty() -> Modifier.width(48.dp)
                else -> Modifier.widthIn(min = 96.dp, max = 132.dp)
            })
            .clip(shape)
            .background(
                when {
                    !enabled -> colors.surface.copy(alpha = 0.45f)
                    highlighted && liquid -> colors.primary
                    highlighted -> colors.primaryContainer
                    liquid -> colors.surface.copy(alpha = 0.68f)
                    else -> colors.surface
                },
            )
            .border(1.dp, if (highlighted && enabled) colors.primary else colors.outline, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = contentDesc }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) StoreIcon(icon, Modifier.size(if (label.isEmpty()) 22.dp else 18.dp), color = ink)
        if (label.isNotEmpty()) Text(
            label,
            fontSize = if (icon == null) 11.sp else 12.sp,
            fontWeight = if (highlighted || icon != null) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun LibraryManagementToolbar(
    ui: LauncherUi, textures: Boolean, query: String, change: (String) -> Unit, label: String,
    actions: @Composable RowScope.(Boolean) -> Unit,
) {
    val liquid = LocalLauncherSkin.current == "liquid"
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .then(if (liquid) Modifier else Modifier.background(MaterialTheme.colorScheme.surface))
            .padding(vertical = 4.dp)
    ) {
        val compact = maxWidth < (if (textures) 672.dp else 640.dp)
        val separateTabs = !textures && maxWidth < 540.dp
        val search: @Composable RowScope.() -> Unit = {
            if (!separateTabs) LibraryLocalResourceTabs(ui, textures)
            val ink = MaterialTheme.colorScheme.onSurfaceVariant
            val searchSurface =
                if (liquid) Modifier.launcherGlass(GlassRole.Control, 22.dp, capsule = true)
                else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
            val searchWidth = when {
                !textures -> Modifier.weight(1.9f)
                compact -> Modifier.weight(1f)
                else -> Modifier.width(187.dp)
            }
            val narrowSearch = compact && !textures
            Row(
                searchWidth.height(44.dp).tutorialTarget(TutorialStep.ManageMods).then(searchSurface)
                    .padding(horizontal = when { narrowSearch -> 4.dp; liquid -> 14.dp; else -> 12.dp }),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (narrowSearch) 3.dp else 9.dp),
            ) {
                Canvas(Modifier.size(16.dp)) {
                    drawCircle(ink, 5.dp.toPx(), Offset(6.dp.toPx(), 6.dp.toPx()), style = Stroke(1.dp.toPx()))
                    drawLine(ink, Offset(10.dp.toPx(), 10.dp.toPx()), Offset(15.dp.toPx(), 15.dp.toPx()), 1.dp.toPx())
                }
                BasicTextField(query, change, Modifier.weight(1f).semantics { contentDescription = label }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(ink),
                    decorationBox = { inner -> Box { if (query.isEmpty()) Text(label, color = ink, maxLines = 1); inner() } })
            }
        }
        if (compact) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = search)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { actions(compact) }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            search()
            Spacer(Modifier.weight(1f))
            actions(compact)
        }
    }
}

@Composable
internal fun LibraryEmptyMods(ui: LauncherUi, hasMods: Boolean, reset: () -> Unit) {
    val needsAccess = !hasMods && !ui.state.optBoolean("storageGranted", true)
    val title = ui.t(if (hasMods) "没有匹配的模组" else "还没有模组")
    val detail = ui.t(when { hasMods -> "试试其他关键词或清除筛选。"; needsAccess -> "如已将模组放入共享游戏目录，请授予文件访问权限以读取它们。"; else -> "使用右上角「导入」添加本地模组。" })
    val action: @Composable () -> Unit = {
        if (hasMods || needsAccess) LibrarySurfaceButton(ui.t(if (hasMods) "清除筛选" else "授予文件访问权限"), onClick = { if (hasMods) reset() else ui.action("files.permission") }, modifier = Modifier.height(47.dp))
    }
    val liquid = LocalLauncherSkin.current == "liquid"
    val emptyShape = if (liquid) GlassSquircleShape(26.dp) else RoundedCornerShape(18.dp)
    val emptyModifier =
        if (liquid) Modifier.fillMaxWidth().launcherGlass(GlassRole.Panel, 26.dp)
        else Modifier.fillMaxWidth().clip(emptyShape).background(MaterialTheme.colorScheme.secondaryContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, emptyShape)
    BoxWithConstraints(emptyModifier) {
        val compact = maxWidth < 480.dp
        val iconShape = if (liquid) GlassSquircleShape(18.dp) else RoundedCornerShape(18.dp)
        Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 220.dp else 134.dp).padding(if (compact) 14.dp else 18.dp),
            verticalAlignment = if (compact) Alignment.CenterVertically else Alignment.Top, horizontalArrangement = Arrangement.spacedBy(if (compact) 18.dp else 12.dp)) {
            Box(Modifier.size(60.dp).then(if (liquid) Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = .5f), iconShape) else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, iconShape)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.launcher_mod), null, Modifier.size(25.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 20.dp else 4.dp)) {
                if (!compact) action()
                Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (compact) action()
            }
        }
    }
}
