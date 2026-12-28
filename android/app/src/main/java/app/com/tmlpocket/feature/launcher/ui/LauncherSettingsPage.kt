package app.com.tmlpocket.feature.launcher.ui

import android.graphics.Bitmap
import android.widget.ImageView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.com.tmlpocket.feature.launcher.LauncherAppIcon
import app.com.tmlpocket.feature.launcher.LoadingArtwork
import app.com.tmlpocket.feature.launcher.SpritesheetAnalyzer
import app.com.tmlpocket.feature.launcher.SpritesheetSpec
import app.com.tmlpocket.feature.launcher.ZipFrameInfo
import app.com.tmlpocket.feature.launcher.ZipFrameSequence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal const val projectSite = "https://github.com/FireworkSky/tML-Pocket-Launcher"

@Composable
internal fun LauncherAppIconBadge(ui: LauncherUi, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val preset = LauncherAppIcon.resolvePreset(ui.preferences.optString("launcherIcon", ""))
    val customBitmap = remember(ui.launcherIconVersion) { LauncherAppIcon.loadCustomBitmap(context) }
    if (customBitmap != null) {
        Image(
            bitmap = customBitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(10.dp)),
        )
    } else {
        Image(
            painter = painterResource(LauncherAppIcon.inAppDrawableRes(preset)),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    }
}

@Composable
internal fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) {
    val inset = if (LocalLauncherSkin.current == "liquid") {
        (LocalConfiguration.current.screenWidthDp * .02f).coerceIn(14f, 24f).dp
    } else 0.dp
    LauncherPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(inset), content = content)
    }
}

@Composable
internal fun SettingsHeading(label: String) {
    val liquid = LocalLauncherSkin.current == "liquid"
    Text(
        label,
        if (liquid) Modifier.padding(bottom = 8.dp) else Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 4.dp),
        fontWeight = FontWeight.Bold,
        fontSize = if (liquid) 15.sp else 13.sp,
        lineHeight = 20.sp,
    )
}

private val settingDescriptions = mapOf(
    "文本输入" to "游戏内使用 Android 系统键盘。",
    "MobileJoystick" to "随启动器加载的游戏补丁，提供双摇杆、触屏背包、菜单与地图。",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsRow(
    ui: LauncherUi,
    title: String,
    detail: String = settingDescriptions[title].orEmpty(),
    minHeight: Dp = if (LocalConfiguration.current.screenWidthDp <= 480) 84.dp else 88.dp,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val narrow = maxWidth <= 480.dp
        val rowModifier = Modifier.fillMaxWidth().heightIn(min = minHeight)
            .padding(horizontal = if (narrow) 18.dp else 22.dp, vertical = 10.dp)
        val label: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier) {
                Text(ui.t(title), fontSize = 13.sp, lineHeight = 19.sp)
                if (detail.isNotEmpty()) Text(ui.t(detail), Modifier.padding(top = 4.dp), fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (narrow) {
            Column(rowModifier, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                label(Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    content()
                }
            }
        } else {
            Row(rowModifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                label(Modifier.weight(1f).widthIn(min = 120.dp))
                content()
            }
        }
    }
}

@Composable
internal fun Choice(
    ui: LauncherUi,
    label: String,
    value: String,
    choices: Map<String, String>,
    before: (@Composable () -> Unit)? = null,
    change: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    SettingsRow(ui, label) {
        before?.invoke()
        Box {
            LauncherButton(
                onClick = { expanded = true },
                modifier = Modifier.widthIn(min = 120.dp, max = if (LocalConfiguration.current.screenWidthDp <= 480) 190.dp else 310.dp),
            ) {
                Text(ui.t(choices[value] ?: value), fontSize = 12.sp, maxLines = 2)
                Text("⌄", Modifier.padding(start = 10.dp), fontSize = 13.sp)
            }
            LauncherSelectMenu(expanded, { expanded = false }) {
                choices.forEach { (id, title) ->
                    DropdownMenuItem(text = { Text(ui.t(title)) }, onClick = { expanded = false; change(id) })
                }
            }
        }
    }
}

@Composable
internal fun SettingsBadge(text: String) {
    val colors = MaterialTheme.colorScheme
    val aero = LocalLauncherSkin.current == "aero"
    val shape = MaterialTheme.shapes.small
    Text(
        text,
        Modifier
            .clip(shape)
            .then(
                if (aero) Modifier.aeroControl(radius = 4.dp, selected = true)
                else Modifier.background(colors.primaryContainer, shape)
            )
            .padding(horizontal = 7.dp, vertical = 3.dp),
        fontSize = 11.sp,
        color = if (aero) Color.White else colors.onPrimaryContainer,
    )
}

@Composable
private fun SettingAction(ui: LauncherUi, label: String, click: () -> Unit) {
    TextButton(onClick = click) { Text(ui.t(label), fontSize = 12.sp) }
}

@Composable
internal fun SettingsSheet(
    ui: LauncherUi,
    title: String,
    description: String,
    close: () -> Unit,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    LauncherPopup(close, LauncherPopupKind.Sheet) {
        Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ui.t(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                PackButton("×", accessibility = ui.t("关闭"), click = close)
            }
            if (description.isNotEmpty()) Text(ui.t(description), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            Column(
                Modifier.weight(1f).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun InputSettings(ui: LauncherUi) {
    val instance = ui.state.optString("activeInstance")
    var profile by remember(instance) { mutableStateOf<JSONObject?>(null) }
    var saving by remember(instance) { mutableStateOf(false) }
    LaunchedEffect(instance) {
        try {
            profile = ui.request("controls.read") as JSONObject
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ui.notify(failure.localizedMessage ?: "Android 操作失败")
        }
    }
    val modeIdx = app.com.tmlpocket.feature.launcher.MobileControlsSettings.controlModeIndex(profile)
    SettingsPanel {
        SettingsHeading(ui.t("触控与输入"))
        SettingsRow(ui, "控制模式", "移动界面与 PE 触控按键 / PC 界面 + 虚拟按键与 RAL 布局包 / 纯 PC 界面") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((idx, id, label) in listOf(
                    Triple(0, "Mobile", "移动版"),
                    Triple(1, "Ral", "RAL / 直触"),
                    Triple(2, "Pc", "PC"),
                )) {
                    FilterChip(
                        selected = modeIdx == idx,
                        enabled = profile != null && !saving,
                        onClick = {
                            saving = true
                            ui.run {
                                try {
                                    profile = ui.request("controls.save", params("category" to "controls", "settings" to params("ControlMode" to id))) as JSONObject
                                } finally {
                                    saving = false
                                }
                            }
                        },
                        label = { Text(ui.t(label)) },
                    )
                }
            }
        }
        SettingsRow(ui, "MobileJoystick") { SettingsBadge(ui.t("内置触控系统")) }
        for ((field, title, description) in listOf(
            Triple("AutoHideControlsForKeyboardMouse", "键鼠自动隐藏触控", "使用实体键盘或鼠标时自动隐藏触控按键并切换为桌面快捷栏，轻触屏幕恢复触控。"),
            Triple("ShowModHotkeyWheel", "模组快捷键轮盘", "在游戏内提供 4 向模组快捷轮盘，自动填充怒气、肾上腺素、冲刺与和谐法杖等常用模组键位。"),
            Triple("ShowMouseCursor", "虚拟鼠标", "将触控屏用作触控板：滑动按相对位移移动虚拟光标，轻点单击左键，双击并按住拖动，双指轻点单击右键，双指捏合缩放。下次启动游戏时生效。"),
        )) {
            val modeEnabled = when (field) {
                "AutoHideControlsForKeyboardMouse" -> modeIdx != 2
                "ShowModHotkeyWheel" -> modeIdx == 0
                else -> true
            }
            SettingsRow(ui, title, description) {
                val default = field != "ShowMouseCursor"
                LauncherSwitch(
                    checked = profile?.optBoolean(field, default) ?: default,
                    enabled = profile != null && !saving && modeEnabled,
                    onCheckedChange = { value ->
                        saving = true
                        ui.run {
                            try {
                                profile = ui.request("controls.save", params("category" to "controls", "settings" to params(field to value))) as JSONObject
                            } finally {
                                saving = false
                            }
                        }
                    },
                )
            }
        }
        SettingsRow(ui, "文本输入") { SettingsBadge(ui.t("系统键盘")) }
    }
}

@Composable
internal fun SpritesheetSettingsDialog(
    ui: LauncherUi,
    background: Boolean,
    info: LoadingArtwork.ArtworkInfo,
    version: Int,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    var draft by remember(info) { mutableStateOf(info.spec) }
    var previewBitmap by remember(version, background) { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(version, background) {
        previewBitmap = withContext(Dispatchers.IO) { LoadingArtwork.decodePreviewBitmap(context, background) }
    }

    fun updateGrid(nextCols: Int, nextRows: Int) {
        val oldMax = draft.columns * draft.rows
        val cols = nextCols.coerceIn(1, SpritesheetSpec.MAX_GRID)
        val rows = nextRows.coerceIn(1, SpritesheetSpec.MAX_GRID)
        val newMax = cols * rows
        val nextFrames = if (draft.frameCount == oldMax || draft.frameCount > newMax) newMax else draft.frameCount
        val candidate = draft.copy(
            columns = cols,
            rows = rows,
            frameCount = nextFrames.coerceIn(1, newMax),
            autoDetected = false,
        )
        val smallFrame = maxOf(candidate.frameWidth(info.imageWidth), candidate.frameHeight(info.imageHeight)) <= SpritesheetSpec.CRISP_MAX_SIDE
        draft = if (oldMax == 1 && newMax > 1) candidate.copy(crispPixels = smallFrame) else candidate
    }

    val frameW = draft.frameWidth(info.imageWidth)
    val frameH = draft.frameHeight(info.imageHeight)
    val maxFrames = draft.columns * draft.rows

    LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ui.t("精灵图设置")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(if (background) 96.dp else 72.dp, 72.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = previewBitmap
                        if (bmp != null) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize().padding(4.dp),
                                factory = { ctx ->
                                    ImageView(ctx).apply {
                                        LoadingArtwork.bindSpritesheetView(this, bmp, draft, animate = true, cover = background)
                                    }
                                },
                                update = { view ->
                                    LoadingArtwork.bindSpritesheetView(view, bmp, draft, animate = true, cover = background)
                                },
                                onRelease = { view ->
                                    LoadingArtwork.releaseSpritesheetView(view)
                                    view.setImageDrawable(null)
                                },
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${info.imageWidth}×${info.imageHeight} → ${frameW}×${frameH} px",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (draft.isSpritesheet) {
                                "${draft.columns}×${draft.rows} · ${draft.frameCount} ${ui.t("帧")} · ${draft.fps} FPS"
                            } else {
                                ui.t("单帧静态图片")
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (draft.autoDetected && draft.isSpritesheet) {
                            SettingsBadge(ui.t("自动识别"))
                        }
                    }
                }
                SpritesheetStepperRow(
                    label = ui.t("列数"),
                    valueText = draft.columns.toString(),
                    canDec = draft.columns > 1,
                    canInc = draft.columns < SpritesheetSpec.MAX_GRID,
                    onDec = { updateGrid(draft.columns - 1, draft.rows) },
                    onInc = { updateGrid(draft.columns + 1, draft.rows) },
                )
                SpritesheetStepperRow(
                    label = ui.t("行数"),
                    valueText = draft.rows.toString(),
                    canDec = draft.rows > 1,
                    canInc = draft.rows < SpritesheetSpec.MAX_GRID,
                    onDec = { updateGrid(draft.columns, draft.rows - 1) },
                    onInc = { updateGrid(draft.columns, draft.rows + 1) },
                )
                SpritesheetStepperRow(
                    label = ui.t("总帧数"),
                    valueText = "${draft.frameCount} / $maxFrames",
                    canDec = draft.frameCount > 1,
                    canInc = draft.frameCount < maxFrames,
                    onDec = { draft = draft.copy(frameCount = (draft.frameCount - 1).coerceAtLeast(1), autoDetected = false) },
                    onInc = { draft = draft.copy(frameCount = (draft.frameCount + 1).coerceAtMost(maxFrames), autoDetected = false) },
                )
                SpritesheetStepperRow(
                    label = ui.t("帧率 (FPS)"),
                    valueText = "${draft.fps} FPS",
                    canDec = draft.fps > SpritesheetSpec.MIN_FPS,
                    canInc = draft.fps < SpritesheetSpec.MAX_FPS,
                    onDec = { draft = draft.copy(fps = (draft.fps - 1).coerceAtLeast(SpritesheetSpec.MIN_FPS)) },
                    onInc = { draft = draft.copy(fps = (draft.fps + 1).coerceAtMost(SpritesheetSpec.MAX_FPS)) },
                )
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(ui.t("像素清晰缩放"), fontSize = 13.sp)
                        Text(
                            ui.t("关闭平滑插值，保持像素画边缘锐利。"),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LauncherSwitch(
                        checked = draft.crispPixels,
                        onCheckedChange = { draft = draft.copy(crispPixels = it) },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy && previewBitmap != null,
                onClick = {
                    val bmp = previewBitmap ?: return@TextButton
                    busy = true
                    ui.run {
                        try {
                            draft = withContext(Dispatchers.Default) { SpritesheetAnalyzer.detect(bmp, background) }
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(ui.t("自动识别")) }
            TextButton(enabled = !busy, onClick = onDismiss) { Text(ui.t("取消")) }
        },
        confirmButton = {
            LauncherButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    ui.run {
                        try {
                            withContext(Dispatchers.IO) { LoadingArtwork.saveSpritesheetSpec(context, background, draft) }
                            onSaved()
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(ui.t("保存")) }
        },
    )
}

@Composable
internal fun FrameSequenceSettingsDialog(
    ui: LauncherUi,
    background: Boolean,
    info: LoadingArtwork.ArtworkInfo,
    version: Int,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val file = remember(version, background) { LoadingArtwork.custom(context, background) }
    var draft by remember(info) { mutableStateOf(info.spec) }
    var previewBitmap by remember(version, background) { mutableStateOf<Bitmap?>(null) }
    var zipInfo by remember(version, background) { mutableStateOf<ZipFrameInfo?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(version, background) {
        previewBitmap = withContext(Dispatchers.IO) { LoadingArtwork.decodePreviewBitmap(context, background) }
        zipInfo = withContext(Dispatchers.IO) {
            runCatching { ZipFrameSequence.inspect(file) }.getOrNull()
        }
    }
    val frames = zipInfo?.frameCount ?: info.frameCount

    LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ui.t("帧序列设置")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(if (background) 96.dp else 72.dp, 72.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = previewBitmap
                        val zip = zipInfo
                        if (bmp != null && zip != null) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize().padding(4.dp),
                                factory = { ctx ->
                                    ImageView(ctx).apply {
                                        LoadingArtwork.bindFrameSequenceView(
                                            this, file, zip, draft, animate = true, cover = background, firstFrame = bmp,
                                        )
                                    }
                                },
                                update = { view ->
                                    LoadingArtwork.bindFrameSequenceView(
                                        view, file, zip, draft, animate = true, cover = background, firstFrame = bmp,
                                    )
                                },
                                onRelease = { view ->
                                    LoadingArtwork.releaseSpritesheetView(view)
                                    view.setImageDrawable(null)
                                },
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${info.imageWidth}×${info.imageHeight} px",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "$frames ${ui.t("帧")} · ${draft.fps} FPS",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SettingsBadge(ui.t("ZIP 帧序列"))
                    }
                }
                SpritesheetStepperRow(
                    label = ui.t("帧率 (FPS)"),
                    valueText = "${draft.fps} FPS",
                    canDec = draft.fps > SpritesheetSpec.MIN_FPS,
                    canInc = draft.fps < SpritesheetSpec.MAX_FPS,
                    onDec = { draft = draft.copy(fps = (draft.fps - 1).coerceAtLeast(SpritesheetSpec.MIN_FPS)) },
                    onInc = { draft = draft.copy(fps = (draft.fps + 1).coerceAtMost(SpritesheetSpec.MAX_FPS)) },
                )
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(ui.t("像素清晰缩放"), fontSize = 13.sp)
                        Text(
                            ui.t("关闭平滑插值，保持像素画边缘锐利。"),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LauncherSwitch(
                        checked = draft.crispPixels,
                        onCheckedChange = { draft = draft.copy(crispPixels = it) },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(ui.t("取消")) }
        },
        confirmButton = {
            LauncherButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    ui.run {
                        try {
                            withContext(Dispatchers.IO) { LoadingArtwork.saveSpritesheetSpec(context, background, draft) }
                            onSaved()
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(ui.t("保存")) }
        },
    )
}

@Composable
private fun SpritesheetStepperRow(
    label: String,
    valueText: String,
    canDec: Boolean,
    canInc: Boolean,
    onDec: () -> Unit,
    onInc: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 13.sp)
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clickable(enabled = canDec, onClick = onDec)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .alpha(if (canDec) 1f else 0.35f),
                ) { Text("−", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                Text(
                    valueText,
                    Modifier.widthIn(min = 56.dp).padding(horizontal = 6.dp),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Box(
                    Modifier
                        .clickable(enabled = canInc, onClick = onInc)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .alpha(if (canInc) 1f else 0.35f),
                ) { Text("+", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
internal fun RendererPluginsSheet(
    ui: LauncherUi,
    plugins: List<JSONObject>,
    close: () -> Unit,
) {
    var refreshing by remember { mutableStateOf(false) }
    val anyDownloading = plugins.any { it.optBoolean("downloading") }
    val anyMissing = plugins.any { !it.optBoolean("installed") }
    val colors = MaterialTheme.colorScheme
    SettingsSheet(ui, "渲染器插件", "从官方仓库直接下载并校验渲染器插件，无需单独安装 APK。", close) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (anyMissing) {
                TextButton(
                    enabled = !anyDownloading,
                    onClick = {
                        ui.run {
                            ui.request("renderers.download", params("all" to true))
                            ui.notify(ui.t("开始下载全部渲染器插件。"))
                        }
                    },
                ) { Text(ui.t("下载全部"), fontSize = 12.sp) }
            }
            TextButton(
                enabled = !refreshing && !anyDownloading,
                onClick = {
                    refreshing = true
                    ui.run {
                        try {
                            ui.request("renderers.catalog", params("force" to true))
                        } finally {
                            refreshing = false
                        }
                    }
                },
            ) { Text(ui.t(if (refreshing) "刷新中…" else "刷新列表"), fontSize = 12.sp) }
        }
        if (plugins.isEmpty()) {
            Text(ui.t("暂无可用渲染器插件，点击刷新列表重试。"), fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        plugins.forEach { plugin ->
            val id = plugin.optString("id")
            val name = plugin.optString("name", id)
            val pkg = plugin.optString("packageName")
            val identity = plugin.optString("identity")
            val tag = plugin.optString("tag")
            val sizeBytes = plugin.optLong("sizeBytes", 0L)
            val note = plugin.optString("note")
            val installed = plugin.optBoolean("installed")
            val downloaded = plugin.optBoolean("downloaded")
            val externalInstalled = plugin.optBoolean("externalInstalled")
            val active = plugin.optBoolean("active")
            val downloading = plugin.optBoolean("downloading")
            val progress = plugin.optInt("progress", -1).coerceIn(0, 100)
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.surfaceVariant.copy(alpha = 0.35f))
                    .border(
                        1.dp,
                        if (active) colors.primary else colors.outlineVariant.copy(alpha = 0.6f),
                        shape,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, Modifier.weight(1f, fill = false), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (tag.isNotEmpty()) {
                            Text(tag, fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                        if (sizeBytes > 0L) {
                            Text(librarySize(sizeBytes), fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                        if (active) SettingsBadge(ui.t("使用中"))
                        else if (externalInstalled && !downloaded) SettingsBadge(ui.t("外部安装"))
                    }
                    if (note.isNotEmpty()) {
                        Text(ui.t(note), fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                    if (downloading) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                }
                when {
                    downloading -> Text("${progress}%", fontSize = 12.sp, color = colors.primary)
                    installed -> {
                        if (!active) {
                            SettingAction(ui, "使用") { ui.save("rendererPlugin", identity) }
                        }
                        if (downloaded) {
                            SettingAction(ui, "删除") {
                                ui.run {
                                    ui.request("renderers.delete", params("packageName" to pkg))
                                    ui.notify(ui.t("开始删除渲染器插件") + "：$name")
                                }
                            }
                        }
                    }
                    else -> {
                        SettingAction(ui, "下载") {
                            ui.run {
                                ui.request("renderers.download", params("id" to id))
                                ui.notify(ui.t("开始下载渲染器插件") + "：$name")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TurnipDriversSheet(
    ui: LauncherUi,
    drivers: List<JSONObject>,
    close: () -> Unit,
) {
    var refreshing by remember { mutableStateOf(false) }
    val anyDownloading = drivers.any { it.optBoolean("downloading") }
    val colors = MaterialTheme.colorScheme
    SettingsSheet(
        ui,
        "开源 Turnip 驱动库",
        "精选开源 Mesa Turnip（MIT）驱动，全部通过 16 KiB 页对齐与 SHA-256 校验，直连上游 GitHub Release。",
        close,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                enabled = !refreshing && !anyDownloading,
                onClick = {
                    refreshing = true
                    ui.run {
                        try {
                            ui.request("turnip.catalog", params("force" to true))
                        } finally {
                            refreshing = false
                        }
                    }
                },
            ) { Text(ui.t(if (refreshing) "刷新中…" else "刷新列表"), fontSize = 12.sp) }
        }
        if (drivers.isEmpty()) {
            Text(ui.t("暂无可用 Turnip 驱动，点击刷新列表重试。"), fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        drivers.forEach { driver ->
            val id = driver.optString("id")
            val installedDriverId = driver.optString("installedDriverId")
            val name = driver.optString("name", id)
            val vulkanVersion = driver.optString("vulkanVersion")
            val minApi = driver.optInt("minApi", 28)
            val compatible = driver.optBoolean("compatible", true)
            val sizeBytes = driver.optLong("sizeBytes", 0L)
            val tier = driver.optString("tier")
            val note = driver.optString("note")
            val translatedNote = if (note.isNotEmpty()) ui.t(note) else ""
            val subtitle = when {
                translatedNote.isNotEmpty() && (translatedNote != note || ui.t("需要") == "需要" || tier.isEmpty()) -> translatedNote
                else -> tier
            }
            val installed = driver.optBoolean("installed")
            val active = driver.optBoolean("active")
            val downloading = driver.optBoolean("downloading")
            val progress = driver.optInt("progress", -1).coerceIn(0, 100)
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.surfaceVariant.copy(alpha = 0.35f))
                    .border(
                        1.dp,
                        if (active) colors.primary else colors.outlineVariant.copy(alpha = 0.6f),
                        shape,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            name,
                            Modifier.weight(1f, fill = false),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (vulkanVersion.isNotEmpty()) {
                            Text("Vk $vulkanVersion", fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                        if (sizeBytes > 0L) {
                            Text(librarySize(sizeBytes), fontSize = 11.sp, color = colors.onSurfaceVariant)
                        }
                        if (active) SettingsBadge(ui.t("使用中"))
                        else if (installed) SettingsBadge(ui.t("已安装"))
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(subtitle, fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                    if (!compatible) {
                        Text(
                            "${ui.t("需要")} Android API $minApi+",
                            fontSize = 11.sp,
                            color = colors.error,
                        )
                    }
                    if (downloading) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                }
                when {
                    downloading -> Text("${progress}%", fontSize = 12.sp, color = colors.primary)
                    installed -> {
                        if (!active) {
                            SettingAction(ui, "使用") { ui.save("vulkanDriver", installedDriverId) }
                        }
                        SettingAction(ui, "删除") {
                            ui.run {
                                ui.request("turnip.delete", params("key" to installedDriverId))
                                ui.notify(ui.t("已删除自定义驱动。"))
                            }
                        }
                    }
                    compatible -> {
                        SettingAction(ui, "下载") {
                            ui.run {
                                ui.request("turnip.download", params("id" to id))
                                ui.notify(ui.t("已下载并启用 Turnip 驱动") + "：$name")
                            }
                        }
                    }
                }
            }
        }
    }
}
