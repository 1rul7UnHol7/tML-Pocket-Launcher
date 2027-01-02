package dev.tmod.studio

import android.graphics.Rect
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

internal val ink: Color @Composable get() = MaterialTheme.colorScheme.onSurface
internal val muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
internal val accent: Color @Composable get() = MaterialTheme.colorScheme.primary
internal val canvas: Color @Composable get() = MaterialTheme.colorScheme.background
internal val panel: Color @Composable get() = MaterialTheme.colorScheme.surface
internal val edge: Color @Composable get() = MaterialTheme.colorScheme.outlineVariant
internal val typeColor: Color @Composable get() =
    if (canvas.luminance() < .45f) Color(0xff8ed8c0) else Color(0xff196455)

@Composable
internal fun CodeEditor(
    m: StudioModel, tab: Tab, search: Boolean, modifier: Modifier = Modifier,
    camera: Rect? = null, landscapeTyping: Boolean, showShortcuts: Boolean
) {
    val labelText = LocalStudioText.current
    val value = tab.value
    val cs = tab.name.endsWith(".cs", true)
    val colors = MaterialTheme.colorScheme
    val type = typeColor
    val colorizer = remember(m.api, cs, colors, type) {
        if (cs) CSharpColor(m.api.keys, colors.primary, type, colors.onSurfaceVariant, colors.background.luminance() < .45f)
        else VisualTransformation.None
    }
    val vert = rememberScrollState()
    val horiz = rememberScrollState()
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var focused by remember { mutableStateOf(false) }
    var manualHints by remember { mutableStateOf(false) }
    val cursor = value.selection.end
    val head = value.text.substring((cursor - 128).coerceAtLeast(0), cursor)
    val prefix = head.takeLastWhile { it.isLetterOrDigit() || it == '_' }
    val before = head.dropLast(prefix.length)
    val memberAccess = before.endsWith('.')
    val receiver = if (memberAccess) before.dropLast(1).takeLastWhile { it.isLetterOrDigit() || it == '_' } else ""
    val analysis = m.analysis?.takeIf { it.path == tab.path && it.text == value.text }
    val semantic = analysis?.takeIf { it.cursor == cursor }?.suggestions.orEmpty()
    val marked = remember(analysis?.issues, m.buildIssues, tab.path, value.text) {
        (analysis?.issues.orEmpty() + m.buildIssues.filter { it.path == tab.path && it.fingerprint == value.text.hashCode() })
            .filterNot { it.warning }.map { it.offset(value.text) to it.length.coerceIn(1, 80) }.distinct()
    }
    val suggestions = remember(prefix, receiver, memberAccess, m.api, focused, manualHints, cs, semantic) {
        if (!cs || (!manualHints && (!focused || (!memberAccess && prefix.length < 2)))) emptyList()
        else (semantic.asSequence() + (if (!memberAccess) (m.api.keys.asSequence() + keywords.asSequence()) else m.api[receiver].orEmpty().asSequence())).distinct()
            .filter { it.startsWith(prefix, true) && it != prefix }.take(14).toList()
    }
    var pinchSize by remember { mutableIntStateOf(0) }
    val size = if (pinchSize > 0) pinchSize else m.fontSize
    val lineSpacing = if (landscapeTyping) 4 else 8
    val style = TextStyle(color = ink, fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = (size + lineSpacing).sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false))
    val completionItems: @Composable () -> Unit = {
        for (word in suggestions) Text(word, Modifier.clickable(enabled = !m.busy) {
            var end = cursor
            while (end < value.text.length && (value.text[end].isLetterOrDigit() || value.text[end] == '_')) end++
            tab.insert(word, cursor - prefix.length, end)
            manualHints = false
        }.padding(horizontal = 10.dp, vertical = 7.dp), color = typeColor, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
    Column(modifier) {
        if (search) Box(Modifier.fillMaxWidth().background(panel).avoidLeftCamera(camera)) {
            FindBar(tab, !m.busy) { m.message = it }
        }
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Box(Modifier.weight(1f).fillMaxHeight().avoidLeftCamera(camera).onSizeChanged { viewport = it }.pinchFont(tab, { m.fontSize },
                { pinchSize = it }, {
                    if (pinchSize > 0) m.resize(pinchSize)
                    pinchSize = 0
                })) {
                val density = LocalDensity.current
                val gutter = 45.dp
                val topPadding = if (landscapeTyping) 2.dp else 10.dp
                val bottomPadding = if (landscapeTyping) 4.dp else 30.dp
                LaunchedEffect(cursor, layout, pinchSize, density, topPadding) {
                    if (pinchSize > 0) return@LaunchedEffect
                    val l = layout ?: return@LaunchedEffect
                    if (cursor > l.layoutInput.text.length) return@LaunchedEffect
                    val rect = l.getCursorRect(cursor)
                    val margin = with(density) { (topPadding + 2.dp).toPx() }
                    snapshotFlow { viewport }.collect { size ->
                        if (size == IntSize.Zero) return@collect
                        if (rect.bottom + margin > vert.value + size.height) vert.scrollTo((rect.bottom + margin - size.height).toInt().coerceAtLeast(0))
                        else if (rect.top < vert.value) vert.scrollTo(rect.top.toInt().coerceAtLeast(0))
                        val available = size.width - with(density) { (gutter + 16.dp).toPx() }
                        if (rect.left < horiz.value) horiz.scrollTo(rect.left.toInt())
                        else if (rect.right > horiz.value + available) horiz.scrollTo((rect.right - available + margin).toInt())
                    }
                }
                Row(Modifier.fillMaxSize().verticalScroll(vert).padding(top = topPadding, bottom = bottomPadding)) {
                    val lineCount = remember(value.text) { value.text.count { it == '\n' } + 1 }
                    Text(remember(lineCount) { (1..lineCount).joinToString("\n") }, Modifier.width(gutter).padding(end = 8.dp),
                        style = style.copy(color = muted.copy(alpha = .72f), textAlign = TextAlign.End))
                    Box(Modifier.fillMaxWidth().horizontalScroll(horiz).padding(horizontal = 7.dp)) {
                        BasicTextField(value, { next ->
                            if (next.text.length == value.text.length + 1 && next.selection.collapsed &&
                                next.selection.end > 0 && next.text[next.selection.end - 1] == '\n' && value.selection.collapsed) {
                                val prefixLine = value.text.take(value.selection.start).substringAfterLast('\n')
                                val indent = prefixLine.takeWhile { it == ' ' || it == '\t' } + if (prefixLine.trimEnd().endsWith('{')) "    " else ""
                                val at = next.selection.end
                                tab.edit(TextFieldValue(next.text.replaceRange(at, at, indent), TextRange(at + indent.length)))
                            } else tab.edit(next)
                        }, Modifier.layout { measurable, limits ->
                            val width = (viewport.width - (gutter + 16.dp).roundToPx()).coerceAtLeast(60.dp.roundToPx())
                            val height = (viewport.height - (topPadding + bottomPadding).roundToPx()).coerceAtLeast(30.dp.roundToPx())
                            val field = measurable.measure(limits.copy(minWidth = limits.constrainWidth(width), minHeight = limits.constrainHeight(height)))
                            layout(field.width, field.height) { field.placeRelative(0, 0) }
                        }
                            .drawWithContent {
                                drawContent()
                                val current = layout ?: return@drawWithContent
                                if (current.layoutInput.text.text != value.text) return@drawWithContent
                                for ((offset, length) in marked) {
                                    val rect = current.getCursorRect(offset)
                                    val end = (offset + length).coerceAtMost(value.text.length)
                                    val right = if (current.getLineForOffset(offset) == current.getLineForOffset(end))
                                        current.getCursorRect(end).left else current.getLineRight(current.getLineForOffset(offset))
                                    var x = rect.left
                                    val limit = right.coerceAtLeast(x + 6.dp.toPx())
                                    var raised = false
                                    while (x < limit) {
                                        val next = minOf(x + 2.dp.toPx(), limit)
                                        val y = rect.bottom - 1.dp.toPx()
                                        drawLine(colors.error, Offset(x, if (raised) y - 1.5.dp.toPx() else y),
                                            Offset(next, if (raised) y else y - 1.5.dp.toPx()), strokeWidth = 1.dp.toPx())
                                        x = next
                                        raised = !raised
                                    }
                                }
                            }
                            .semantics { contentDescription = labelText("Source editor") }.onFocusChanged { focused = it.isFocused }
                            .onPreviewKeyEvent {
                                if (it.type != KeyEventType.KeyDown) false
                                else when {
                                    it.isCtrlPressed && it.key == Key.S -> { m.work { m.saveAll(); m.message = "All files saved" }; true }
                                    it.isCtrlPressed && it.key == Key.Spacebar -> { manualHints = true; true }
                                    it.isCtrlPressed && it.key == Key.Z -> { tab.history(!it.isShiftPressed); true }
                                    it.isCtrlPressed && it.key == Key.Slash -> { if (!m.busy) tab.editLines(LineEdit.COMMENT); true }
                                    it.key == Key.Tab -> {
                                        if (!m.busy) {
                                            if (it.isShiftPressed) tab.editLines(LineEdit.OUTDENT)
                                            else if (!tab.value.selection.collapsed) tab.editLines(LineEdit.INDENT)
                                            else tab.insert("    ")
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            }, textStyle = style, visualTransformation = colorizer,
                            readOnly = m.busy, cursorBrush = SolidColor(accent), onTextLayout = { layout = it },
                            keyboardOptions = KeyboardOptions(autoCorrect = false, keyboardType = KeyboardType.Text))
                    }
                }
            }
            if (landscapeTyping && suggestions.isNotEmpty()) {
                Column(Modifier.fillMaxHeight().fillMaxWidth(.20f).background(MaterialTheme.colorScheme.secondaryContainer).verticalScroll(rememberScrollState())) {
                    completionItems()
                }
            }
        }
        if (!landscapeTyping && suggestions.isNotEmpty()) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).avoidLeftCamera(camera).horizontalScroll(rememberScrollState())) {
            completionItems()
        }
        if (showShortcuts) {
            HorizontalDivider(color = edge)
            Row(Modifier.fillMaxWidth().background(panel).avoidLeftCamera(camera), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (key in listOf("Complete", "←", "→", "↹", "{", "}", "(", ")", "[", "]", ";", ".", "=", "<", ">", "\"")) {
                    SymbolKey(key, !m.busy, press = { when (key) {
                            "Complete" -> manualHints = !manualHints
                            "←", "→" -> tab.moveCursor(key == "→")
                            "↹" -> if (value.selection.collapsed) tab.insert("    ") else tab.editLines(LineEdit.INDENT)
                            else -> tab.symbol(key)
                        } }, alternate = tab::symbol)
                }
                }
                var actions by remember { mutableStateOf(false) }
                CursorPad(tab, !m.busy, layout)
                val keyboard = LocalSoftwareKeyboardController.current
                Box {
                    Text(labelText("Line actions"), Modifier.clickable(enabled = !m.busy) { actions = true }.padding(horizontal = 10.dp, vertical = 8.dp),
                        color = accent, fontSize = 12.sp)
                    DropdownMenu(actions, { actions = false }) {
                        LineEdit.entries.forEach { command ->
                            DropdownMenuItem(text = { Text(labelText(command.title)) }, onClick = { actions = false; tab.editLines(command) })
                        }
                        DropdownMenuItem(text = { Text(labelText("Hide keyboard")) }, onClick = { actions = false; keyboard?.hide() })
                    }
                }
            }
        }
    }
}

@Composable
private fun FindBar(tab: Tab, writable: Boolean, feedback: (String) -> Unit) {
    val labelText = LocalStudioText.current
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    fun find() {
        if (query.isEmpty()) return
        val text = tab.value.text
        val next = text.indexOf(query, tab.value.selection.max).takeIf { it >= 0 } ?: text.indexOf(query)
        if (next < 0) feedback("No matches found")
        else tab.edit(tab.value.copy(selection = TextRange(next, next + query.length)))
    }
    Column(Modifier.fillMaxWidth().background(panel).padding(horizontal = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SearchInput(query, { query = it }, labelText("Find text"), Modifier.weight(1f))
            TextButton(onClick = { find() }) { Text(labelText("Next item")) }
            TextButton(onClick = { replacing = !replacing }) { Text(labelText("Replace")) }
        }
        if (replacing) Row(verticalAlignment = Alignment.CenterVertically) {
            SearchInput(replacement, { replacement = it }, labelText("Replace with"), Modifier.weight(1f))
            TextButton(enabled = writable, onClick = {
                if (query.isNotEmpty() && tab.value.getSelectedText().text == query) tab.insert(replacement)
                find()
            }) { Text(labelText("Replace current match")) }
            TextButton(enabled = writable && query.isNotEmpty(), onClick = {
                val source = tab.value.text
                val changed = source.replace(query, replacement)
                if (changed == source) feedback("Nothing to replace")
                else tab.edit(TextFieldValue(changed, TextRange(tab.value.selection.min.coerceAtMost(changed.length))))
            }) { Text(labelText("Replace all")) }
        }
    }
}

@Composable
private fun SearchInput(text: String, update: (String) -> Unit, hint: String, modifier: Modifier) {
    val labelText = LocalStudioText.current
    BasicTextField(text, update, modifier.background(canvas, MaterialTheme.shapes.small).padding(8.dp), singleLine = true,
        textStyle = TextStyle(color = ink, fontSize = 14.sp), cursorBrush = SolidColor(accent),
        decorationBox = { inner -> Box { if (text.isEmpty()) Text(labelText(hint), color = muted, fontSize = 13.sp); inner() } })
}
