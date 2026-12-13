package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import app.com.tmlpocket.R
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal const val PERFORMANCE_GUIDE = "低中端设备先选「均衡模式」。长时间游玩容易发热时，试试「省电模式」。高端设备运行大型模组或打 Boss 时，可以试「高性能」。"
internal const val MEMORY_GUIDE = "在「游戏与运行」里查看「内存建议配置」。更换大型模组后再看一次，有「一键应用」时可按当前设备和模组调整内存。游戏主线程核心建议先选「跟随性能模式」。"
internal const val RENDERER_GUIDE = "首次运行先用系统原生 OpenGL ES。支持 Vulkan 的设备可试 Vulkan；若卡顿、黑屏或贴图异常，切换到另一种渲染器。列表中有 ANGLE 时也可试用。每次切换后重启游戏，在同一场景比较。"
internal const val RESOLUTION_GUIDE = "低中端设备建议选 1600 × 720。高端设备可在「自定义分辨率」中按屏幕比例设置 2K（短边 1440，例如 16:9 屏幕填 2560 × 1440）。如果掉帧，先降到 1080p，仍卡顿再试 1600 × 720。下次启动游戏生效。"

internal enum class TutorialStep(val page: String, val title: String, vararg val paragraphs: String) {
    Launch("home", "准备游戏", "首次使用时点这里准备 tModLoader 和 Terraria 资源。准备完成后，同一个按钮会启动游戏。"),
    ModsEntry("home", "模组管理", "在模组管理中启用已安装的模组。要找新模组，可以从首页的下载模组入口进入模组浏览器。"),
    SettingsEntry("home", "设置", "在设置里调整游戏分辨率、性能和启动器外观。"),
    AssetsEntry("home", "游戏本体", "点首页「游戏准备」里的 Terraria，可查看启动器识别到的本体版本。首页已显示「启动游戏」时，就可以直接进入游戏。"),
    Assets("games", "Terraria 资源", "已在启动器安装 GOG 版，或已通过启动器下载 Steam 版？选用该版本即可启动，后续游玩无需再次登录、下载或导入。通过 ZIP 导入的 Steam 版在启动时需要验证所有权。",
        "手机上已安装兼容的 Google Play 版 Terraria 时，启动器可以直接使用它。需要切换来源时点「使用 Android 版」。首次启动会在本机准备资源，无需登录 Steam 或 GOG，也无需另外下载或导入本体。"),
    SearchMods("workshop", "下载模组", "输入模组名称或工坊项目编号并搜索。"),
    DownloadMod("workshop", "下载并安装", "点结果旁的下载按钮安装模组。如果提示缺少前置模组，请查看列表并确认。"),
    QueueEntry("workshop", "下载任务", "点这里查看下载进度。安装完成后，到模组管理启用想玩的模组。"),
    ManageMods("manage", "模组管理", "按名称或作者查找已安装的模组，再切换启用状态。"),
    Tasks("downloads", "下载任务", "在这里查看排队和运行中的任务。下载失败时，可以查看原因并重试。"),
    SearchSettings("settings", "搜索设置…", "输入关键词查找设置，例如分辨率或语言。点搜索结果可打开对应分类。"),
    Performance("settings", "性能与运行", PERFORMANCE_GUIDE, MEMORY_GUIDE),
    Rendering("settings", "游戏渲染", RENDERER_GUIDE, RESOLUTION_GUIDE),
    Versions("versions", "tModLoader 版本", "首次安装推荐最新稳定版。点「前往下载」，在按发行时间排序的稳定版列表中选最上方的版本，再点「下载并安装」。如果模组要求特定版本，请按模组要求选择。"),
}

private const val TOUR_PROGRESS = "launcher-tour"
private const val NOT_STARTED = -1
private const val COMPLETED = "completed"

private class TutorialTarget(val step: TutorialStep) {
    var bounds by mutableStateOf<Rect?>(null)
}

private val LocalTutorialTarget = compositionLocalOf<TutorialTarget?> { null }
internal val LocalReplayTutorial = compositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun Modifier.tutorialTarget(step: TutorialStep): Modifier {
    val target = LocalTutorialTarget.current ?: return this
    if (target.step != step) return this
    DisposableEffect(target) { onDispose { target.bounds = null } }
    return onGloballyPositioned { target.bounds = it.boundsInWindow().takeUnless(Rect::isEmpty) }
}

@Composable
internal fun LauncherTutorialHost(ui: LauncherUi, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val progress = remember(context) { context.getSharedPreferences("launcher-tutorials", Context.MODE_PRIVATE) }
    val steps = TutorialStep.entries
    var index by remember(progress) {
        // The previous home tutorial had three steps. Its final index also represented Skip.
        val saved = progress.getString(TOUR_PROGRESS, null)
        val initial = when (saved) {
            COMPLETED -> steps.size
            null -> when (val home = progress.getInt("v1.home", NOT_STARTED)) {
                in 0..2 -> home
                3 -> steps.size
                else -> NOT_STARTED
            }
            else -> steps.indexOfFirst { it.name == saved }
        }
        mutableIntStateOf(initial)
    }
    val ready = ui.returnToGame == null && ui.state.has("appVersion") && !ui.showRuntimeSetupDialog
    fun move(to: Int) {
        index = to
        progress.edit().putString(TOUR_PROGRESS, steps.getOrNull(to)?.name ?: COMPLETED).apply()
        if (to == steps.size) ui.goHome()
    }
    LaunchedEffect(ready, index, ui.page) {
        if (!ready) return@LaunchedEffect
        if (index == NOT_STARTED && ui.page == "home") move(0)
        val step = steps.getOrNull(index) ?: return@LaunchedEffect
        if (step == TutorialStep.Assets) ui.gameTab = "terraria"
        if (step == TutorialStep.Performance || step == TutorialStep.Rendering) ui.settingSection = step.title
        if (ui.page != step.page) ui.navigate(step.page)
    }
    val step = if (ready) steps.getOrNull(index) else null
    val target = remember(step) { step?.let(::TutorialTarget) }
    var host by remember { mutableStateOf(Rect.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { host = it.boundsInWindow() }) {
        val replay: (() -> Unit)? = if (ready && ui.page == "home") ({ move(0) }) else null
        CompositionLocalProvider(
            LocalTutorialTarget provides target,
            LocalReplayTutorial provides replay,
        ) {
            Box(if (target == null) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearAndSetSemantics {}) { content() }
        }
        if (target != null) {
            val finish = { move(steps.size) }
            BackHandler(onBack = finish)
            val bounds = target.bounds?.intersect(host)?.takeUnless(Rect::isEmpty)?.translate(-host.topLeft)
            TutorialOverlay(ui, target.step, bounds, index, steps.size, { move(it) }, finish)
        }
    }
}

@Composable
private fun TutorialOverlay(ui: LauncherUi, step: TutorialStep, bounds: Rect?, index: Int, count: Int, move: (Int) -> Unit, finish: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val title = ui.t(step.title)
    Box(Modifier.fillMaxSize().semantics { paneTitle = title }) {
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        }) {
            val shade = Color(0xff111a2a).copy(alpha = .67f)
            if (bounds == null) drawRect(shade) else {
                val focus = bounds.inflate(3.dp.toPx())
                val outline = Path().apply { addRoundRect(RoundRect(focus, CornerRadius(10.dp.toPx()))) }
                clipPath(outline, ClipOp.Difference) { drawRect(shade) }
                drawPath(outline, Color.White.copy(alpha = .23f), style = Stroke(5.dp.toPx()))
                drawPath(outline, Color.White.copy(alpha = .94f), style = Stroke(1.5.dp.toPx()))
            }
        }
        Layout(content = {
            Surface(
                shape = RoundedCornerShape(14.dp), color = colors.surface,
                border = BorderStroke(1.dp, colors.outline.copy(alpha = .45f)), shadowElevation = 8.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                        Image(painterResource(R.drawable.launcher_forest), null, Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop, alignment = Alignment.CenterEnd)
                        Spacer(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
                            Color(0xff142a31), Color(0xe0243937), Color(0xaa182f39),
                        ))))
                        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(title, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold)
                            Text("${index + 1} / $count", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    LinearProgressIndicator(progress = { (index + 1f) / count }, modifier = Modifier.fillMaxWidth().height(3.dp),
                        color = colors.primary, trackColor = colors.outline.copy(alpha = .18f), drawStopIndicator = {})
                    step.paragraphs.forEach { paragraph ->
                        Text(ui.t(paragraph), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                    }
                    if (step == TutorialStep.AssetsEntry && ui.state.optBoolean("ready")) {
                        OutlinedButton(
                            onClick = {
                                finish()
                                ui.action("launch")
                            },
                            enabled = !ui.launching && !ui.state.optBoolean("launchBlocked", ui.state.optBoolean("busy")),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        ) { Text(ui.t("启动游戏")) }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (index < count - 1) TextButton(onClick = finish) { Text(ui.t("跳过教程"), color = colors.onSurfaceVariant) }
                        if (step == TutorialStep.Versions) TextButton(onClick = finish) { Text(ui.t("完成")) }
                        Spacer(Modifier.weight(1f))
                        if (index > 0) TextButton(onClick = { move(index - 1) }) { Text(ui.t("上一步")) }
                        Button(onClick = {
                            if (step == TutorialStep.Versions) {
                                finish()
                                ui.chooseGuidedTml()
                            } else move(index + 1)
                        }, shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(ui.t(if (step == TutorialStep.Versions) "前往下载" else "下一步"))
                            Spacer(Modifier.width(4.dp))
                            Icon(painterResource(R.drawable.launcher_chevron),
                                null, Modifier.size(14.dp))
                        }
                    }
                }
            }
        }, modifier = Modifier.fillMaxSize()) { children, space ->
            val margin = 12.dp.roundToPx().coerceAtMost(minOf(space.maxWidth, space.maxHeight) / 2)
            val width = minOf(344.dp.roundToPx(), space.maxWidth - 2 * margin)
            val card = children.single().measure(Constraints(minWidth = width, maxWidth = width, maxHeight = space.maxHeight - 2 * margin))
            fun fit(x: Int, y: Int) = IntOffset(x.coerceIn(margin, space.maxWidth - margin - width),
                y.coerceIn(margin, space.maxHeight - margin - card.height))
            val position = if (bounds == null) fit((space.maxWidth - width) / 2, space.maxHeight - card.height - margin)
            else {
                val x = bounds.center.x.toInt() - width / 2
                val y = bounds.center.y.toInt() - card.height / 2
                val candidates = listOf(
                    fit(x, bounds.bottom.toInt() + margin), fit(x, bounds.top.toInt() - margin - card.height),
                    fit(bounds.right.toInt() + margin, y), fit(bounds.left.toInt() - margin - width, y),
                )
                candidates.minBy { offset ->
                    val overlap = bounds.inflate(margin.toFloat()).intersect(Rect(offset.x.toFloat(), offset.y.toFloat(),
                        (offset.x + width).toFloat(), (offset.y + card.height).toFloat()))
                    overlap.width.coerceAtLeast(0f) * overlap.height.coerceAtLeast(0f)
                }
            }
            layout(space.maxWidth, space.maxHeight) { card.place(position.x, position.y) }
        }
    }
}
