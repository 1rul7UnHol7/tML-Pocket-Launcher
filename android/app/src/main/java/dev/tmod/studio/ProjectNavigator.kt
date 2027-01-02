package dev.tmod.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal data class SearchHit(val path: String, val line: Int = 0, val start: Int = 0, val preview: String = "")
internal data class SearchPage(val hits: List<SearchHit>, val skipped: Int, val limited: Boolean)
private val extensions = setOf("cs", "csproj", "txt", "json", "hjson", "xml", "md", "props", "targets", "fx", "csv", "yaml", "yml")

internal suspend fun Workspace.searchProject(query: String, content: Boolean, buffers: Map<String, String>): SearchPage {
    val hits = mutableListOf<SearchHit>()
    val dirs = ArrayDeque<String>()
    dirs.add("")
    var skipped = 0
    while (dirs.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        for (file in list(dirs.removeFirst())) {
            currentCoroutineContext().ensureActive()
            if (file.directory) { dirs.add(file.path); continue }
            if (file.name.substringAfterLast('.').lowercase() !in extensions) continue
            if (!content) {
                if (file.path.contains(query, ignoreCase = true)) hits.add(SearchHit(file.path))
            } else {
                val source = buffers[file.path] ?: try {
                    read(file.path).text.removePrefix("\uFEFF").replace("\r\n", "\n")
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    skipped++; continue
                }
                var offset = 0
                for ((index, line) in source.splitToSequence('\n').withIndex()) {
                    val at = line.indexOf(query, ignoreCase = true)
                    if (at >= 0) {
                        hits.add(SearchHit(file.path, index + 1, offset + at, line.drop((at - 45).coerceAtLeast(0)).trim().take(120)))
                        if (hits.size == 100) return SearchPage(hits, skipped, true)
                    }
                    offset += line.length + 1
                }
            }
            if (hits.size == 100) return SearchPage(hits, skipped, true)
        }
    }
    return SearchPage(hits, skipped, false)
}

@Composable
internal fun ProjectNavigator(m: StudioModel, startContent: Boolean, onDismiss: () -> Unit) {
    val labelText = LocalStudioText.current
    var content by rememberSaveable { mutableStateOf(startContent) }
    var query by rememberSaveable { mutableStateOf("") }
    var page by remember { mutableStateOf<SearchPage?>(null) }
    var error by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, content, m.project?.key) {
        page = null; error = ""
        if (content && query.isBlank()) return@LaunchedEffect
        delay(180)
        try { page = m.search(query, content) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.localizedMessage ?: labelText("Could not read project") }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(labelText("Project navigation")) }, text = {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!content, { content = false }, { Text(labelText("Find files")) })
                FilterChip(content, { content = true }, { Text(labelText("Search code")) })
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                label = { Text(if (content) labelText("Text in project") else labelText("File name or path")) })
            val result = page
            when {
                error.isNotEmpty() -> Text(labelText(error))
                content && query.isBlank() -> Unit
                result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> {
                    if (result.limited || result.skipped > 0 || result.hits.isEmpty())
                        Text(listOfNotNull(if (result.limited) labelText("Showing the first 100 results") else if (result.hits.isEmpty()) labelText("No matches") else null,
                            if (result.skipped > 0) labelText("Unreadable files skipped: {count}").replace("{count}", result.skipped.toString()) else null).joinToString(" · "))
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(result.hits) { hit ->
                            Column(Modifier.fillMaxWidth().clickable {
                                onDismiss()
                                m.work {
                                    m.open(hit.path)
                                    val tab = m.active ?: return@work
                                    if (hit.line > 0) {
                                        val source = tab.value.text
                                        if (source.regionMatches(hit.start, query, 0, query.length, true))
                                            tab.edit(tab.value.copy(selection = TextRange(hit.start, hit.start + query.length), composition = null))
                                        else tab.gotoLine(hit.line)
                                    }
                                }
                            }.padding(vertical = 8.dp)) {
                                Text(if (hit.line == 0) hit.path else "${hit.path} · ${hit.line}", color = if (content) accent else ink,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (hit.line > 0) Text(hit.preview, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(labelText("Close")) } })
}
