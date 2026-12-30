package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.releases.ReleaseOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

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
    val saves = RustSaveState(appContext, scope, uploadThumb)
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
    private var catalogGeneration = 0L
    private var catalogJob: Job? = null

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
    private var updateJob: kotlinx.coroutines.Job? = null

    // ---- Mod Packs ----
    var packsQuery by mutableStateOf("")
    var packsSort by mutableStateOf("name")

    // ---- Local Textures ----
    var texturesQuery by mutableStateOf("")
    var texturesEntries by mutableStateOf<List<JSONObject>>(emptyList())
    var texturesThumbIds by mutableStateOf<Map<String, Long>>(emptyMap())
    var texturesLoading by mutableStateOf(false)
    var texturesError by mutableStateOf("")
    private var texturesLoadedInstance = ""
    private var texturesGeneration = 0L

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
            overlayConfirmModUpdates

    /** Bumped whenever any decoded thumbnail finishes uploading so Rust redraws immediately. */
    var thumbRevision by mutableIntStateOf(0)

    fun resetThumbCache() {
        uploadedThumbs.clear()
        modsIconsLoadedKey = ""
        texturesLoadedInstance = ""
        texturesGeneration++
    }

    fun onPageVisible(page: String, ui: LauncherUi) {
        val instance = ui.state.optString("activeInstance")
        saves.visit(page, ui)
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
            "settings" -> {
                if (RustSettingsPacker.normalizeSettingSection(ui.settingSection) == RustSettingsPacker.SECTION_PATCHES) {
                    ensureModIcons(ui)
                }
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
        if (reset) {
            catalogJob?.cancel()
            catalogGeneration++
            catalogLoading = false
            catalogPage = 1
            catalogEntries = emptyList()
            catalogLoadedOnce = false
        } else if (catalogLoading) {
            return
        }
        catalogLoading = true
        catalogError = ""
        val generation = catalogGeneration
        val reqPage = catalogPage
        val reqSource = if (reqPage == 1) catalogSource else catalogResolved
        catalogJob = scope.launch {
            try {
                val res = ui.request("releases", params("source" to reqSource, "page" to reqPage)) as JSONObject
                if (generation != catalogGeneration) return@launch
                catalogResolved = res.optString("source", catalogSource)
                catalogPinned = res.optBoolean("pinnedOnly")
                val batch = res.optJSONArray("releases").objects()
                catalogEntries = (if (reqPage == 1) batch else catalogEntries + batch).distinctBy { it.optString("id") }
                catalogHasMore = res.optBoolean("hasMore")
                catalogPage = reqPage + 1
                catalogLoadedOnce = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == catalogGeneration) {
                    catalogError = e.localizedMessage.orEmpty()
                    catalogLoadedOnce = false
                }
            } finally {
                if (generation == catalogGeneration) catalogLoading = false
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
        val loader = ui.state.libraryString("tml")
        val mods = ui.state.optJSONArray("mods").objects()
            .filter { !it.optBoolean("builtin") && it.libraryString("error").isEmpty() && it.libraryString("version").isNotBlank() }
        val key = modCheckKey(ui.state)
        if (key == modsUpdatesCheckedKey && (!force || modsCheckingUpdates)) return
        updateJob?.cancel()
        modsUpdatesCheckedKey = key
        modsMatches = emptyMap()
        overlayConfirmModUpdates = false
        modsCheckingUpdates = mods.isNotEmpty()
        if (mods.isEmpty()) return
        val counts = mods.groupingBy { it.getString("id").lowercase() }.eachCount()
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
        updateJob = scope.launch {
            val results = mutableMapOf<String, JSONObject?>()
            try {
                val unique = candidates.filter { counts[it.getString("id").lowercase()] == 1 }
                for (batch in unique.chunked(8)) {
                    val found = ui.request("workshop.checkMods", params("mods" to JSONArray(batch))) as JSONObject
                    if (key != modsUpdatesCheckedKey || key != modCheckKey(ui.state)) return@launch
                    for (candidate in batch) {
                        val id = candidate.getString("id")
                        results[id] = found.optJSONObject(id) ?: params("status" to "unmatched")
                    }
                    modsMatches = results.toMap()
                }
                val updates = results.values.count { it?.optBoolean("update") == true }
                val failed = results.values.count { it?.optString("status") == "failed" }
                if (force || updates > 0 || failed > 0) {
                    val summary = mutableListOf("${ui.t("Updates available")} $updates")
                    for ((status, label) in mapOf("unmatched" to "No unique Workshop match", "incompatible" to "No compatible version", "failed" to "Workshop query failed")) {
                        val count = results.values.count { it?.optString("status") == status }
                        if (count > 0) summary += "${ui.t(label)} $count"
                    }
                    if (unique.size != candidates.size) summary += "${ui.t("Duplicate mods")} ${candidates.size - unique.size}"
                    ui.notify(summary.joinToString(" · "))
                }
                if (failed > 0) modsUpdatesCheckedKey = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (key == modsUpdatesCheckedKey) {
                    modsUpdatesCheckedKey = ""
                    ui.notify(ui.t("Workshop query failed") + " · " + ui.t(e.localizedMessage.orEmpty()))
                }
            } finally {
                if (key == modsUpdatesCheckedKey || modsUpdatesCheckedKey.isEmpty()) modsCheckingUpdates = false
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
            val target = modUpdateTarget(mod, match, title) ?: return@mapNotNull null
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

    fun loadTextures(ui: LauncherUi) {
        val instance = ui.state.libraryString("activeInstance")
        if (instance.isBlank() || texturesLoading) return
        val generation = ++texturesGeneration
        texturesLoading = true
        texturesError = ""
        scope.launch {
            try {
                val list = (ui.request("textures.list", params("instance" to instance)) as JSONArray).objects()
                if (generation != texturesGeneration) return@launch
                texturesEntries = list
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
                if (generation != texturesGeneration) return@launch
                texturesThumbIds = thumbMap
                texturesLoadedInstance = instance
                texturesLoading = false
                thumbRevision++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == texturesGeneration) {
                    texturesError = e.localizedMessage.orEmpty()
                    texturesLoadedInstance = ""
                    texturesLoading = false
                }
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


// Both the detail button and the bulk queue must request the same checked file and version.
internal fun modUpdateTarget(mod: JSONObject?, match: JSONObject?, title: String): JSONObject? {
    if (mod == null || mod.optBoolean("builtin") || mod.libraryString("error").isNotEmpty() ||
        match == null || match.optString("status") != "checked" || !match.optBoolean("update")) return null
    val name = mod.libraryString("id")
    val source = match.libraryString("id")
    val version = match.libraryString("version")
    if (name.isBlank() || version.isBlank() || (source.toULongOrNull() ?: 0uL) == 0uL) return null
    val bound = mod.libraryString("workshopId")
    if (match.optBoolean("bound") != bound.isNotEmpty() || (bound.isNotEmpty() && bound != source)) return null
    val target = params("appId" to 1281930, "id" to source, "expectedMod" to name,
        "expectedVersion" to version, "title" to title)
    if (bound.isEmpty()) {
        // Keep the original file identity across queuing, pause/resume and deferred installation.
        val revision = match.optJSONObject("localRevision") ?: return null
        if (revision.libraryString("version") != mod.libraryString("version") ||
            revision.optLong("changed", -1) != mod.optLong("changed") ||
            revision.optLong("size", -1) != mod.optLong("size")) return null
        target.put("localRevision", revision)
    }
    return target
}

internal fun modCheckKey(state: JSONObject): String = buildString {
    append(state.optString("activeInstance")).append(':').append(state.libraryString("tml"))
    for (m in state.optJSONArray("mods").objects()) {
        append('|').append(m.optString("id")).append(':').append(m.libraryString("version"))
        append(':').append(m.libraryString("workshopId")).append(':').append(m.libraryString("loaderVersion"))
        append(':').append(m.optLong("changed")).append(':').append(m.optLong("size"))
        append(':').append(m.optBoolean("builtin")).append(':').append(m.libraryString("error"))
    }
}
