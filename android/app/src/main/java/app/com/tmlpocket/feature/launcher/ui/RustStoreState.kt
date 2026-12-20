package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.com.tmlpocket.feature.mods.WorkshopContentInstaller
import dev.tmod.studio.SourceProjects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.Locale

/**
 * Reactive async state holder for all Phase 4 Rust OpenGL ES 3.0 screens:
 * Steam Workshop (`mods`, `workshop`, `workshop-resources`), `steam`, `gog`,
 * `downloads`, `mod-projects`, and first-run `notice`.
 */
internal class RustStoreState(
    private val context: Context,
    private val scope: CoroutineScope,
    private val uploadThumb: (thumbId: Long, w: Int, h: Int, rgba: ByteArray) -> Unit,
) {
    private val appContext = context.applicationContext
    private val uploadedThumbs = HashSet<Long>()
    private val inflightThumbs = HashSet<Long>()

    // ---- Workshop Catalog State (1281930 = tML Mods, 105600 = Terraria Packs/Worlds) ----
    var wsAppId by mutableIntStateOf(MODS_APP_ID)
    var wsSearch by mutableStateOf("")
    var wsSort by mutableStateOf("popular")
    var wsDays by mutableStateOf("90")
    var wsResourceType by mutableStateOf("packs")
    var wsCategory by mutableStateOf("")
    var wsVersion by mutableStateOf("")
    var wsLanguage by mutableStateOf("")
    var wsFiltersOpen by mutableStateOf(false)
    var wsPage by mutableIntStateOf(1)
    var wsResults by mutableStateOf<List<JSONObject>>(emptyList())
    var wsHasMore by mutableStateOf(false)
    var wsLoading by mutableStateOf(false)
    var wsError by mutableStateOf("")
    var wsInstalledResourceIds by mutableStateOf<Set<String>>(emptySet())
    var wsThumbIds by mutableStateOf<Map<String, Long>>(emptyMap())
    private var wsLoadedSig = ""
    private var wsQueryJob: Job? = null
    private var installedRefreshJob: Job? = null
    private var installedRefreshGeneration = 0L

    // ---- Store Status (Steam & GOG) ----
    var storeStatus by mutableStateOf<JSONObject?>(null)
    var storeConnectionError by mutableStateOf("")
    private var statusPollJob: Job? = null

    // Steam Account & Library
    // In-memory IME drafts. Never persist these or serialize the password into Rust snapshots.
    var steamUsername by mutableStateOf("")
    var steamPassword by mutableStateOf("")
    var steamCode by mutableStateOf("")
    var steamImeBottom by mutableIntStateOf(0)
    var steamPending by mutableStateOf(false)
    var steamFailure by mutableStateOf("")
    var steamProbe by mutableStateOf<JSONObject?>(null)
    var steamDiagOpen by mutableStateOf(false)
    var steamDetails by mutableStateOf<JSONObject?>(null)
    var steamDetailsLoading by mutableStateOf(false)
    var steamDetailsError by mutableStateOf("")
    var steamHeaderThumbId by mutableLongStateOf(0L)
    private var steamDetailsLoaded = false
    private var steamDetailsJob: Job? = null
    private var steamSession = 0L

    // GOG Account & Installers
    var gogAccount by mutableStateOf<JSONObject?>(null)
    var gogError by mutableStateOf("")
    var gogPending by mutableStateOf(false)
    var gogLoading by mutableStateOf(false)
    var gogInstallers by mutableStateOf<List<JSONObject>>(emptyList())
    var gogSelectedInstallerId by mutableStateOf("")
    private var gogInitTriggered = false
    private var gogTask: Job? = null
    var gogAddress by mutableStateOf<Uri?>(null)
    var gogWebLoading by mutableStateOf(false)
    var gogDomain by mutableStateOf("")
    var gogPanel by mutableStateOf<android.graphics.Rect?>(null)

    // ---- Mod Source Projects (ModSources) ----
    var modProjects by mutableStateOf<List<File>>(emptyList())
    var modProjectsBusy by mutableStateOf(false)
    var modProjectsError by mutableStateOf("")
    var modProjectThumbIds by mutableStateOf<Map<String, Long>>(emptyMap())
    private var modProjectsLoadedInstance = ""

    // ---- First-Run Notice ----
    var noticeSaving by mutableStateOf(false)
    var noticeFailed by mutableStateOf(false)

    // ---- Transient Compose Overlays ----
    var overlaySteamCloudImport by mutableStateOf(false)

    val hasComposeOverlay: Boolean
        get() = overlaySteamCloudImport

    var thumbRevision by mutableIntStateOf(0)

    fun resetThumbCache() {
        uploadedThumbs.clear()
        inflightThumbs.clear()
        wsThumbIds = emptyMap()
        modProjectThumbIds = emptyMap()
        steamHeaderThumbId = 0L
        modProjectsLoadedInstance = ""
    }

    fun clearSteamInput() {
        steamUsername = ""
        steamPassword = ""
        steamCode = ""
        steamImeBottom = 0
    }

    fun onPageVisible(page: String, ui: LauncherUi) {
        if (page != "steam") clearSteamInput()
        if (page != "gog" && gogInitTriggered) {
            leaveGog()
            gogPanel = null
        }
        when (page) {
            "mods", "workshop", "workshop-resources" -> {
                val targetApp = if (page == "workshop-resources") TERRARIA_APP_ID else MODS_APP_ID
                if (wsAppId != targetApp) {
                    wsAppId = targetApp
                    wsCategory = ""
                    wsVersion = ""
                    wsLanguage = ""
                    wsResults = emptyList()
                    wsPage = 1
                    wsLoadedSig = ""
                }
                ensureStatusPolling(ui)
                if (targetApp == TERRARIA_APP_ID) refreshInstalledResourceIds(ui)
                val sig = currentWsSig()
                if (wsLoadedSig != sig) {
                    loadWorkshop(ui, reset = true)
                }
            }
            "steam" -> {
                ensureStatusPolling(ui)
                val steam = storeStatus?.optJSONObject("steam")
                if (steam?.optString("phase") == "ready" && !steamDetailsLoaded && !steamDetailsLoading) {
                    loadSteamDetails(ui, force = false)
                }
            }
            "gog" -> {
                stopStatusPolling()
                if (!gogInitTriggered && !gogLoading) {
                    initGogAccount(ui)
                }
            }
            "mod-projects" -> {
                stopStatusPolling()
                val inst = ui.state.optString("activeInstance")
                if (modProjectsLoadedInstance != inst && !modProjectsBusy) {
                    reloadModProjects(ui)
                }
            }
            else -> {
                stopStatusPolling()
                gogInitTriggered = false
            }
        }
    }

    private fun ensureStatusPolling(ui: LauncherUi) {
        if (statusPollJob?.isActive == true) return
        statusPollJob = scope.launch {
            while (isActive) {
                val session = steamSession
                try {
                    val res = ui.request("store.status") as JSONObject
                    if (!isActive || session != steamSession) continue
                    storeStatus = res
                    storeConnectionError = ""
                    if (res.optJSONObject("steam")?.optString("phase") == "ready" && !steamDetailsLoaded && !steamDetailsLoading) {
                        loadSteamDetails(ui, force = false)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (session == steamSession) storeConnectionError = e.message.orEmpty()
                }
                delay(1800L)
            }
        }
    }

    fun stopStatusPolling() {
        statusPollJob?.cancel()
        statusPollJob = null
    }

    fun refreshStoreStatusNow(ui: LauncherUi) {
        val session = steamSession
        scope.launch {
            try {
                val status = ui.request("store.status") as JSONObject
                if (!isActive || session != steamSession) return@launch
                storeStatus = status
                storeConnectionError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (session == steamSession) storeConnectionError = e.message.orEmpty()
            }
        }
    }

    // ---- Workshop Queries & Thumbnails ----

    private fun currentWsSig(): String {
        val steam = storeStatus?.optJSONObject("steam")
        val acct = "${steam?.optString("phase").orEmpty()}/${steam?.optString("account").orEmpty()}"
        return "$acct|$wsAppId|$wsSearch|$wsSort|$wsDays|$wsResourceType|$wsCategory|$wsVersion|$wsLanguage"
    }

    fun applyWorkshopSearch(ui: LauncherUi, rawTerm: String, onDirectWorkshopId: (String) -> Unit) {
        val term = rawTerm.trim()
        val directId = extractWorkshopId(term)
        if (directId != null) {
            onDirectWorkshopId(directId)
            return
        }
        wsSearch = term
        loadWorkshop(ui, reset = true)
    }

    fun resetWorkshopFilters(ui: LauncherUi) {
        wsCategory = ""
        wsVersion = ""
        wsLanguage = ""
        loadWorkshop(ui, reset = true)
    }

    fun loadWorkshop(ui: LauncherUi, reset: Boolean, forceRefresh: Boolean = false) {
        wsQueryJob?.cancel()
        if (reset) {
            wsPage = 1
            wsResults = emptyList()
            wsHasMore = false
        }
        val reqPage = wsPage
        val sig = currentWsSig()
        wsLoadedSig = sig
        wsLoading = true
        wsError = ""
        val args = params(
            "appId" to wsAppId,
            "search" to wsSearch,
            "sort" to wsSort,
            "days" to (wsDays.toIntOrNull() ?: 90),
            "page" to reqPage,
            "pageSize" to PAGE_SIZE,
        ).apply {
            if (wsCategory.isNotBlank()) put("category", wsCategory)
            else if (wsAppId == TERRARIA_APP_ID) put("category", "@terraria-$wsResourceType")
            if (wsVersion.isNotBlank()) put("version", wsVersion)
            if (wsLanguage.isNotBlank()) put("language", wsLanguage)
        }
        val cacheKey = "$sig#$reqPage"
        wsQueryJob = scope.launch {
            try {
                val cached = if (!forceRefresh) getCachedCatalog(cacheKey) else null
                val result = cached ?: (ui.request("workshop.query", args) as JSONObject)
                // The dispatcher can return after cancellation, even for a same-page retry.
                if (!isActive || wsLoadedSig != sig) return@launch
                if (cached == null) putCachedCatalog(cacheKey, result)
                val batch = result.optJSONArray("items").objects()
                val base = if (reqPage == 1) emptyList() else wsResults
                val seen = base.mapTo(HashSet()) { it.optString("id") }
                val combined = base + batch.filter { seen.add(it.optString("id")) }
                wsResults = rankWorkshop(combined, wsSearch, keepServerSort = wsSort != "popular")
                val total = result.optInt("total")
                wsHasMore = batch.isNotEmpty() && wsResults.size < total && reqPage * PAGE_SIZE < total
                prefetchWorkshopThumbs(batch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) wsError = e.message ?: "工坊目录读取失败，请重试。"
            } finally {
                if (isActive) wsLoading = false
            }
        }
    }

    fun refreshInstalledResourceIds(ui: LauncherUi) {
        val instance = ui.state.optString("activeInstance")
        val dir = ui.state.optJSONArray("instances").objects().firstOrNull { it.optString("id") == instance }?.optString("directory").orEmpty()
        val worlds = wsResourceType == "worlds"
        installedRefreshJob?.cancel()
        val generation = ++installedRefreshGeneration
        installedRefreshJob = scope.launch {
            val installed = if (dir.isBlank()) emptySet() else withContext(Dispatchers.IO) {
                runCatching { WorkshopContentInstaller.installedResourceIds(File(dir), worlds) }.getOrDefault(emptySet())
            }
            if (generation == installedRefreshGeneration &&
                ui.state.optString("activeInstance") == instance &&
                (wsResourceType == "worlds") == worlds
            ) {
                wsInstalledResourceIds = installed
            }
        }
    }

    private fun prefetchWorkshopThumbs(items: List<JSONObject>) {
        val urls = LinkedHashSet<String>()
        for (item in items) {
            item.optString("bannerUrl").takeIf(String::isNotBlank)?.let(urls::add)
            item.optString("previewUrl").takeIf(String::isNotBlank)?.let(urls::add)
        }
        if (urls.isEmpty()) return
        scope.launch {
            for (url in urls) {
                val tid = RustLibraryState.thumbHash("ws:$url")
                if (tid in uploadedThumbs) {
                    if (wsThumbIds[url] != tid) {
                        wsThumbIds = wsThumbIds + (url to tid)
                    }
                    continue
                }
                if (!inflightThumbs.add(tid)) continue
                launch {
                    try {
                        val payload = loadRemoteThumb(url, 320)
                        if (payload != null) {
                            uploadedThumbs.add(tid)
                            uploadThumb(tid, payload.first, payload.second, payload.third)
                            wsThumbIds = wsThumbIds + (url to tid)
                            thumbRevision++
                        }
                    } finally {
                        inflightThumbs.remove(tid)
                    }
                }
            }
        }
    }

    // ---- Steam Actions ----

    fun submitSteam(ui: LauncherUi, guard: Boolean) {
        if (steamPending || ui.page != "steam") return
        val account = storeStatus?.optJSONObject("steam")
        val phase = account?.optString("phase") ?: return
        if (guard) {
            if (phase !in setOf("device", "email") || steamCode.isBlank()) return
            val args = params("code" to steamCode.trim())
            steamCode = ""
            runSteamCommand(ui, "store.steam.guard", args)
        } else {
            if (ui.state.optBoolean("busy") || account.optBoolean("canReconnect") ||
                phase in setOf("ready", "loading", "confirmation", "device", "email", "authenticating", "connecting", "reconnecting") ||
                steamUsername.isBlank() || steamPassword.isEmpty()) return
            val args = params("username" to steamUsername.trim(), "password" to steamPassword)
            steamPassword = ""
            runSteamCommand(ui, "store.steam.login", args)
        }
    }

    fun runSteamCommand(ui: LauncherUi, method: String, args: JSONObject = JSONObject()) {
        if (steamPending) return
        if (method == "store.steam.logout") clearSteamInput()
        steamPending = true
        steamFailure = ""
        scope.launch {
            try {
                val res = ui.request(method, args)
                if (method == "store.steam.probe") {
                    steamProbe = res as? JSONObject
                    steamDiagOpen = true
                }
                if (method == "store.steam.logout") {
                    // Ignore earlier status reads that could restart the signed-out account's detail load.
                    steamSession++
                    storeStatus = null
                    steamDetailsJob?.cancel()
                    steamDetailsJob = null
                    steamDetails = null
                    steamDetailsLoaded = false
                    steamDetailsLoading = false
                    steamDetailsError = ""
                    steamHeaderThumbId = 0L
                }
                refreshStoreStatusNow(ui)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                steamFailure = e.message.orEmpty()
            } finally {
                steamPending = false
            }
        }
    }

    fun loadSteamDetails(ui: LauncherUi, force: Boolean) {
        if (steamDetailsLoading || storeStatus?.optJSONObject("steam")?.optString("phase") != "ready") return
        steamDetailsLoading = true
        steamDetailsError = ""
        steamDetailsLoaded = true
        steamDetailsJob = scope.launch {
            try {
                val res = ui.request("store.steam.details", params("refresh" to force)) as JSONObject
                if (!isActive) return@launch
                steamDetails = res
                val headerUrl = res.optString("headerImage")
                if (headerUrl.isNotBlank()) {
                    val tid = RustLibraryState.thumbHash("steam:header:$headerUrl")
                    if (tid !in uploadedThumbs) {
                        val payload = loadRemoteThumb(headerUrl, 460)
                        if (!isActive || payload == null) return@launch
                        uploadedThumbs.add(tid)
                        uploadThumb(tid, payload.first, payload.second, payload.third)
                        steamHeaderThumbId = tid
                        thumbRevision++
                    } else {
                        steamHeaderThumbId = tid
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) steamDetailsError = e.message.orEmpty()
            } finally {
                if (isActive) steamDetailsLoading = false
            }
        }
    }

    // ---- GOG Actions ----

    fun leaveGog() {
        gogTask?.cancel()
        gogInitTriggered = false
        gogAddress = null
        gogAccount = null
        gogInstallers = emptyList()
        gogSelectedInstallerId = ""
        gogLoading = false
        gogPending = false
        gogError = ""
        gogDomain = ""
        gogWebLoading = false
    }

    fun initGogAccount(ui: LauncherUi) {
        if (ui.page != "gog" || gogPending) return
        leaveGog()
        gogInitTriggered = true
        gogLoading = true
        gogTask = scope.launch {
            try {
                val cur = (ui.request("store.status") as JSONObject).getJSONObject("gog")
                if (cur.optString("phase") == "ready") {
                    showGogLibrary(ui, cur)
                } else {
                    val args = params("state" to java.util.UUID.randomUUID().toString())
                    val auth = ui.request("store.gog.auth", args) as JSONObject
                    val address = Uri.parse(auth.getString("url"))
                    require(address.scheme == "https" && address.encodedAuthority == "auth.gog.com" &&
                        address.encodedPath == "/auth") { "GOG 授权失败" }
                    gogWebLoading = true
                    gogAddress = address
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gogError = e.message ?: "GOG 授权失败"
            } finally {
                if (isActive) gogLoading = false
            }
        }
    }

    fun failGogLogin() {
        gogAddress = null
        gogWebLoading = false
        gogDomain = ""
        gogError = "GOG 授权失败"
    }

    fun exchangeGogCode(ui: LauncherUi, code: String) {
        if (ui.page != "gog" || gogAddress == null || gogPending) return
        gogAddress = null
        gogDomain = ""
        gogWebLoading = false
        gogPending = true
        gogTask = scope.launch {
            try {
                val account = kotlinx.coroutines.withTimeoutOrNull(60_000) {
                    val login = ui.request("store.gog.login", params("code" to code)) as? JSONObject
                    if (login?.optString("phase") == "ready") login
                    else (ui.request("store.status") as JSONObject).optJSONObject("gog")
                }
                if (account?.optString("phase") == "ready") showGogLibrary(ui, account)
                else failGogLogin()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failGogLogin()
            } finally {
                if (isActive) gogPending = false
            }
        }
    }

    private suspend fun showGogLibrary(ui: LauncherUi, account: JSONObject) {
        gogAccount = account
        gogPending = false
        if (account.optBoolean("owned")) readGogInstallers(ui)
    }

    fun loadGogInstallers(ui: LauncherUi) {
        if (gogLoading || gogPending || gogAccount?.optBoolean("owned") != true) return
        gogTask = scope.launch { readGogInstallers(ui) }
    }

    private suspend fun readGogInstallers(ui: LauncherUi) {
        gogLoading = true
        gogInstallers = emptyList()
        gogSelectedInstallerId = ""
        gogError = ""
        try {
            val list = (ui.request("store.gog.installers") as JSONArray).objects()
            gogInstallers = list
            gogSelectedInstallerId = list.firstOrNull()?.optString("id").orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            gogError = e.message.orEmpty()
        } finally {
            if (kotlinx.coroutines.currentCoroutineContext().isActive) gogLoading = false
        }
    }

    fun logoutGog(ui: LauncherUi) {
        if (gogPending || ui.state.optBoolean("busy")) return
        gogTask?.cancel()
        gogLoading = false
        gogPending = true
        gogTask = scope.launch {
            try {
                gogError = ""
                ui.request("store.gog.logout")
                gogPending = false
                initGogAccount(ui)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gogError = e.message.orEmpty()
            } finally {
                if (isActive) gogPending = false
            }
        }
    }

    // ---- Mod Source Projects (ModSources) ----

    fun reloadModProjects(ui: LauncherUi, mutate: ((SourceProjects) -> Unit)? = null) {
        if (modProjectsBusy) return
        modProjectsBusy = true
        modProjectsLoadedInstance = ui.state.optString("activeInstance")
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    val sp = SourceProjects(appContext)
                    mutate?.invoke(sp)
                    sp.list()
                }
                modProjects = list
                modProjectsError = ""
                val map = modProjectThumbIds.toMutableMap()
                for (dir in list) {
                    val payload = withContext(Dispatchers.IO) { loadSourceIcon(dir) }
                    if (payload != null) {
                        val tid = RustLibraryState.thumbHash("modproj:${dir.absolutePath}:${dir.lastModified()}")
                        if (tid !in uploadedThumbs) {
                            uploadedThumbs.add(tid)
                            uploadThumb(tid, payload.first, payload.second, payload.third)
                        }
                        map[dir.absolutePath] = tid
                    }
                }
                modProjectThumbIds = map
                thumbRevision++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                modProjectsError = e.localizedMessage ?: "无法读取源码项目"
            } finally {
                modProjectsBusy = false
            }
        }
    }

    fun importModProjectTree(ui: LauncherUi, uri: Uri) {
        reloadModProjects(ui) { it.import(uri) }
    }

    fun createModProject(ui: LauncherUi, name: String) {
        if (name.isBlank()) return
        reloadModProjects(ui) { it.create(name.trim()) }
    }

    // ---- Post-Download Missing Required Mod Dependencies ----

    fun pendingMissingDepInstall(ui: LauncherUi): Pair<Pair<String, String>, List<JSONObject>>? {
        val queue = ui.storeDownloads ?: return null
        val first = queue.installed.firstOrNull() ?: return null
        val (inst, modId) = first
        if (ui.state.optString("activeInstance") != inst) return null
        val mod = ui.state.optJSONArray("mods").objects().find { it.optString("id") == modId } ?: return null
        val missing = mod.optJSONArray("dependencies").objects().filter {
            !it.optBoolean("optional") && it.optString("status") in setOf("missing", "outdated")
        }
        return if (missing.isEmpty()) null else first to missing
    }

    private suspend fun loadRemoteThumb(url: String, maxDim: Int): Triple<Int, Int, ByteArray>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = if (url.startsWith("data:image/jpeg;base64,") && url.length <= 200_000) {
                    Base64.decode(url.substringAfter(','), Base64.DEFAULT)
                } else {
                    SteamWorkshopPreview.load(url) ?: return@runCatching null
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth !in 1..16384 || bounds.outHeight !in 1..16384) return@runCatching null
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim * 2) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching null
                try {
                    val scale = (maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1)).coerceAtMost(1f)
                    val outBmp = if (scale < 0.99f) {
                        Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
                    } else bmp
                    try {
                        Triple(outBmp.width, outBmp.height, RustUiBridge.bitmapToStraightRgba(outBmp, pureWhiteAlpha = false))
                    } finally {
                        if (outBmp !== bmp) outBmp.recycle()
                    }
                } finally {
                    bmp.recycle()
                }
            }.getOrNull()
        }

    private fun loadSourceIcon(dir: File): Triple<Int, Int, ByteArray>? {
        for (name in listOf("icon.png", "icon_small.png", "icon_workshop.png")) {
            val file = File(dir, name)
            if (!file.isFile || Files.isSymbolicLink(file.toPath())) continue
            val res = runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, opts)
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return@runCatching null
                opts.inJustDecodeBounds = false
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888
                opts.inSampleSize = 1
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 128) opts.inSampleSize *= 2
                val bmp = BitmapFactory.decodeFile(file.path, opts) ?: return@runCatching null
                try {
                    Triple(bmp.width, bmp.height, RustUiBridge.bitmapToStraightRgba(bmp, pureWhiteAlpha = false))
                } finally {
                    bmp.recycle()
                }
            }.getOrNull()
            if (res != null) return res
        }
        return null
    }

    companion object {
        const val MODS_APP_ID = 1281930
        const val TERRARIA_APP_ID = 105600
        private const val PAGE_SIZE = 24
        private val wsIdRegex = Regex("[0-9]{1,20}")
        private val wsUrlRegex = Regex("""(?:steamcommunity\.com/sharedfiles/filedetails/\?[^\s]*id=|workshop/filedetails/\?[^\s]*id=)([0-9]{1,20})""", RegexOption.IGNORE_CASE)

        fun extractWorkshopId(term: String): String? =
            if (wsIdRegex.matches(term)) term else wsUrlRegex.find(term)?.groupValues?.getOrNull(1)

        val workshopSorts = listOf(
            "popular" to "最热门",
            "highestRated" to "最受好评（发布至今）",
            "newest" to "最近发行",
            "updated" to "最新更新",
            "subscriptions" to "不重复订阅者总计",
            "playtimeTrend" to "近期游戏时间",
            "averagePlaytimeTrend" to "近期平均游戏时间",
            "totalPlaytime" to "总计游戏时间",
            "averagePlaytime" to "总计平均游戏时间",
            "sessionsTrend" to "游戏会话数",
            "totalSessions" to "总计游戏会话数",
        )
        val workshopDays = listOf(
            "1" to "今天",
            "7" to "1 周",
            "30" to "30 天",
            "90" to "3 个月",
            "180" to "6 个月",
            "365" to "1 年",
            "0" to "发布至今",
        )
        val modCategories = listOf(
            "New Content", "Utilities", "Library", "Translation",
            "Quality of Life", "Gameplay Tweaks", "Audio Tweaks", "Visual Tweaks", "Custom World Gen",
        )
        val worldCategories = listOf(
            "Adventure", "Golf", "All Items", "Starter", "Journey", "Classic",
            "Expert", "Master", "Challenge", "Corruption", "Crimson", "Small", "Medium", "Large", "Other",
        ).map { "$it Worlds" }
        val packCategories = listOf(
            "From Terraria Mods", "Popular Culture", "Fun/Silly", "High Resolution",
            "Music", "Language/Translations", "Overhaul", "Tweaks", "Other Packs",
        )
        val modVersions = listOf("1.3", "1.4.3", "1.4.4", "1.4.4-Transitive")
        val modLanguages = listOf(
            "English", "German", "Italian", "French", "Spanish", "Russian", "Chinese", "Portuguese", "Polish",
        )

        private const val CACHE_TTL_MS = 300_000L
        private val catalogCache = LinkedHashMap<String, Pair<Long, JSONObject>>()

        private fun getCachedCatalog(key: String): JSONObject? = synchronized(catalogCache) {
            val entry = catalogCache[key] ?: return@synchronized null
            if (entry.first <= SystemClock.elapsedRealtime()) {
                catalogCache.remove(key)
                null
            } else {
                catalogCache.remove(key)
                catalogCache[key] = entry
                entry.second
            }
        }

        private fun putCachedCatalog(key: String, value: JSONObject) = synchronized(catalogCache) {
            catalogCache.remove(key)
            catalogCache[key] = (SystemClock.elapsedRealtime() + CACHE_TTL_MS) to value
            while (catalogCache.size > 32) {
                catalogCache.remove(catalogCache.keys.first())
            }
        }
    }
}
