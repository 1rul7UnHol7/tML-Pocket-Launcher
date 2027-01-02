package dev.tmod.studio

import app.com.tmlpocket.R
import app.com.tmlpocket.core.localization.LauncherStrings
import app.com.tmlpocket.feature.settings.LauncherSettings
import app.com.tmlpocket.feature.launcher.ui.LauncherTheme
import androidx.compose.foundation.text.selection.SelectionContainer

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.core.view.ViewCompat
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

internal val LocalStudioText = staticCompositionLocalOf<(String) -> String> { { it } }

private val panelEase = CubicBezierEasing(.23f, 1f, .32f, 1f)

class StudioActivity : ComponentActivity() {
    private val model by viewModels<StudioModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyOrientation(model.landscape)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            LaunchedEffect(model.landscape) { applyOrientation(model.landscape) }
            LaunchedEffect(model.immersive) { updateFullscreen() }
            val settings = remember { LauncherSettings(this) }
            val preferences = remember { settings.read() }
            val translate: (String) -> String = remember {
                val language = settings.localizedContext(preferences).resources.configuration.locales[0].language
                val strings = LauncherStrings(resources)
                return@remember { source: String -> strings.translate(language, source) }
            }
            LauncherTheme(preferences) {
                var action by rememberSaveable { mutableStateOf("open") }
                var name by rememberSaveable { mutableStateOf("") }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                    if (uri != null) model.work {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        model.select(uri, action, name)
                    }
                }
                CompositionLocalProvider(LocalStudioText provides translate) {
                    StudioScreen(model) { a, n ->
                        action = a; name = n
                        runCatching { picker.launch(null) }.onFailure { model.message = "System file picker unavailable" }
                    }
                }
            }
        }
    }
    override fun onStop() { model.checkpoint(); super.onStop() }
    private fun applyOrientation(landscape: Boolean) {
        val direction = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != direction) requestedOrientation = direction
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateFullscreen()
    }
    private fun updateFullscreen() {
        val bars = WindowInsetsCompat.Type.systemBars()
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (model.immersive) controller.hide(bars) else controller.show(bars)
    }
}

@Composable
private fun Tool(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color = muted, click: () -> Unit) {
    IconButton(click, enabled = enabled, modifier = Modifier.size(38.dp)) {
        Icon(icon, label, Modifier.size(20.dp), tint = if (enabled) tint else muted.copy(alpha = .38f))
    }
}

@Composable
internal fun Modifier.avoidLeftCamera(camera: Rect?): Modifier {
    if (camera == null) return this
    var inset by remember(camera) { mutableIntStateOf(0) }
    return onGloballyPositioned {
        val origin = it.positionInWindow()
        inset = if (origin.y < camera.bottom && origin.y + it.size.height > camera.top)
            (camera.right - origin.x.toInt()).coerceAtLeast(0) else 0
    }.absolutePadding(left = with(LocalDensity.current) { inset.toDp() })
}

@Composable
private fun ToolRail(camera: Rect?, actions: List<@Composable () -> Unit>) {
    val density = LocalDensity.current
    var top by remember { mutableIntStateOf(0) }
    val width = with(density) { (camera?.right ?: 0).toDp().coerceAtLeast(40.dp) }
    BoxWithConstraints(Modifier.fillMaxHeight().width(width).background(panel)
        .onGloballyPositioned { top = it.positionInWindow().y.toInt() }) {
        val above = with(density) { camera?.let { (it.top - top).toDp().coerceIn(0.dp, maxHeight) } ?: maxHeight }
        val belowStart = with(density) { camera?.let { (it.bottom - top).toDp().coerceIn(0.dp, maxHeight) } ?: maxHeight }
        val below = maxHeight - belowStart
        val split = when {
            above == 0.dp -> 0
            below < 38.dp && above >= below -> actions.size
            else -> (above / 38.dp).toInt().coerceAtMost(actions.size)
        }
        Column {
            Column(Modifier.fillMaxWidth().height(above).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                for (i in 0 until split) actions[i]()
            }
            Spacer(Modifier.height(belowStart - above))
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                for (i in split until actions.size) actions[i]()
            }
        }
    }
}

@Composable
private fun StudioScreen(m: StudioModel, pick: (String, String) -> Unit) {
    val labelText = LocalStudioText.current
    val context = androidx.compose.ui.platform.LocalContext.current
    AnalyzeBuffer(m)
    LaunchedEffect(m.message) {
        if (m.message.isNotBlank()) { Toast.makeText(context, labelText(m.message), Toast.LENGTH_LONG).show(); m.message = "" }
    }
    val view = LocalView.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    // A small centered camera fits between the title and actions. Keep the full safe
    // inset on wide notches, corner cameras, and screens with too little toolbar space.
    val cutout = WindowInsets.displayCutout
    val topCutout = cutout.getTop(density)
    val cutoutRects = ViewCompat.getRootWindowInsets(view)?.displayCutout?.boundingRects.orEmpty()
    val centerGap = m.immersive && topCutout > 0 && view.width >= with(density) { 400.dp.roundToPx() } &&
        topCutout <= with(density) { 48.dp.roundToPx() } && cutoutRects.isNotEmpty() &&
        cutoutRects.all { it.left >= view.width * .43 && it.right <= view.width * .55 }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val leftInset = cutout.getLeft(density, LayoutDirection.Ltr)
    val leftCamera = cutoutRects.singleOrNull()?.takeIf {
        landscape && leftInset > 0 && it.right in 1..leftInset && it.left >= 0
    }
    val safeEdges = if (leftCamera != null) WindowInsets.systemBars.union(
        cutout.only(WindowInsetsSides.Vertical + WindowInsetsSides.Right))
        else if (centerGap) WindowInsets.systemBars.union(cutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
        else WindowInsets.systemBars.union(cutout)
    val ime = WindowInsets.ime
    val landscapeTyping by remember(landscape, ime, density) {
        derivedStateOf { landscape && ime.getBottom(density) > 0 }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(canvas).windowInsetsPadding(safeEdges)) {
        val wide = maxWidth >= 680.dp || (landscape && maxWidth >= 560.dp)
        val explorerWidth = if (landscape) (maxWidth * .23f).coerceIn(140.dp, 220.dp) else 220.dp
        val keyboard = LocalSoftwareKeyboardController.current
        var typingExplorer by remember(landscapeTyping) { mutableStateOf(false) }
        var typingTools by remember(landscapeTyping) { mutableStateOf(false) }
        var explorer by remember(wide) { mutableStateOf(wide) }
        val treeState = key(m.project?.key) { rememberLazyListState() }
        val explorerVisible = if (landscapeTyping) typingExplorer else explorer
        fun setExplorer(open: Boolean) {
            if (landscapeTyping) typingExplorer = open else explorer = open
        }
        var focusMode by rememberSaveable { mutableStateOf(false) }
        var searching by rememberSaveable { mutableStateOf(false) }
        var dialog by rememberSaveable { mutableStateOf("") }
        var input by rememberSaveable { mutableStateOf("") }
        var menu by remember { mutableStateOf(false) }
        var closing by remember { mutableStateOf<Tab?>(null) }
        val closeTab: (Tab) -> Unit = { if (it.dirty) closing = it else m.close(it) }
        val ready = m.project != null && !m.busy
        val tab = m.active
        fun prompt(kind: String) { input = ""; dialog = kind; menu = false }
        BackHandler(dialog.isEmpty() && (searching || (explorerVisible && !wide) || focusMode)) {
            if (searching) searching = false else if (explorerVisible && !wide) setExplorer(false) else focusMode = false
        }

        Column(Modifier.fillMaxSize().imePadding().onPreviewKeyEvent {
            if (!ready || !it.isCtrlPressed || it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                it.key == Key.P -> prompt("files")
                it.key == Key.F && it.isShiftPressed -> prompt("projectSearch")
                it.key == Key.G && tab != null -> prompt("line")
                it.key == Key.F && tab != null -> searching = !searching
                else -> return@onPreviewKeyEvent false
            }
            true
        }) {
            if (!landscapeTyping) Row(Modifier.fillMaxWidth().background(panel).height(if (landscape) 40.dp else 48.dp).avoidLeftCamera(leftCamera).padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box {
                    if (!focusMode) {
                    Row(Modifier.clickable { menu = true }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.studio), null, Modifier.size(28.dp), tint = accent)
                        Spacer(Modifier.width(6.dp))
                        Text("tMod Studio", color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.Outlined.ArrowDropDown, labelText("Project menu"), Modifier.size(19.dp), tint = muted)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        listOf(labelText("Open mod project") to "open", labelText("Create mod project") to "new").forEach { (label, id) ->
                            DropdownMenuItem(text = { Text(label) }, enabled = ready && !m.building, onClick = { prompt(id) })
                        }
                        if (m.project?.sample == true) DropdownMenuItem(text = { Text(labelText("Export example to ModSources")) }, enabled = ready, onClick = { prompt("export") })
                        DropdownMenuItem(text = { Text(labelText("Quick open")) }, enabled = ready, onClick = { prompt("files") })
                        DropdownMenuItem(text = { Text(labelText("Search project")) }, enabled = ready, onClick = { prompt("projectSearch") })
                        DropdownMenuItem(text = { Text(labelText("Go to line")) }, enabled = tab != null, onClick = { prompt("line") })
                        DropdownMenuItem(text = { Text(labelText("Editor settings")) }, onClick = { prompt("settings") })
                    }
                    } else Text(tab?.name.orEmpty(), Modifier.widthIn(max = 125.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, color = ink)
                }
                if (landscape && !focusMode) FileTabs(m, Modifier.weight(1f), closeTab)
                else Spacer(Modifier.weight(1f))
                Tool(if (focusMode) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                    if (focusMode) labelText("Exit focus mode") else labelText("Focus mode"), tab != null, accent) { focusMode = !focusMode; if (!wide) explorer = false }
                if (wide) {
                    Tool(Icons.Outlined.Undo, labelText("Undo"), ready && tab != null) { tab?.history(true) }
                    Tool(Icons.Outlined.Redo, labelText("Redo"), ready && tab != null) { tab?.history(false) }
                }
                Tool(Icons.Outlined.Save, labelText("Save all"), ready, accent) { m.work { m.saveAll(); m.message = "All files saved" } }
                Row(Modifier.padding(start = 3.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small)
                    .clickable(enabled = ready && !m.building) {
                        if (m.developmentInstalled) m.build() else prompt("build")
                    }.padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(17.dp), tint = typeColor)
                    Text(labelText("Build mod"), fontSize = 12.sp, color = ink)
                }
            }
            HorizontalDivider(color = edge)
            val showRail = !focusMode || landscapeTyping
            Row(Modifier.weight(1f)) {
                key(landscapeTyping) {
                    AnimatedVisibility(showRail,
                        enter = expandHorizontally(tween(200, easing = panelEase), expandFrom = Alignment.Start),
                        exit = shrinkHorizontally(tween(160, easing = panelEase), shrinkTowards = Alignment.Start)) {
                        ToolRail(leftCamera, buildList {
                            if (landscapeTyping) {
                                add { Tool(Icons.Outlined.KeyboardHide, labelText("Hide keyboard")) { keyboard?.hide() } }
                                add { Tool(Icons.Outlined.Code, if (typingTools) labelText("Hide coding shortcuts") else labelText("Show coding shortcuts"), tab != null, if (typingTools) accent else muted) { typingTools = !typingTools } }
                                add { Tool(Icons.Outlined.Save, labelText("Save all"), ready, accent) { m.work { m.saveAll(); m.message = "All files saved" } } }
                            }
                            add { Tool(Icons.Outlined.FolderCopy, labelText("Project explorer"), ready, if (explorerVisible) accent else muted) { setExplorer(!explorerVisible) } }
                            add { Tool(Icons.Outlined.Search, labelText("Find and replace"), tab != null, if (searching) accent else muted) { searching = !searching; if (!wide) setExplorer(false) } }
                            add { Tool(Icons.Outlined.DataObject, labelText("File symbols"), tab != null) { prompt("symbols") } }
                            add { Tool(Icons.Outlined.ManageSearch, labelText("Search project"), ready) { prompt("projectSearch") } }
                            if (!wide) {
                                add { Tool(Icons.Outlined.Undo, labelText("Undo"), ready && tab != null) { tab?.history(true) } }
                                add { Tool(Icons.Outlined.Redo, labelText("Redo"), ready && tab != null) { tab?.history(false) } }
                            }
                            add { Tool(Icons.Outlined.Settings, labelText("Editor settings")) { prompt("settings") } }
                        })
                    }
                }
                // The IME already drives the workspace resize. Start its layout at the
                // final sidebar state so that two independent transitions do not race.
                if (wide) key(landscapeTyping) {
                    AnimatedVisibility(explorerVisible && !focusMode,
                        enter = expandHorizontally(tween(200, easing = panelEase), expandFrom = Alignment.Start),
                        exit = shrinkHorizontally(tween(160, easing = panelEase), shrinkTowards = Alignment.Start)) {
                        Explorer(m, treeState, Modifier.width(explorerWidth), { prompt("add") }, { pick("open", "") }, {})
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.fillMaxSize()) {
                        if (!focusMode && !landscape) FileTabs(m, Modifier.fillMaxWidth(), closeTab)
                        HorizontalDivider(color = edge)
                        if (tab != null) {
                            if (!focusMode && !landscape) Text(m.project?.name.orEmpty() + "   ›   " + tab.path.replace("/", "   ›   "),
                                Modifier.fillMaxWidth().background(panel).padding(horizontal = 10.dp, vertical = 5.dp),
                                color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                            key(tab.path, m.project?.key) {
                                CodeEditor(m, tab, searching, Modifier.weight(1f).fillMaxWidth(), if (showRail) null else leftCamera,
                                    landscapeTyping = landscapeTyping, showShortcuts = !landscapeTyping || typingTools)
                            }
                        } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (m.busy) CircularProgressIndicator() else TextButton(onClick = { setExplorer(true) }) { Text(labelText("Open a project file")) }
                        }
                    }
                    if (!wide) {
                        androidx.compose.animation.AnimatedVisibility(explorerVisible, enter = fadeIn(tween(200)), exit = fadeOut(tween(160))) {
                            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .48f)).clickable { setExplorer(false) })
                        }
                        androidx.compose.animation.AnimatedVisibility(explorerVisible,
                            enter = slideInHorizontally(tween(200, easing = panelEase)) { -it },
                            exit = slideOutHorizontally(tween(160, easing = panelEase)) { -it }) {
                            Explorer(m, treeState, Modifier.width(238.dp), { prompt("add") }, { pick("open", "") }, { setExplorer(false) })
                        }
                    }
                }
            }
            val live = m.analysis?.takeIf { it.path == tab?.path && it.text == tab.value.text }?.issues.orEmpty()
            if (m.buildTitle.isNotEmpty() || live.isNotEmpty())
                BuildOutput(m, live, if (landscapeTyping) 66.dp else if (landscape) 116.dp else 200.dp)
            if (!focusMode && !landscapeTyping) Row(Modifier.fillMaxWidth().background(panel).avoidLeftCamera(leftCamera).padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("●", color = if (tab?.dirty == true) accent else typeColor, fontSize = 9.sp)
                Text(if (m.busy) labelText("Working…") else if (tab?.dirty == true) labelText("Unsaved changes") else if (m.project?.sample == true) labelText("Local example") else labelText("Ready"),
                    Modifier.padding(start = 6.dp), color = ink, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                if (tab != null) {
                    val position = remember(tab.value.text, tab.value.selection.end, labelText) {
                        val pre = tab.value.text.take(tab.value.selection.end)
                        labelText("Line {line}, column {column}")
                            .replace("{line}", (pre.count { it == '\n' } + 1).toString())
                            .replace("{column}", (pre.length - pre.lastIndexOf('\n')).toString())
                    }
                    Text(position + "     " + (if (tab.name.endsWith(".cs")) "C#" else tab.name.substringAfterLast('.').uppercase()), fontSize = 11.sp, color = ink)
                }
            }
        }

        if (dialog == "files" || dialog == "projectSearch") {
            ProjectNavigator(m, dialog == "projectSearch") { dialog = ""; if (!wide) explorer = false }
        } else if (dialog.isNotEmpty()) {
            val titles = mapOf("open" to labelText("Open mod project"), "new" to labelText("Create mod project"), "export" to labelText("Export example project"),
                "add" to labelText("Add file"), "folder" to labelText("Add folder"), "settings" to labelText("Editor settings"), "symbols" to labelText("Symbols in current file"), "build" to labelText("Download development environment"), "line" to labelText("Go to line"))
            val editing = dialog in setOf("new", "add", "folder")
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(titles[dialog].orEmpty()) }, text = {
                Column {
                    when (dialog) {
                        "line" -> OutlinedTextField(input, { input = it.filter(Char::isDigit).take(9) }, singleLine = true, label = { Text(labelText("Line number")) },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                        "open" -> Text(labelText("Select the mod folder containing build.txt."))
                        "export" -> Text(labelText("Select the instance’s ModSources folder to copy the example source and assets there."))
                        "build" -> Text(labelText("Download the .NET 10 development pack (about 6.9 MiB) to continue building this project."))
                        "new", "add", "folder" -> {
                            Text(if (dialog == "new") labelText("Enter the internal mod name, then select the instance’s ModSources folder.") else labelText("Location") + "  " + m.project?.name + "/" + m.parent)
                            OutlinedTextField(input, { input = it }, singleLine = true, label = { Text(if (dialog == "new") labelText("Internal mod name") else labelText("Name")) })
                            if (dialog != "new") TextButton(onClick = { prompt(if (dialog == "add") "folder" else "add") }) { Text(if (dialog == "add") labelText("Create a folder instead") else labelText("Create a file instead")) }
                        }
                        "settings" -> Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text(labelText("Orientation"))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                FilterChip(!m.landscape, { m.useLandscape(false) }, { Text(labelText("Lock to portrait")) })
                                FilterChip(m.landscape, { m.useLandscape(true) }, { Text(labelText("Lock to landscape")) })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(labelText("Immersive full screen"), Modifier.weight(1f))
                                Switch(m.immersive, m::useFullscreen)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(labelText("Editor font size"), Modifier.weight(1f))
                            Tool(Icons.Outlined.Remove, labelText("Zoom out"), m.fontSize > 10) { m.resize(m.fontSize - 1) }
                            Text(m.fontSize.toString()); Tool(Icons.Outlined.Add, labelText("Zoom in"), m.fontSize < 24) { m.resize(m.fontSize + 1) }
                            }
                        }
                        "symbols" -> if (tab != null) {
                            val symbols = remember(tab.value.text) { sourceSymbols(tab.value.text) }
                            if (symbols.isEmpty()) Text(labelText("No C# declarations to navigate to in this file"))
                            LazyColumn { items(symbols) { (label, offset) ->
                                TextButton(onClick = { tab.edit(tab.value.copy(selection = TextRange(offset))); dialog = ""; if (!wide) explorer = false }) { Text(label) }
                            } }
                        }
                    }
                }
            }, confirmButton = {
                TextButton(enabled = !editing || (input.isNotBlank() && (dialog != "new" || input.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")))), onClick = {
                    val selected = dialog; dialog = ""
                    when (selected) {
                        "line" -> if (tab?.gotoLine(input.toIntOrNull() ?: 0) != true) m.message = "Line number outside this file"
                        "open", "new", "export" -> pick(selected, input.trim())
                        "build" -> m.build(installPack = true)
                        "add", "folder" -> m.work { m.add(input, selected == "folder"); if (!wide && selected == "add") explorer = false }
                    }
                }) { Text(when(dialog) { "new", "open", "export" -> labelText("Select folder"); "build" -> labelText("Download and build"); else -> labelText("OK") }) }
            }, dismissButton = { if (dialog !in setOf("symbols", "settings")) TextButton(onClick = { dialog = "" }) { Text(labelText("Cancel")) } })
        }
        closing?.let { t -> AlertDialog(onDismissRequest = { closing = null }, title = { Text(labelText("Close {name}?").replace("{name}", t.name)) },
            text = { Text(labelText("This file has unsaved changes.")) }, confirmButton = { TextButton(onClick = {
                closing = null; m.work { m.saveAll(); m.close(t) }
            }) { Text(labelText("Save and close")) } }, dismissButton = { TextButton(onClick = { closing = null; m.close(t) }) { Text(labelText("Discard changes")) } }) }
    }
}

@Composable
private fun BuildOutput(m: StudioModel, live: List<StudioIssue>, maxDetailHeight: Dp) {
    val labelText = LocalStudioText.current
    val colors = MaterialTheme.colorScheme
    val issues = remember(live, m.buildIssues) {
        (live + m.buildIssues).distinctBy { listOf(it.path, it.line, it.column, it.code, it.message) }.sortedBy { it.warning }
    }
    var output by rememberSaveable { mutableStateOf(false) }
    val errors = issues.count { !it.warning }
    val summary = listOfNotNull(m.buildTitle.takeIf { it.isNotBlank() }?.let(labelText),
        if (errors > 0) labelText("Errors: {count}").replace("{count}", errors.toString()) else null,
        (issues.size - errors).takeIf { it > 0 }?.let { labelText("Warnings: {count}").replace("{count}", it.toString()) }).joinToString("  ·  ")
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        HorizontalDivider(color = edge)
        Row(Modifier.fillMaxWidth().clickable { m.buildExpanded = !m.buildExpanded }
            .heightIn(min = 32.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (m.building) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
            else Icon(if (errors > 0 || m.buildFailed) Icons.Outlined.ErrorOutline else Icons.Outlined.Terminal,
                null, Modifier.size(17.dp), tint = if (errors > 0 || m.buildFailed) colors.error else colors.primary)
            Text(summary, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Icon(if (m.buildExpanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                if (m.buildExpanded) labelText("Hide details") else labelText("Show details"), Modifier.size(20.dp), tint = muted)
        }
        if (m.buildExpanded) {
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(labelText("Issues ({count})").replace("{count}", issues.size.toString()), Modifier.clickable { output = false }.padding(vertical = 4.dp),
                    color = if (!output) accent else muted, style = MaterialTheme.typography.labelLarge)
                Text(labelText("Build output"), Modifier.clickable { output = true }.padding(vertical = 4.dp),
                    color = if (output) accent else muted, style = MaterialTheme.typography.labelLarge)
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxDetailHeight), contentPadding = PaddingValues(bottom = 4.dp)) {
                if (output) {
                    val lines = m.buildDetail.ifBlank { m.buildTitle.ifBlank { labelText("No build output yet") } }
                    items(lines.lines()) { line -> SelectionContainer { Text(line, Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = ink) } }
                } else if (issues.isEmpty()) {
                    item { Text(if (m.buildFailed) m.buildDetail.lines().lastOrNull().orEmpty() else labelText("No diagnostics"),
                        Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = muted) }
                } else items(issues) { issue ->
                    Column(Modifier.fillMaxWidth().clickable(enabled = issue.path != null && !m.busy) { m.locate(issue) }
                        .padding(horizontal = 12.dp, vertical = 5.dp)) {
                        Text("${issue.code}  ${issue.message}", color = if (issue.warning) colors.onSurface else colors.error,
                            style = MaterialTheme.typography.bodyMedium)
                        issue.path?.let { Text(it + " · " + labelText("Line {line}, column {column}").replace("{line}", issue.line.toString()).replace("{column}", issue.column.toString()), color = muted,
                            style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileTabs(m: StudioModel, modifier: Modifier, onClose: (Tab) -> Unit) {
    val labelText = LocalStudioText.current
    Row(modifier.background(panel).horizontalScroll(rememberScrollState())) {
        for (t in m.tabs) {
            val current = m.active == t
            Column(Modifier.background(if (current) canvas else panel)) {
                Spacer(Modifier.fillMaxWidth().height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.clickable(enabled = !m.busy) { m.active = t; m.parent = t.path.substringBeforeLast('/', "") }.padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (t.name.endsWith(".cs")) "C#" else "≡", color = typeColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(t.name, Modifier.padding(horizontal = 7.dp), fontSize = 12.sp, color = if (current) ink else muted)
                    }
                    IconButton(onClick = { onClose(t) }, enabled = !m.busy, modifier = Modifier.size(27.dp)) {
                        Icon(if (t.dirty) Icons.Outlined.Circle else Icons.Outlined.Close, labelText("Close {name}").replace("{name}", t.name), Modifier.size(if (t.dirty) 8.dp else 13.dp), tint = muted)
                    }
                }
                Spacer(Modifier.width(32.dp).height(2.dp).background(if (current) accent else Color.Transparent))
            }
        }
    }
}

private val declaration = Regex("""(?m)^\s*(?:(?:public|private|protected|internal|static|abstract|sealed|partial|virtual|override|async|readonly)\s+)+(?:class|struct|enum|interface|record|[\w<>?.\[\]]+)\s+(\w+)""")
private fun sourceSymbols(source: String) = declaration.findAll(source).map { match ->
    match.groupValues[1] to match.groups[1]!!.range.first
}.toList()

@Composable
private fun Explorer(m: StudioModel, state: LazyListState, modifier: Modifier, add: () -> Unit, open: () -> Unit, afterFile: () -> Unit) {
    val labelText = LocalStudioText.current
    Column(modifier.fillMaxHeight().background(panel).border(1.dp, edge)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(labelText("Project explorer"), Modifier.weight(1f), fontSize = 12.sp, color = muted)
            Tool(Icons.Outlined.Refresh, labelText("Refresh project"), !m.busy) { m.work { m.refresh() } }
        }
        HorizontalDivider(color = edge)
        Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Widgets, null, Modifier.size(15.dp), tint = accent)
            Text(m.project?.name.orEmpty(), Modifier.weight(1f).clickable { m.parent = "" }.padding(6.dp), fontWeight = FontWeight.Bold, color = ink)
            Tool(Icons.Outlined.Add, labelText("Add file or folder"), !m.busy, accent, add)
        }
        val visible by remember(m) {
            derivedStateOf {
                buildList<Pair<Entry, Int>> {
                    fun visit(path: String, depth: Int) {
                        for (entry in m.folders[path].orEmpty()) {
                            add(entry to depth)
                            if (entry.directory && m.expanded[entry.path] == true) visit(entry.path, depth + 1)
                        }
                    }
                    visit("", 0)
                }
            }
        }
        LazyColumn(Modifier.weight(1f), state = state) { items(visible, key = { it.first.path }) { (entry, depth) ->
            Row(Modifier.animateItem(fadeInSpec = null, placementSpec = tween(160, easing = panelEase), fadeOutSpec = null)
                .fillMaxWidth().background(if (entry.path == m.active?.path) MaterialTheme.colorScheme.secondaryContainer else panel)
                .clickable(enabled = !m.busy) { m.work {
                    if (entry.directory) m.toggle(entry.path) else { m.open(entry.path); afterFile() }
                } }.padding(start = (7 + 12 * depth).dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (entry.directory) {
                    Icon(if (m.expanded[entry.path] == true) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, null, Modifier.size(14.dp), tint = muted)
                    Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp), tint = accent)
                } else {
                    Spacer(Modifier.width(14.dp)); Text(if (entry.name.endsWith(".cs")) "C#" else "≡", color = typeColor, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
                Text(entry.name, Modifier.padding(start = 7.dp), color = ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } }
        TextButton(open, enabled = !m.busy && !m.building) { Icon(Icons.Outlined.FolderOpen, null, Modifier.size(17.dp)); Text(labelText("Open project")) }
    }
}
