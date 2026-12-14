package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.com.tmlpocket.feature.installation.*
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SaveManagerPage(ui: LauncherUi, kind: SaveKind) {
    val id = ui.state.optString("activeInstance")
    val instance = ui.state.optJSONArray("instances").objects().firstOrNull { it.optString("id") == id }
    val directory = instance?.optString("directory").orEmpty()
    if (directory.isBlank()) {
        Text(ui.t("无法读取当前实例。"), color = MaterialTheme.colorScheme.error)
        return
    }
    key(kind, id, directory) {
        InstanceSaveList(ui, kind, File(directory), instance?.libraryString("versionId")?.ifBlank { null })
    }
}

private data class SaveListing(val entries: List<SaveEntry>, val content: File?, val cache: File?, val library: PlayerLibrary?,
                               val favorites: Set<String>)

@Composable
private fun InstanceSaveList(ui: LauncherUi, kind: SaveKind, userData: File, versionId: String?) {
    val context = LocalContext.current.applicationContext
    val storage = remember(context) { GameStorage(context) }
    val repository = remember(context) { SaveRepository(context, storage) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = kind == SaveKind.PLAYER
    var revision by remember { mutableIntStateOf(0) }
    var listing by remember { mutableStateOf<SaveListing?>(null) }
    var loadError by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var operation by remember { mutableStateOf("") }
    val instanceChanged = "当前实例已更改，请重新选择存档。"

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) revision++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var savingFavorite by remember { mutableStateOf(false) }
    val gameRunning = ui.state.optBoolean("gameRunning")
    val language = ui.language
    LaunchedEffect(revision, ui.saveImportRevision, versionId, operation, language, gameRunning) {
        if (operation.isNotEmpty()) return@LaunchedEffect
        listing = null
        loadError = ""
        try {
            listing = withContext(Dispatchers.IO) {
                check(storage.userData() == userData) { instanceChanged }
                if (!gameRunning) repository.migrateFavorites(userData, kind)
                val entries = repository.list(kind)
                val folder = File(userData.canonicalFile, kind.folder)
                check(entries.all { it.file.parentFile == folder }) { instanceChanged }
                val installation = GamePackageInstaller(storage.packageRoot).installation(versionId)
                val content = installation?.contentRoot
                check(storage.userData() == userData) { instanceChanged }
                SaveListing(entries, content, if (player) null else SavePreviewReader.textureCache(content, context.noBackupFilesDir),
                    if (player) PlayerLibrary(context, userData, installation, language) else null,
                    SaveFavorites(userData).list(kind))
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) { loadError = failure.localizedMessage ?: ui.t("操作失败，请刷新后重试。") }
    }

    fun mutate(label: String, action: () -> Int) {
        if (operation.isNotEmpty()) return
        if (ui.state.optBoolean("busy") || ui.state.optBoolean("gameRunning")) {
            feedback = ui.t("请等待当前任务或游戏结束后重试。")
            return
        }
        operation = label
        feedback = ""
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) { action() }
                val result = if (label == "重命名") "已重命名" else "已删除存档数"
                feedback = "${ui.t(result)} · $count"
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { feedback = ui.t(failure.localizedMessage ?: "操作失败，请刷新后重试。") }
            finally {
                operation = ""
                revision++
            }
        }
    }
    val idle = operation.isEmpty() && !savingFavorite
    val editable = idle && listing != null && !ui.state.optBoolean("busy") && !gameRunning
    val entries = listing?.entries.orEmpty()
    LaunchedEffect(feedback) { if (feedback.isNotBlank()) { ui.notify(feedback); feedback = "" } }
    val data = listing
    val library = data?.library
    val rename: (SaveEntry, String) -> Unit = { entry, name ->
        mutate("重命名") {
            if (player) repository.renamePlayer(entry, name) else repository.renameWorld(entry, name)
            1
        }
    }
    val setFavorite: (SaveEntry, Boolean) -> Unit = { entry, value ->
        if (editable && !savingFavorite && data != null) {
            savingFavorite = true
            scope.launch {
                try {
                    val stars = withContext(Dispatchers.IO) { repository.setFavorite(entry, value) }
                    if (listing === data) listing = data.copy(favorites = stars) else revision++
                } catch (cancel: CancellationException) { throw cancel }
                catch (failure: Exception) {
                    feedback = failure.localizedMessage ?: ui.t("操作失败，请刷新后重试。")
                    revision++
                } finally { savingFavorite = false }
            }
        }
    }
    val delete: (SaveEntry) -> Unit = { entry ->
        mutate("正在删除…") {
            repository.deleteConfirmed(listOf(entry))
            1
        }
    }
    when {
        operation.isNotBlank() -> CatalogLoading(ui.t(operation))
        loadError.isNotBlank() -> LibraryCard(loadError) { LibraryButton(ui.t("刷新"), idle) { revision++ } }
        data == null -> CatalogLoading(ui.t("正在读取存档…"))
        entries.isEmpty() -> LibraryCard(ui.t(if (player) "当前实例没有角色存档。" else "当前实例没有世界存档。"))
        library != null -> PlayerCards(ui, library, entries, editable, data.favorites, setFavorite, rename, delete)
        else -> WorldCards(ui, data.content, data.cache, entries, editable, data.favorites, setFavorite, rename, delete)
    }
}
