package dev.tmod.studio

import app.com.tmlpocket.feature.mods.ModDevelopmentPack
import kotlinx.coroutines.isActive
import kotlinx.coroutines.NonCancellable
import android.app.Application
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import org.tukaani.xz.XZInputStream

internal class Tab(val path: String, source: Source) {
    private val bom = source.text.startsWith('\uFEFF')
    private val eol = if ("\r\n" in source.text) "\r\n" else "\n"
    var saved by mutableStateOf(source.text.removePrefix("\uFEFF").replace("\r\n", "\n"))
    var version = source.version
    var value by mutableStateOf(TextFieldValue(saved))
        private set
    val dirty get() = value.text != saved
    val name get() = path.substringAfterLast('/')
    private val undo = ArrayDeque<TextFieldValue>()
    private val redo = ArrayDeque<TextFieldValue>()
    fun edit(next: TextFieldValue) {
        if (value.text != next.text) {
            val limit = (1_000_000 / value.text.length.coerceAtLeast(1)).coerceIn(2, 60)
            while (undo.size >= limit) undo.removeFirst()
            undo.addLast(value.copy(composition = null))
            redo.clear()
        }
        value = next
    }
    fun history(back: Boolean) {
        val from = if (back) undo else redo
        val to = if (back) redo else undo
        if (from.isNotEmpty()) { to.addLast(value); value = from.removeLast() }
    }
    fun insert(text: String, start: Int = value.selection.min, end: Int = value.selection.max) {
        edit(TextFieldValue(value.text.replaceRange(start, end, text), TextRange(start + text.length)))
    }
    fun encode(text: String) = (if (bom) "\uFEFF" else "") + text.replace("\n", eol)
}

internal class StudioModel(app: Application, savedState: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(app) {
    private val workspace = Workspace(app)
    private val requestedProject = savedState.get<String>("sourceProject")
    private val session = AtomicFile(File(app.filesDir, requestedProject?.let {
        "editor-session-" + java.util.UUID.nameUUIDFromBytes(it.toByteArray()) + ".json"
    } ?: "editor-session.json"))
    var project by mutableStateOf<Project?>(null)
    val tabs = mutableStateListOf<Tab>()
    val folders = mutableStateMapOf<String, List<Entry>>()
    val expanded = mutableStateMapOf<String, Boolean>()
    var active by mutableStateOf<Tab?>(null)
    var parent by mutableStateOf("")
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var api by mutableStateOf<Map<String, List<String>>>(emptyMap())
    private val prefs = app.getSharedPreferences("editor", 0)
    var landscape by mutableStateOf(prefs.getBoolean("landscape", false))
        private set
    fun useLandscape(enabled: Boolean) {
        landscape = enabled
        prefs.edit().putBoolean("landscape", enabled).apply()
    }
    var immersive by mutableStateOf(prefs.getBoolean("immersive", true))
        private set
    fun useFullscreen(enabled: Boolean) {
        immersive = enabled
        prefs.edit().putBoolean("immersive", enabled).apply()
    }
    suspend fun search(query: String, content: Boolean): SearchPage {
        val buffers = tabs.associate { it.path to it.value.text }
        return withContext(Dispatchers.IO) { workspace.searchProject(query, content, buffers) }
    }
    var fontSize by mutableIntStateOf(prefs.getInt("font", 14))
    fun resize(value: Int) { fontSize = value.coerceIn(10, 24); prefs.edit().putInt("font", fontSize).apply() }

    init {
        work {
            val restored = io { requestedProject?.let { workspace.openLocal(File(it)) } ?: workspace.restore() }
            load(restored, true)
            val json = io {
                val xz = runCatching { app.assets.open("tml-api.json.xz") }.getOrNull()
                val text = if (xz != null) {
                    XZInputStream(BufferedInputStream(xz)).bufferedReader().use { it.readText() }
                } else {
                    app.assets.open("tml-api.json").bufferedReader().use { it.readText() }
                }
                JSONObject(text)
            }
            api = io { json.keys().asSequence().associateWith { key ->
                val list = json.getJSONArray(key)
                List(list.length()) { list.getString(it) }
            } }
        }
    }

    fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.localizedMessage ?: "Operation failed. Check folder permissions." }
            finally { busy = false }
        }
    }
    private suspend fun <T> io(op: () -> T): T = withContext(Dispatchers.IO) { op() }

    private suspend fun load(next: Project, restore: Boolean) {
        dismissBuild()
        buildIssues = emptyList()
        analysis = null
        buildExpanded = false
        tabs.clear(); folders.clear(); expanded.clear()
        project = next; parent = ""; active = null
        folders[""] = io { workspace.list("") }
        val last = if (restore) io { runCatching { JSONObject(session.readFully().toString(Charsets.UTF_8)) }.getOrNull() } else null
        if (last?.optString("key") == next.key) {
            val docs = last.optJSONArray("tabs") ?: JSONArray()
            for (i in 0 until docs.length()) {
                val doc = docs.getJSONObject(i)
                val path = doc.getString("path")
                val src = runCatching { io { workspace.read(path) } }.getOrNull() ?: continue
                val tab = Tab(path, src)
                if (doc.has("draft")) {
                    tab.edit(TextFieldValue(doc.getString("draft")))
                    tab.version = doc.getString("version")
                }
                val cursor = doc.optInt("cursor").coerceIn(0, tab.value.text.length)
                tab.edit(tab.value.copy(selection = TextRange(cursor)))
                tabs.add(tab)
            }
            active = tabs.find { it.path == last.optString("active") } ?: tabs.firstOrNull()
        }
        if (active == null) {
            val first = if (next.sample || folders[""]?.any { it.name == "Content" } == true)
                runCatching { io { workspace.read("Content/Items/Starblade.cs") } }.getOrNull() else null
            if (first != null) { active = Tab("Content/Items/Starblade.cs", first).also { tabs.add(it) } }
            else folders[""]?.firstOrNull { it.name.endsWith(".cs") || it.name == "build.txt" }?.let { open(it.path) }
        }
        next.warning.takeIf { it.isNotEmpty() }?.let { message = it }
    }

    suspend fun open(path: String) {
        val tab = tabs.find { it.path == path } ?: Tab(path, io { workspace.read(path) }).also { tabs.add(it) }
        active = tab; parent = path.substringBeforeLast('/', "")
    }
    suspend fun toggle(path: String) {
        if (expanded[path] == true) expanded[path] = false
        else { folders[path] = io { workspace.list(path) }; expanded[path] = true }
        parent = path
    }
    suspend fun refresh() {
        for (path in folders.keys.toList()) folders[path] = io { workspace.list(path) }
    }
    suspend fun add(name: String, dir: Boolean) {
        val folder = parent
        val path = io { workspace.add(folder, name.trim(), dir) }
        folders[folder] = io { workspace.list(folder) }
        expanded[folder] = true
        if (!dir) open(path)
    }

    suspend fun saveAll() {
        for (tab in tabs.filter { it.dirty }) {
            val text = tab.value.text
            tab.version = io { workspace.save(tab.path, tab.version, tab.encode(text)) }
            tab.saved = text
        }
        checkpoint()
    }

    private val development = ModDevelopmentPack(app.filesDir)
    val developmentInstalled get() = development.installed
    var building by mutableStateOf(false)
        private set
    var buildTitle by mutableStateOf("")
        private set
    var buildDetail by mutableStateOf("")
        private set
    var analysis by mutableStateOf<BufferAnalysis?>(null)
    var buildIssues by mutableStateOf(emptyList<StudioIssue>())
        private set
    var buildExpanded by mutableStateOf(false)
    fun locate(issue: StudioIssue) = work {
        val path = issue.path ?: return@work
        open(path)
        val tab = requireNotNull(active)
        val at = issue.offset(tab.value.text)
        tab.edit(tab.value.copy(selection = TextRange(at), composition = null))
        buildExpanded = false
    }

    var buildFailed by mutableStateOf(false)
        private set

    fun dismissBuild() { if (!building) buildTitle = "" }

    fun build(installPack: Boolean = false) {
        if (project == null || building || busy) return
        val context = getApplication<Application>()
        busy = true
        building = true
        buildFailed = false
        buildIssues = emptyList()
        buildTitle = "Saving source files…"
        buildDetail = ""
        viewModelScope.launch {
            var snapshot: File? = null
            var preparing = true
            try {
                saveAll()
                val source = io { workspace.snapshotForBuild() }
                snapshot = source
                busy = false
                preparing = false
                if (installPack && !development.installed) {
                    buildTitle = "Downloading the .NET 10 development pack…"
                    val owner = this
                    io { development.install(context.cacheDir, { !owner.isActive }) { label, percent ->
                        owner.launch { buildTitle = "$label · $percent%" }
                    } }
                }
                buildTitle = "Building ${source.name}…"
                val report = kotlinx.coroutines.coroutineScope {
                    val stream = launch {
                        val log = File(source.parentFile, ".build.log")
                        var printed = 0L
                        while (isActive) {
                            kotlinx.coroutines.delay(450)
                            if (!buildExpanded) continue
                            val update = io {
                                val size = log.length().coerceAtMost(256_000)
                                if (size <= printed) null else log.inputStream().use {
                                    val bytes = ByteArray(size.toInt())
                                    java.io.DataInputStream(it).readFully(bytes)
                                    printed = size
                                    bytes.toString(Charsets.UTF_8).replace(source.absolutePath + "/", "")
                                }
                            }
                            if (update != null) buildDetail = update
                        }
                    }
                    try { runModBuild(context, source) } finally { stream.cancel() }
                }
                buildFailed = !report.success
                buildTitle = if (report.success) "Build succeeded · ${source.name}.tmod" else "Build failed"
                buildDetail = report.output
                buildIssues = report.issues
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                buildFailed = true
                buildTitle = "Build failed"
                buildDetail = failure.localizedMessage ?: failure.toString()
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { snapshot?.parentFile?.deleteRecursively() }
                if (preparing) busy = false
                building = false
            }
        }
    }
    suspend fun select(uri: Uri, action: String, name: String) {
        saveAll()
        load(io { workspace.select(uri, action, name) }, false)
        checkpoint()
    }
    fun close(tab: Tab) {
        val index = tabs.indexOf(tab)
        tabs.remove(tab)
        if (active == tab) active = tabs.getOrNull(index.coerceAtMost(tabs.lastIndex))
        checkpoint()
    }
    fun checkpoint() {
        val p = project ?: return
        val docs = JSONArray()
        for (tab in tabs) docs.put(JSONObject().put("path", tab.path).put("cursor", tab.value.selection.end)
            .also { if (tab.dirty) it.put("draft", tab.value.text).put("version", tab.version) })
        val snapshot = JSONObject().put("key", p.key).put("active", active?.path).put("tabs", docs)
        runCatching {
            val stream = session.startWrite()
            try { stream.write(snapshot.toString().toByteArray()); session.finishWrite(stream) }
            catch (e: Exception) { session.failWrite(stream); throw e }
        }.onFailure { message = "Could not save the draft. Save the file manually." }
    }
}
