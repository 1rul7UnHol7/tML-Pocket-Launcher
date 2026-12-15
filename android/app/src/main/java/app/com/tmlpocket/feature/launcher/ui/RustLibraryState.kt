package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.installation.GamePackageInstaller
import app.com.tmlpocket.feature.installation.GameStorage
import app.com.tmlpocket.feature.installation.SaveDocument
import app.com.tmlpocket.feature.installation.SaveEntry
import app.com.tmlpocket.feature.installation.SaveKind
import app.com.tmlpocket.feature.installation.SavePreview
import app.com.tmlpocket.feature.installation.SavePreviewReader
import app.com.tmlpocket.feature.installation.SaveRepository
import app.com.tmlpocket.feature.releases.ReleaseOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Holds reactive async data & local UI filter/sort/selection state for all Phase 2 Rust Library
 * pages (`games`, `versions`, `installed-versions`, `instances`, `manage`, `packs`, `players`,
 * `worlds`, `textures`, `backups`, `files`, `patches`) and uploads decoded thumbnails into the
 * Rust OpenGL ES 3.0 GPU cache.
 */
internal class RustLibraryState(
    private val context: Context,
    private val scope: CoroutineScope,
    private val uploadThumb: (thumbId: Long, w: Int, h: Int, rgba: ByteArray) -> Unit,
) {
    private val appContext = context.applicationContext
    private val storage = GameStorage(appContext)
    private val saveRepo = SaveRepository(appContext, storage)
    private val catalogPrefs = appContext.getSharedPreferences("launcher-catalog", Context.MODE_PRIVATE)
    private val uploadedThumbs = HashSet<Long>()

    val releaseInfo: JSONObject by lazy {
        runCatching {
            appContext.resources.openRawResource(R.raw.tml_release_info).bufferedReader().use { JSONObject(it.readText()) }
        }.getOrDefault(JSONObject())
    }

    // ---- Games / Android PE Inspection ----
    var peInspection by mutableStateOf<JSONObject?>(null)
    var peInspectFailed by mutableStateOf(false)
    var peInspectLoading by mutableStateOf(false)
    var gamesCatalogExpanded by mutableStateOf(false)

    // ---- tModLoader Release Catalog ----
    var catalogSource by mutableStateOf(catalogPrefs.getString("source", "auto") ?: "auto")
    var catalogResolved by mutableStateOf(catalogSource)
    var catalogChannel by mutableStateOf("stable")
    var catalogSort by mutableStateOf("latest")
    var catalogQuery by mutableStateOf("")
    var catalogPage by mutableIntStateOf(1)
    var catalogEntries by mutableStateOf<List<JSONObject>>(emptyList())
    var catalogHasMore by mutableStateOf(false)
    var catalogPinned by mutableStateOf(false)
    var catalogLoading by mutableStateOf(false)
    var catalogError by mutableStateOf("")
    private var catalogLoadedOnce = false

    // ---- Local Mods Manager ----
    var modsQuery by mutableStateOf("")
    var modsFilter by mutableStateOf("all")
    var modsSort by mutableStateOf("name")
    var modsCompact by mutableStateOf(false)
    var modsMatches by mutableStateOf<Map<String, JSONObject?>>(emptyMap())
    var modsCheckingUpdates by mutableStateOf(false)
    var modsIconData by mutableStateOf<Map<String, String>>(emptyMap())
    var modsThumbIds by mutableStateOf<Map<String, Long>>(emptyMap())
    private var modsIconsLoadedKey = ""
    private var modsUpdatesCheckedKey = ""

    // ---- Mod Packs ----
    var packsQuery by mutableStateOf("")
    var packsSort by mutableStateOf("name")

    // ---- Saves (Players & Worlds) ----
    var savesKind by mutableStateOf<SaveKind?>(null)
    var savesEntries by mutableStateOf<List<SaveEntry>>(emptyList())
    var savesPreviews by mutableStateOf<Map<String, SavePreview>>(emptyMap())
    var savesThumbIds by mutableStateOf<Map<String, Long>>(emptyMap())
    var savesSelected by mutableStateOf<Set<String>>(emptySet())
    var savesLoading by mutableStateOf(false)
    var savesBusyOp by mutableStateOf("")
    var savesError by mutableStateOf("")
    var savesFeedback by mutableStateOf("")
    private var savesLoadedInstance = ""

    // ---- Local Textures ----
    var texturesQuery by mutableStateOf("")
    var texturesEntries by mutableStateOf<List<JSONObject>>(emptyList())
    var texturesThumbIds by mutableStateOf<Map<String, Long>>(emptyMap())
    var texturesLoading by mutableStateOf(false)
    var texturesError by mutableStateOf("")
    private var texturesLoadedInstance = ""

    // ---- Save Backups ----
    var backupsEntries by mutableStateOf<List<JSONObject>>(emptyList())
    var backupsLoading by mutableStateOf(false)
    var backupsError by mutableStateOf("")
    private var backupsLoadedInstance = ""

    // ---- Patches ----
    var patchesThumbIds by mutableStateOf<Map<String, Long>>(emptyMap())

    // ---- Transient Compose Sub-Sheet Overlays (file picker, mod details, QR share, patch settings) ----
    var overlayImportMenu by mutableStateOf(false)
    var overlayImportKind by mutableStateOf<String?>(null)
    var overlayModDetail by mutableStateOf<ModDetailTarget?>(null)
    var overlaySharePack by mutableStateOf<SharedPack?>(null)
    var overlayImportShareCode by mutableStateOf(false)
    var overlayExportPack by mutableStateOf<JSONObject?>(null)
    var overlayExportBackup by mutableStateOf<JSONObject?>(null)
    var overlayPatchId by mutableStateOf<String?>(null)
    var overlayEditionManage by mutableStateOf<String?>(null)
    var overlayMissingDeps by mutableStateOf<JSONObject?>(null)
    var overlaySteamImported by mutableStateOf(false)
    var overlayConfirmModUpdates by mutableStateOf(false)

    val hasComposeOverlay: Boolean
        get() = overlayImportMenu ||
            overlayImportKind != null ||
            overlayModDetail != null ||
            overlaySharePack != null ||
            overlayImportShareCode ||
            overlayExportPack != null ||
            overlayExportBackup != null ||
            overlayPatchId != null ||
            overlayEditionManage != null ||
            overlayMissingDeps != null ||
            overlaySteamImported ||
            overlayConfirmModUpdates

    /** Bumped whenever any decoded thumbnail finishes uploading so Rust redraws immediately. */
    var thumbRevision by mutableIntStateOf(0)

    fun resetThumbCache() {
        uploadedThumbs.clear()
        modsIconsLoadedKey = ""
        savesLoadedInstance = ""
        texturesLoadedInstance = ""
    }

    fun onPageVisible(page: String, ui: LauncherUi) {
        val instance = ui.state.optString("activeInstance")
        when (page) {
            "games" -> {
                if (peInspection == null && !peInspectLoading) refreshPeInspection(ui)
                if (ui.gameTab == "tml" && gamesCatalogExpanded && !catalogLoadedOnce && !catalogLoading) {
                    loadCatalog(ui, reset = true)
                }
            }
            "versions" -> {
                if (!catalogLoadedOnce && !catalogLoading) loadCatalog(ui, reset = true)
            }
            "manage" -> {
                ensureModIcons(ui)
                ensureModUpdateChecks(ui, force = false)
            }
            "players" -> {
                if (savesKind != SaveKind.PLAYER || savesLoadedInstance != instance) {
                    loadSaves(ui, SaveKind.PLAYER)
                }
            }
            "worlds" -> {
                if (savesKind != SaveKind.WORLD || savesLoadedInstance != instance) {
                    loadSaves(ui, SaveKind.WORLD)
                }
            }
            "textures" -> {
                if (texturesLoadedInstance != instance && !texturesLoading) {
                    loadTextures(ui)
                }
            }
            "backups" -> {
                if (backupsLoadedInstance != instance && !backupsLoading) {
                    loadBackups(ui)
                }
            }
            "patches" -> {
                ensureModIcons(ui)
            }
        }
    }

    fun refreshPeInspection(ui: LauncherUi) {
        if (peInspectLoading) return
        peInspectLoading = true
        scope.launch {
            try {
                peInspection = ui.request("terraria.mobile.inspect") as JSONObject
                peInspectFailed = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                peInspection = null
                peInspectFailed = true
            } finally {
                peInspectLoading = false
            }
        }
    }

    fun loadCatalog(ui: LauncherUi, reset: Boolean) {
        if (catalogLoading) return
        if (reset) {
            catalogPage = 1
            catalogEntries = emptyList()
        }
        catalogLoading = true
        catalogError = ""
        catalogLoadedOnce = true
        val reqPage = catalogPage
        val reqSource = if (reqPage == 1) catalogSource else catalogResolved
        scope.launch {
            try {
                val res = ui.request("releases", params("source" to reqSource, "page" to reqPage)) as JSONObject
                catalogResolved = res.optString("source", catalogSource)
                catalogPinned = res.optBoolean("pinnedOnly")
                val batch = res.optJSONArray("releases").objects()
                catalogEntries = (if (reqPage == 1) batch else catalogEntries + batch).distinctBy { it.optString("id") }
                catalogHasMore = res.optBoolean("hasMore")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                catalogError = e.localizedMessage.orEmpty()
            } finally {
                catalogLoading = false
            }
        }
    }

    fun cycleCatalogSort() {
        catalogSort = when (catalogSort) {
            "latest" -> "oldest"
            "oldest" -> "name"
            else -> "latest"
        }
    }

    fun cycleCatalogSource(ui: LauncherUi) {
        catalogSource = when (catalogSource) {
            "auto" -> "gitee"
            "gitee" -> "github"
            else -> "auto"
        }
        catalogPrefs.edit().putString("source", catalogSource).apply()
        loadCatalog(ui, reset = true)
    }

    fun orderedCatalogReleases(): List<Pair<JSONObject, ReleaseOrder>> {
        val pairs = catalogEntries.map { entry ->
            val tag = entry.optString("tag")
            val indexedDate = releaseInfo.optJSONObject(tag.trimStart('v', 'V'))?.optString("published").orEmpty()
            entry to ReleaseOrder(tag, entry.optString("publishedAt"), indexedDate)
        }
        val q = catalogQuery.trim()
        return pairs.filter { (entry, _) ->
            val chOk = catalogChannel == "all" || (catalogChannel == "preview") == entry.optBoolean("preview")
            chOk && (q.isEmpty() || (entry.optString("tag") + " " + entry.optString("name")).contains(q, true))
        }.sortedWith { a, b -> a.second.compare(b.second, catalogSort) }
    }

    fun ensureModIcons(ui: LauncherUi) {
        val instance = ui.state.optString("activeInstance")
        val mods = ui.state.optJSONArray("mods").objects().filter { it.libraryString("error").isEmpty() }
        val key = "$instance:${mods.size}:${mods.firstOrNull()?.optString("id")}"
        if (key == modsIconsLoadedKey || mods.isEmpty()) return
        modsIconsLoadedKey = key
        scope.launch {
            val dataMap = modsIconData.toMutableMap()
            val thumbMap = modsThumbIds.toMutableMap()
            val patchThumbs = patchesThumbIds.toMutableMap()
            for (batch in mods.chunked(20)) {
                try {
                    val found = ui.request("mods.icons", params("ids" to JSONArray(batch.map { it.getString("id") }))) as JSONObject
                    val keys = found.keys()
                    while (keys.hasNext()) {
                        val id = keys.next()
                        val dataUri = found.optString(id)
                        if (dataUri.startsWith("data:image/")) {
                            dataMap[id] = dataUri
                            val tid = thumbHash("mod:$instance:$id")
                            if (decodeAndUploadDataUri(tid, dataUri, 128)) {
                                thumbMap[id] = tid
                                patchThumbs[id] = tid
                            }
                        }
                    }
                    modsIconData = dataMap.toMap()
                    modsThumbIds = thumbMap.toMap()
                    patchesThumbIds = patchThumbs.toMap()
                    thumbRevision++
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    fun ensureModUpdateChecks(ui: LauncherUi, force: Boolean) {
        val instance = ui.state.optString("activeInstance")
        val loader = ui.state.libraryString("tml")
        val mods = ui.state.optJSONArray("mods").objects()
            .filter { !it.optBoolean("builtin") && it.libraryString("error").isEmpty() && it.libraryString("version").isNotBlank() }
        val key = "$instance:${mods.size}:$loader"
        if (!force && (key == modsUpdatesCheckedKey || modsCheckingUpdates)) return
        if (mods.isEmpty()) return
        modsUpdatesCheckedKey = key
        modsCheckingUpdates = true
        val candidates = mods.map {
            params(
                "id" to it.getString("id"),
                "version" to it.optString("version"),
                "workshopId" to it.optString("workshopId"),
                "loader" to loader.ifEmpty { it.libraryString("loaderVersion") },
                "changed" to it.optLong("changed"),
                "size" to it.optLong("size"),
            )
        }
        scope.launch {
            try {
                val results = if (force) mutableMapOf() else modsMatches.toMutableMap()
                for (batch in candidates.chunked(8)) {
                    val found = ui.request("workshop.checkMods", params("mods" to JSONArray(batch))) as JSONObject
                    for (c in batch) {
                        val id = c.getString("id")
                        results[id] = found.optJSONObject(id)
                    }
                    modsMatches = results.toMap()
                }
                val updCount = results.values.count { it?.optBoolean("update") == true }
                if (force || updCount > 0) {
                    ui.notify(
                        ui.t("检查完成：{updates} 个可更新，{unknown} 个无法确认。")
                            .replace("{updates}", updCount.toString())
                            .replace("{unknown}", results.values.count { it == null }.toString()),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (force) ui.notify(ui.t(e.localizedMessage.orEmpty()))
            } finally {
                modsCheckingUpdates = false
            }
        }
    }

    fun pendingModUpdates(ui: LauncherUi): List<Pair<String, JSONObject>> {
        val queue = ui.storeDownloads
        val mods = ui.state.optJSONArray("mods").objects()
        val all = mods.mapNotNull { mod ->
            val id = mod.optString("id")
            val match = modsMatches[id]?.takeIf { it.optBoolean("update") } ?: return@mapNotNull null
            val title = stripTerrariaAndBbCode(mod.optString("title")).ifBlank { id }
            val target = params(
                "appId" to 1281930,
                "id" to match.optString("id"),
                "expectedMod" to id,
                "expectedVersion" to match.optString("version"),
                "title" to title,
            )
            title to target
        }.distinctBy { it.second.optString("expectedMod") }
        return if (queue == null) all else all.filter { queue.matching("workshop.download", it.second) == null }
    }

    fun cycleModsSort() {
        modsSort = when (modsSort) {
            "name" -> "enabled"
            "enabled" -> "size"
            "size" -> "updated"
            "updated" -> "updates"
            else -> "name"
        }
    }

    fun loadSaves(ui: LauncherUi, kind: SaveKind) {
        val id = ui.state.optString("activeInstance")
        val inst = ui.state.optJSONArray("instances").objects().firstOrNull { it.optString("id") == id }
        val dirStr = inst?.optString("directory").orEmpty()
        savesKind = kind
        savesLoadedInstance = id
        savesSelected = emptySet()
        savesError = ""
        savesFeedback = ""
        if (dirStr.isBlank()) {
            savesEntries = emptyList()
            savesError = ui.t("无法读取当前实例。")
            return
        }
        val userData = File(dirStr)
        val versionId = inst?.libraryString("versionId")?.ifBlank { null }
        savesLoading = true
        scope.launch {
            try {
                val (list, content, cache) = withContext(Dispatchers.IO) {
                    val entries = saveRepo.list(kind)
                    val contentRoot = GamePackageInstaller(storage.packageRoot).installation(versionId)?.contentRoot
                    val texCache = SavePreviewReader.textureCache(contentRoot, appContext.noBackupFilesDir)
                    Triple(entries, contentRoot, texCache)
                }
                savesEntries = list
                savesLoading = false
                // Decode character / world preview bitmaps asynchronously and upload to Rust GPU cache.
                val previewMap = mutableMapOf<String, SavePreview>()
                val thumbMap = mutableMapOf<String, Long>()
                for (entry in list) {
                    val prev = withContext(Dispatchers.IO) {
                        runCatching { SavePreviewReader.read(entry.file, content, cache) }.getOrNull()
                    }
                    if (prev != null) {
                        previewMap[entry.fileName] = prev
                        val bmp = prev.icon
                        if (bmp != null) {
                            val tid = thumbHash("save:${kind.name}:${entry.fileName}:${entry.modified}")
                            if (uploadBitmapAsThumb(tid, bmp, 96)) {
                                thumbMap[entry.fileName] = tid
                            }
                        }
                    }
                }
                savesPreviews = previewMap
                savesThumbIds = thumbMap
                thumbRevision++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                savesError = e.localizedMessage ?: ui.t("操作失败，请刷新后重试。")
                savesLoading = false
            }
        }
    }

    fun importSaveUris(ui: LauncherUi, uris: List<Uri>) {
        val kind = savesKind ?: return
        if (uris.isEmpty() || savesBusyOp.isNotEmpty()) return
        val id = ui.state.optString("activeInstance")
        val dirStr = ui.state.optJSONArray("instances").objects().firstOrNull { it.optString("id") == id }?.optString("directory").orEmpty()
        if (dirStr.isBlank()) return
        savesBusyOp = ui.t("正在导入…")
        savesFeedback = ""
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val cr = appContext.contentResolver
                    val docs = uris.map { uri ->
                        var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
                        var size: Long? = null
                        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                                val si = c.getColumnIndex(OpenableColumns.SIZE)
                                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                            }
                        }
                        SaveDocument(name, size) {
                            requireNotNull(cr.openInputStream(uri)) { "无法读取所选文件：$name" }
                        }
                    }
                    saveRepo.importDocuments(kind, docs)
                }
                savesFeedback = "${ui.t("已导入存档数")} · $count"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                savesFeedback = ui.t(e.localizedMessage ?: "操作失败，请刷新后重试。")
            } finally {
                savesBusyOp = ""
                loadSaves(ui, kind)
            }
        }
    }

    fun deleteSelectedSaves(ui: LauncherUi) {
        val kind = savesKind ?: return
        val targets = savesEntries.filter { it.fileName in savesSelected }
        if (targets.isEmpty() || savesBusyOp.isNotEmpty()) return
        savesBusyOp = ui.t("正在删除…")
        savesFeedback = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { saveRepo.deleteConfirmed(targets) }
                savesFeedback = "${ui.t("已删除存档数")} · ${targets.size}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                savesFeedback = ui.t(e.localizedMessage ?: "操作失败，请刷新后重试。")
            } finally {
                savesBusyOp = ""
                loadSaves(ui, kind)
            }
        }
    }

    fun loadTextures(ui: LauncherUi) {
        val instance = ui.state.libraryString("activeInstance")
        if (instance.isBlank() || texturesLoading) return
        texturesLoadedInstance = instance
        texturesLoading = true
        texturesError = ""
        scope.launch {
            try {
                val list = (ui.request("textures.list", params("instance" to instance)) as JSONArray).objects()
                texturesEntries = list
                texturesLoading = false
                val thumbMap = mutableMapOf<String, Long>()
                for (item in list) {
                    val icon = item.libraryString("icon")
                    val file = item.optString("file")
                    if (icon.startsWith("data:image/")) {
                        val tid = thumbHash("tex:$instance:$file")
                        if (decodeAndUploadDataUri(tid, icon, 128)) {
                            thumbMap[file] = tid
                        }
                    }
                }
                texturesThumbIds = thumbMap
                thumbRevision++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                texturesError = e.localizedMessage.orEmpty()
                texturesLoading = false
            }
        }
    }

    fun loadBackups(ui: LauncherUi) {
        val instance = ui.state.optString("activeInstance")
        if (backupsLoading) return
        backupsLoadedInstance = instance
        backupsLoading = true
        backupsError = ""
        scope.launch {
            try {
                backupsEntries = (ui.request("backups.list") as JSONArray).objects()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                backupsError = e.localizedMessage.orEmpty()
            } finally {
                backupsLoading = false
            }
        }
    }

    private suspend fun decodeAndUploadDataUri(thumbId: Long, dataUri: String, maxDim: Int): Boolean {
        if (thumbId in uploadedThumbs) return true
        val decoded = withContext(Dispatchers.Default) {
            runCatching {
                val bytes = Base64.decode(dataUri.substringAfter(','), Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim * 2) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }.getOrNull()
        } ?: return false
        return try {
            uploadBitmapAsThumb(thumbId, decoded, maxDim)
        } finally {
            decoded.recycle()
        }
    }

    private suspend fun uploadBitmapAsThumb(thumbId: Long, source: Bitmap, maxDim: Int): Boolean {
        if (thumbId in uploadedThumbs) return true
        val payload = withContext(Dispatchers.Default) {
            runCatching {
                val argb = if (source.config == Bitmap.Config.ARGB_8888 && source.width <= maxDim && source.height <= maxDim) {
                    source
                } else {
                    val scale = (maxDim.toFloat() / maxOf(source.width, source.height).coerceAtLeast(1)).coerceAtMost(1f)
                    val tw = (source.width * scale).toInt().coerceAtLeast(1)
                    val th = (source.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(source, tw, th, true)
                }
                val w = argb.width
                val h = argb.height
                val rgba = RustUiBridge.bitmapToStraightRgba(argb, pureWhiteAlpha = false)
                if (argb !== source) argb.recycle()
                Triple(w, h, rgba)
            }.getOrNull()
        } ?: return false
        uploadedThumbs.add(thumbId)
        uploadThumb(thumbId, payload.first, payload.second, payload.third)
        return true
    }

    companion object {
        fun thumbHash(key: String): Long {
            var h = -0x340d631b7bdddcdbL // FNV-1a 64 offset basis
            for (b in key.toByteArray(Charsets.UTF_8)) {
                h = h xor (b.toLong() and 0xFFL)
                h *= 0x00000100000001B3L
            }
            return if (h == 0L) 1L else h
        }
    }
}
