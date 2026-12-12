package app.com.tmlpocket.feature.launcher.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.feature.mods.WorkshopContentInstaller
import java.io.File
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val MODS = 1281930
private const val TERRARIA = 105600
private const val PAGE_SIZE = 24
private val workshopId = Regex("[0-9]{1,20}")
private val workshopUrlId = Regex("""(?:steamcommunity\.com/sharedfiles/filedetails/\?[^\s]*id=|workshop/filedetails/\?[^\s]*id=)([0-9]{1,20})""", RegexOption.IGNORE_CASE)
private fun extractWorkshopId(term: String): String? =
    if (workshopId.matches(term)) term else workshopUrlId.find(term)?.groupValues?.getOrNull(1)
private val sorts =
    listOf(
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
private val days =
    listOf(
        "1" to "今天",
        "7" to "1 周",
        "30" to "30 天",
        "90" to "3 个月",
        "180" to "6 个月",
        "365" to "1 年",
        "0" to "发布至今",
    )
private val modCategories =
    listOf(
        "New Content",
        "Utilities",
        "Library",
        "Translation",
        "Quality of Life",
        "Gameplay Tweaks",
        "Audio Tweaks",
        "Visual Tweaks",
        "Custom World Gen",
    )
private val worldCategories =
    listOf(
            "Adventure",
            "Golf",
            "All Items",
            "Starter",
            "Journey",
            "Classic",
            "Expert",
            "Master",
            "Challenge",
            "Corruption",
            "Crimson",
            "Small",
            "Medium",
            "Large",
            "Other",
        )
        .map { "$it Worlds" }
private val packCategories =
    listOf(
        "From Terraria Mods",
        "Popular Culture",
        "Fun/Silly",
        "High Resolution",
        "Music",
        "Language/Translations",
        "Overhaul",
        "Tweaks",
        "Other Packs",
    )
private val versions = listOf("1.3", "1.4.3", "1.4.4", "1.4.4-Transitive")
private val languages =
    listOf(
        "English",
        "German",
        "Italian",
        "French",
        "Spanish",
        "Russian",
        "Chinese",
        "Portuguese",
        "Polish",
    )

private data class CatalogQuery(
    val app: Int,
    val search: String = "",
    val sort: String = "popular",
    val days: String = "90",
    val resourceType: String = "packs",
    val category: String = "",
    val version: String = "",
    val language: String = "",
) {
    fun args(page: Int) =
        params(
                "appId" to app,
                "search" to search,
                "sort" to sort,
                "days" to days.toInt(),
                "page" to page,
                "pageSize" to PAGE_SIZE,
            )
            .apply {
                if (category.isNotBlank()) put("category", category)
                else if (app == TERRARIA) put("category", "@terraria-$resourceType")
                if (version.isNotBlank()) put("version", version)
                if (language.isNotBlank()) put("language", language)
            }
}

private data class CatalogCacheKey(val account: String, val query: CatalogQuery, val page: Int)
private data class CachedCatalog(val expires: Long, val result: JSONObject)

private const val CATALOG_CACHE_TTL_MS = 300_000L
private const val CATALOG_CACHE_LIMIT = 32
private val catalogCache = linkedMapOf<CatalogCacheKey, CachedCatalog>()

private fun cachedCatalog(account: String, query: CatalogQuery, page: Int): JSONObject? =
    synchronized(catalogCache) {
        val key = CatalogCacheKey(account, query, page)
        val cached = catalogCache[key] ?: return@synchronized null
        if (cached.expires <= SystemClock.elapsedRealtime()) {
            catalogCache.remove(key)
            null
        } else {
            catalogCache.remove(key)
            catalogCache[key] = cached
            cached.result
        }
    }

private fun cacheCatalog(account: String, query: CatalogQuery, page: Int, result: JSONObject) {
    synchronized(catalogCache) {
        val key = CatalogCacheKey(account, query, page)
        catalogCache.remove(key)
        catalogCache[key] =
            CachedCatalog(SystemClock.elapsedRealtime() + CATALOG_CACHE_TTL_MS, result)
        while (catalogCache.size > CATALOG_CACHE_LIMIT) {
            catalogCache.remove(catalogCache.keys.first())
        }
    }
}

private fun normalize(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .trim()
        .replace(Regex("\\s+"), " ")

private fun compact(text: String) = text.replace(Regex("[\\p{P}\\p{Z}\\s]+"), "")

internal fun scoreWorkshopMatch(
    rawTitle: String,
    rawInternalName: String,
    subs: Long,
    votes: Long,
    query: String,
): Double {
    val term = normalize(stripTerrariaAndBbCode(query))
    if (term.isEmpty()) return 0.0
    val key = compact(term)
    val terms = term.split(' ').filter(String::isNotBlank)
    val title = normalize(stripTerrariaAndBbCode(rawTitle))
    val name = compact(title)
    val internal = normalize(rawInternalName)
    val internalCompact = compact(internal)
    val safeSubs = subs.coerceAtLeast(0L)
    val safeVotes = votes.coerceAtLeast(0L)
    val titleScore =
        when {
            title == term || (key.isNotEmpty() && (name == key || internalCompact == key)) -> 50.0
            key.isNotEmpty() && (name.startsWith(key) || title.startsWith(term) || internalCompact.startsWith(key)) -> 40.0
            terms.isNotEmpty() && terms.all { title.contains(it) } -> 30.0
            key.isNotEmpty() && (name.contains(key) || internalCompact.contains(key)) -> 20.0
            else -> 0.0
        }
    return titleScore + kotlin.math.ln(1.0 + safeSubs) * 3.5 + kotlin.math.ln(1.0 + safeVotes) * 1.5
}

internal fun rankWorkshop(items: List<JSONObject>, query: String, keepServerSort: Boolean): List<JSONObject> {
    if (query.isBlank() || keepServerSort) return items
    return items
        .map { item ->
            val subs = item.optLong("subscriptions").coerceAtLeast(0L)
            val score = scoreWorkshopMatch(
                rawTitle = item.optString("title"),
                rawInternalName = item.tag("name"),
                subs = subs,
                votes = item.optLong("votesUp"),
                query = query,
            )
            Triple(item, score, subs)
        }
        .sortedWith(
            compareByDescending<Triple<JSONObject, Double, Long>> { it.second }.thenByDescending { it.third }
        )
        .map { it.first }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoreWorkshop(ui: LauncherUi, initialApp: Int, accountKey: String = "") {
    val app = initialApp
    var query by remember(app) { mutableStateOf(CatalogQuery(app)) }
    var input by rememberSaveable(app) { mutableStateOf("") }
    var filters by rememberSaveable(app) { mutableStateOf(false) }
    var filtersInitialized by rememberSaveable(app) { mutableStateOf(false) }
    var page by remember(query) { mutableIntStateOf(1) }
    var revision by remember(query) { mutableIntStateOf(0) }
    var results by remember(query) { mutableStateOf(emptyList<JSONObject>()) }
    var more by remember(query) { mutableStateOf(false) }
    var busy by remember(query) { mutableStateOf(true) }
    var failure by remember(query) { mutableStateOf("") }
    var detailId by rememberSaveable(app) { mutableStateOf("") }
    val grid = rememberLazyGridState()
    val isMod = app == MODS
    val instance = ui.state.optString("activeInstance")
    val queue = LocalStoreDownloads.current
    val completed = remember(queue.tasks.toList(), instance, app) {
        queue.tasks.filter { it.instance == instance && it.method == "workshop.download" &&
            it.args.optInt("appId") == app && it.status == "completed" }
    }
    val mods = ui.state.optJSONArray("mods")
    val installedNames = remember(mods, isMod) {
        if (!isMod) emptySet() else mods.objects().filter { it.isNull("error") || it.optString("error").isEmpty() }
            .map { it.optString("id").lowercase(Locale.ROOT) }.filter(String::isNotBlank).toSet()
    }
    val installedIds = if (isMod) remember(installedNames, completed) {
        completed.filter { it.modId.lowercase(Locale.ROOT) in installedNames }
            .map { it.args.optString("id") }.filter(String::isNotBlank).toSet()
    } else {
        val directory = ui.state.optJSONArray("instances").objects().firstOrNull { it.optString("id") == instance }
            ?.optString("directory").orEmpty()
        val worlds = query.resourceType == "worlds"
        var ids by remember(directory, worlds) { mutableStateOf<Set<String>?>(null) }
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        var resumed by remember { mutableIntStateOf(0) }
        DisposableEffect(lifecycle) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed++
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(directory, worlds, completed, resumed) {
            ids = if (directory.isBlank()) emptySet() else withContext(Dispatchers.IO) {
                WorkshopContentInstaller.installedResourceIds(File(directory), worlds)
            }
        }
        ids
    }
    val visible = remember(results, installedNames, installedIds) {
        if (installedIds == null) emptyList() else results.filterNot {
            it.optString("id") in installedIds || (isMod && it.tag("name").lowercase(Locale.ROOT) in installedNames)
        }
    }

    LaunchedEffect(query, page, revision) {
        busy = true
        failure = ""
        if (page == 1) {
            grid.scrollToItem(0)
            results = emptyList()
            more = false
        }
        try {
            val cached = if (revision == 0) cachedCatalog(accountKey, query, page) else null
            val result = cached ?: ui.request("workshop.query", query.args(page)) as JSONObject
            if (cached == null) cacheCatalog(accountKey, query, page, result)
            val items = result.optJSONArray("items").objects()
            val seen = results.mapTo(mutableSetOf()) { it.optString("id") }
            val newItems = items.filter { seen.add(it.optString("id")) }
            val combined = results + newItems
            results = rankWorkshop(combined, query.search, keepServerSort = query.sort != "popular")
            val total = result.optInt("total")
            more = items.isNotEmpty() && results.size < total && page * PAGE_SIZE < total
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "工坊目录读取失败，请重试。"
        } finally {
            busy = false
        }
    }
    // Auto-search debounce when typing, and immediate reset when search text is cleared
    LaunchedEffect(input) {
        val term = input.trim()
        if (term.isEmpty()) {
            if (query.search.isNotEmpty()) {
                detailId = ""
                query = query.copy(search = "")
            }
            return@LaunchedEffect
        }
        if (extractWorkshopId(term) != null) return@LaunchedEffect
        delay(450)
        if (query.search != term) {
            detailId = ""
            query = query.copy(search = term)
        }
    }
    val search: () -> Unit = {
        val term = input.trim()
        val directId = extractWorkshopId(term)
        if (directId != null) detailId = directId
        else {
            detailId = ""
            if (query.search != term) query = query.copy(search = term)
            else if (page != 1) page = 1 else revision++
        }
    }
    val header: @Composable () -> Unit = {
        val liquid = LocalLauncherSkin.current == "liquid"
        val colors = MaterialTheme.colorScheme
        val shape = MaterialTheme.shapes.small
        val pillShape = RoundedCornerShape(999.dp)
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .then(
                    if (liquid) Modifier.launcherGlass(GlassRole.Panel, 20.dp)
                    else Modifier.background(colors.surface, shape).border(1.dp, colors.outline, shape),
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            val portrait = maxWidth < 520.dp
            LaunchedEffect(portrait) {
                if (!filtersInitialized) {
                    filters = !portrait
                    filtersInitialized = true
                }
            }
            val activeFilterCount =
                (if (query.category.isNotBlank()) 1 else 0) +
                    (if (query.version.isNotBlank()) 1 else 0) +
                    (if (query.language.isNotBlank()) 1 else 0)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Unified compact search bar with inline result count + Filters toggle pill
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val searchFieldMod =
                        if (liquid) Modifier.launcherGlass(GlassRole.Control, 20.dp, capsule = true)
                        else Modifier.background(colors.surfaceVariant.copy(alpha = 0.38f), pillShape)
                            .border(1.dp, colors.outline, pillShape)
                    Row(
                        Modifier
                            .weight(1f)
                            .height(36.dp)
                            .tutorialTarget(TutorialStep.SearchMods)
                            .then(searchFieldMod)
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val hint = ui.t("搜索名称或项目编号")
                        BasicTextField(
                            input,
                            { input = it },
                            Modifier.weight(1f).semantics { contentDescription = hint },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontSize = 13.sp),
                            cursorBrush = SolidColor(colors.primary),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search() }),
                            decorationBox = { inner ->
                                Box {
                                    if (input.isEmpty()) Text(hint, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1)
                                    inner()
                                }
                            },
                        )
                        if (input.isNotEmpty()) {
                            Text(
                                "×",
                                Modifier
                                    .clip(pillShape)
                                    .clickable {
                                        input = ""
                                        if (query.search.isNotEmpty()) {
                                            detailId = ""
                                            query = query.copy(search = "")
                                        }
                                    }
                                    .padding(horizontal = 4.dp),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        val countText = when {
                            installedIds == null || busy && visible.isEmpty() -> "…"
                            failure.isBlank() -> formatCompactCount(visible.size.toLong()) + if (more) "+" else ""
                            else -> ""
                        }
                        if (countText.isNotEmpty()) {
                            Text(
                                countText,
                                fontSize = 11.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = search, modifier = Modifier.size(30.dp)) {
                            StoreIcon("search", Modifier.size(16.dp), label = ui.t("搜索工坊"))
                        }
                    }
                    Row(
                        Modifier
                            .height(36.dp)
                            .clip(pillShape)
                            .background(if (filters || activeFilterCount > 0) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.4f))
                            .border(1.dp, if (filters || activeFilterCount > 0) colors.primary else colors.outline, pillShape)
                            .clickable { filters = !filters }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        StoreIcon("sliders", Modifier.size(15.dp), label = ui.t(if (filters) "收起筛选" else "展开筛选"))
                        val filterLabel = when {
                            portrait && activeFilterCount > 0 -> activeFilterCount.toString()
                            portrait -> ""
                            activeFilterCount > 0 -> "${ui.t("筛选")} · $activeFilterCount"
                            else -> ui.t("筛选")
                        }
                        if (filterLabel.isNotEmpty()) {
                            Text(filterLabel, fontSize = 11.sp, color = if (filters || activeFilterCount > 0) colors.primary else colors.onSurface)
                        }
                    }
                }

                // Compact themed DropdownMenu filter pills
                CatalogFold(filters) {
                    val categories = when {
                        isMod -> modCategories
                        query.resourceType == "worlds" -> worldCategories
                        else -> packCategories
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorkshopFilterPill(
                            selected = query.sort,
                            options = sorts.map { it.first to ui.t(it.second) },
                            highlighted = query.sort != "popular",
                        ) { detailId = ""; query = query.copy(sort = it) }
                        WorkshopFilterPill(
                            selected = query.days,
                            options = days.map { it.first to ui.t(it.second) },
                            highlighted = query.days != "90",
                        ) { detailId = ""; query = query.copy(days = it) }
                        if (!isMod) {
                            WorkshopFilterPill(
                                selected = query.resourceType,
                                options = listOf("packs" to ui.t("资源包"), "worlds" to ui.t("世界")),
                                highlighted = query.resourceType != "packs",
                            ) { detailId = ""; query = query.copy(resourceType = it, category = "") }
                        }
                        WorkshopFilterPill(
                            selected = query.category,
                            options = listOf("" to ui.t("全部内容")) + categories.map { it to it },
                            highlighted = query.category.isNotBlank(),
                        ) { detailId = ""; query = query.copy(category = it) }
                        if (isMod) {
                            WorkshopFilterPill(
                                selected = query.version,
                                options = listOf("" to ui.t("全部版本")) + versions.map { it to it },
                                highlighted = query.version.isNotBlank(),
                            ) { detailId = ""; query = query.copy(version = it) }
                            WorkshopFilterPill(
                                selected = query.language,
                                options = listOf("" to ui.t("全部语言")) + languages.map { it to it },
                                highlighted = query.language.isNotBlank(),
                            ) { detailId = ""; query = query.copy(language = it) }
                        }
                        if (activeFilterCount > 0) {
                            Text(
                                ui.t("重置"),
                                Modifier
                                    .clip(pillShape)
                                    .clickable { detailId = ""; query = query.copy(category = "", version = "", language = "") }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                fontSize = 11.sp,
                                color = colors.primary,
                            )
                        }
                    }
                }
            }
        }
    }
    val topInset = LocalLiquidTopInset.current
    val liquidWorkshop = LocalLauncherSkin.current == "liquid"
    val colors = MaterialTheme.colorScheme
    val cardShape = MaterialTheme.shapes.small
    Column(Modifier.fillMaxSize().padding(top = topInset + 4.dp)) {
        // Sticky search & filter header outside LazyVerticalGrid so search input never loses focus
        Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            header()
        }
        Spacer(Modifier.height(6.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cols = when {
                maxWidth < 520.dp -> 1
                maxWidth >= 900.dp -> 3
                else -> 2
            }
            val bannerHeight = when {
                maxWidth < 520.dp -> 96.dp
                maxWidth >= 900.dp -> 108.dp
                else -> 98.dp
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(cols),
                state = grid,
                contentPadding = PaddingValues(start = 6.dp, end = 6.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible, key = { it.optString("id") }) { item ->
                    val id = item.optString("id")
                    val rawName = item.optString("title").ifBlank { id }
                    val name = stripTerrariaAndBbCode(rawName).ifBlank { id }
                    val richName = remember(rawName) { formatTerrariaRichText(rawName, darkSurface = true, accentColor = colors.primary) }
                    val tags = item.optJSONArray("tags").storeStrings()
                    val author = item.optString("author").ifBlank { item.tag("author") }
                    val bannerUrl = item.optString("bannerUrl").ifBlank { item.optString("previewUrl") }
                    val iconUrl = item.optString("previewUrl").ifBlank { bannerUrl }
                    val commentCount = item.optLong("commentCount")
                    val previewCount = item.optInt("previewCount")
                    val modSide = item.optString("modSide").ifBlank { item.tag("modside") }
                    val bg = if (liquidWorkshop) colors.surface.copy(alpha = 0.72f) else colors.surface

                    // Rich Visual Banner Card matching launcher-adaptive-ui.html
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(bg)
                            .border(1.dp, colors.outline, cardShape)
                            .clickable { detailId = id },
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(bannerHeight)
                                .background(colors.background),
                        ) {
                            StoreImage(bannerUrl, name, Modifier.fillMaxSize())
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(
                                        androidx.compose.ui.graphics.Brush.verticalGradient(
                                            listOf(
                                                androidx.compose.ui.graphics.Color(0x24080C18),
                                                androidx.compose.ui.graphics.Color(0xDC080C18),
                                            ),
                                        ),
                                    )
                                    .padding(8.dp),
                            ) {
                                // Top-left votes badge + top-right comments & pics pills
                                Row(
                                    Modifier.align(Alignment.TopStart).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "★ ${formatCompactCount(item.optLong("votesUp"))}",
                                        Modifier
                                            .background(androidx.compose.ui.graphics.Color(0xBD080C18), cardShape)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = androidx.compose.ui.graphics.Color.White,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (commentCount > 0L) {
                                            Text(
                                                "💬 ${formatCompactCount(commentCount)}",
                                                Modifier
                                                    .background(androidx.compose.ui.graphics.Color(0xBD080C18), cardShape)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                                fontSize = 10.sp,
                                                color = androidx.compose.ui.graphics.Color(0xFFE2E8F0),
                                            )
                                        }
                                        val rightPill = when {
                                            previewCount > 1 -> "$previewCount ${ui.t("图")}"
                                            modSide.isNotBlank() -> modSide
                                            else -> tags.firstOrNull().orEmpty()
                                        }
                                        if (rightPill.isNotBlank()) {
                                            Text(
                                                rightPill,
                                                Modifier
                                                    .background(androidx.compose.ui.graphics.Color(0xBD080C18), cardShape)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                                fontSize = 10.sp,
                                                color = androidx.compose.ui.graphics.Color(0xFFCBD5E1),
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                // Bottom icon + title + author/tags
                                Row(
                                    Modifier.align(Alignment.BottomStart).fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(32.dp)
                                            .clip(cardShape)
                                            .background(colors.surface)
                                            .border(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.35f), cardShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        StoreImage(iconUrl, null, Modifier.fillMaxSize()) {
                                            StoreIcon(if (isMod) "mod" else "wallpaper", Modifier.size(18.dp))
                                        }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            richName,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = androidx.compose.ui.graphics.Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            author.ifBlank { tags.take(3).joinToString(" · ").ifBlank { "ID $id" } },
                                            fontSize = 10.sp,
                                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.78f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        // Card Footer: Subscribers · Side + crisp Install / Installed pill
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val footMeta = listOf(
                                "${formatCompactCount(item.optLong("subscriptions"))} ${ui.t("订阅")}",
                                modSide,
                            ).filter(String::isNotBlank).joinToString(" · ")
                            Text(
                                footMeta,
                                fontSize = 11.sp,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 6.dp),
                            )
                            if (isMod) {
                                Box(if (item === visible.firstOrNull()) Modifier.tutorialTarget(TutorialStep.DownloadMod) else Modifier) {
                                    StoreWorkshopDownload(
                                        ui,
                                        params("appId" to MODS, "id" to id),
                                        name,
                                        compact = true,
                                    )
                                }
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        when {
                            busy || installedIds == null -> CatalogLoading(ui.t("正在读取 Steam 创意工坊…"))
                            failure.isNotBlank() -> {
                                Text(ui.t(failure), color = colors.error)
                                StoreAction(onClick = { revision++ }) { Text(ui.t("重试")) }
                            }
                            more -> StoreAction(onClick = { page++ }) { Text(ui.t("加载更多")) }
                            visible.isEmpty() -> BrowserEmptyState(ui, "search", "没有找到项目", "试试其他关键词或分类。")
                        }
                        Text(
                            ui.t("模组、世界与资源包会先下载到暂存区，再按工坊内容类型校验并安装。匿名访问受 Steam 项目权限限制。"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }

    if (detailId.isNotBlank()) {
        BackHandler { detailId = "" }
        val initialItem = results.find { it.optString("id") == detailId }
        val internal = initialItem?.tag("name").orEmpty()
        val matchedLocal = if (internal.isNotBlank()) installedMod(ui, internal) else null
        ModDetailSheet(
            ui = ui,
            target = ModDetailTarget(
                appId = app,
                workshopId = detailId,
                localMod = matchedLocal,
                initialWorkshopItem = initialItem,
                initialTab = "overview",
            ),
            onClose = { detailId = "" },
        )
    }
}

@Composable
private fun WorkshopFilterPill(
    selected: String,
    options: List<Pair<String, String>>,
    highlighted: Boolean,
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pillShape = RoundedCornerShape(999.dp)
    var expanded by remember { mutableStateOf(false) }
    val display = options.find { it.first == selected }?.second ?: selected
    Box {
        Row(
            Modifier
                .clip(pillShape)
                .background(if (highlighted) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.42f))
                .border(1.dp, if (highlighted) colors.primary else colors.outline, pillShape)
                .clickable { expanded = true }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "$display ⌄",
                fontSize = 11.sp,
                color = if (highlighted) colors.primary else colors.onSurface,
                maxLines = 1,
            )
        }
        LauncherSelectMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 300.dp),
        ) {
            options.forEach { (id, text) ->
                DropdownMenuItem(
                    text = { Text(text, fontSize = 12.sp) },
                    onClick = {
                        expanded = false
                        onSelect(id)
                    },
                )
            }
        }
    }
}

private fun workshopStats(ui: LauncherUi, item: JSONObject) =
    "★ ${item.optLong("votesUp")} · " +
        ui.t("{count} 人订阅").replace("{count}", item.optLong("subscriptions").toString())

private fun JSONObject.tag(tag: String): String {
    val values = optJSONObject("keyValues") ?: return ""
    val name =
        values.keys().asSequence().firstOrNull { it.equals(tag, ignoreCase = true) } ?: return ""
    return values.optString(name)
}

private suspend fun readWorkshopItem(ui: LauncherUi, app: Int, id: String): JSONObject {
    require(workshopId.matches(id)) { ui.t("请输入 Steam 创意工坊项目编号") }
    val item = ui.request("workshop.details", params("appId" to app, "id" to id)) as JSONObject
    check(item.optInt("appId") == app && item.optString("id") == id) { ui.t("Steam 返回的项目与所选工坊不匹配") }
    return item
}

@Composable
private fun WorkshopDetail(
    ui: LauncherUi,
    app: Int,
    id: String,
    initial: JSONObject?,
    back: () -> Unit,
) {
    var item by remember(id) { mutableStateOf(initial) }
    var error by remember(id) { mutableStateOf("") }
    var loading by remember(id) { mutableStateOf(true) }
    var revision by remember(id) { mutableIntStateOf(0) }
    var depsOpen by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, revision) {
        loading = true
        error = ""
        try {
            item = readWorkshopItem(ui, app, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message.orEmpty()
        } finally {
            loading = false
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (item == null) StoreAction(onClick = back) { Text(ui.t("返回列表")) }
        if (loading) CatalogLoading(ui.t("正在读取 Steam 创意工坊…"))
        if (error.isNotBlank()) {
            Text(ui.t(error), color = MaterialTheme.colorScheme.error)
            StoreAction(onClick = { revision++ }) { Text(ui.t("重试")) }
        }
        val info = item ?: return@Column
        val title = info.optString("title").ifBlank { id }
        StoreCard {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(62.dp, 68.dp).background(MaterialTheme.colorScheme.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        StoreIcon(if (app == MODS) "mod" else "wallpaper", Modifier.size(30.dp))
                        StoreImage(info.optString("previewUrl"), title, Modifier.size(46.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            (if (app == MODS) "tModLoader" else "Terraria") + " Workshop",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            ui.t("创作者：{creator} · 项目编号 {id}")
                                .replace(
                                    "{creator}",
                                    info.optString("creator").ifBlank { ui.t("未知") },
                                )
                                .replace("{id}", id),
                            fontSize = 12.sp,
                        )
                        Text(
                            info.optString("description").take(2400).ifBlank { ui.t("此项目未提供简介。") },
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                        Text(workshopStats(ui, info), fontSize = 12.sp)
                        val tags = info.optJSONArray("tags").storeStrings()
                        if (tags.isNotEmpty())
                            Text(
                                tags.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StoreAction(onClick = back) { Text(ui.t("返回列表")) }
                    StoreAction(
                        onClick = {
                            ui.action(
                                "openExternal",
                                params(
                                    "url" to
                                        "https://steamcommunity.com/sharedfiles/filedetails/?id=$id"
                                ),
                            )
                        }
                    ) {
                        Text(ui.t("查看 Steam 页面"))
                    }
                    StoreWorkshopDownload(ui, params("id" to id, "appId" to app), title)
                }
            }
        }
        if (app == MODS) {
            StoreAction(onClick = { depsOpen = !depsOpen }) { Text(ui.t("查看工坊依赖")) }
            if (depsOpen) {
                val names =
                    info
                        .tag("modreferences")
                        .split(',')
                        .map(String::trim)
                        .filter(String::isNotBlank)
                        .distinct()
                val ids =
                    info.optJSONArray("dependencyIds").storeStrings().filter(workshopId::matches)
                if (names.isEmpty() && ids.isEmpty()) Text(ui.t("工坊未列出依赖。"))
                names.forEach { name ->
                    val installed = installedMod(ui, name)
                    Text(
                        (installed?.optString("title") ?: name) +
                            " · " +
                            ui.t(if (installed == null) "未安装" else "已安装")
                    )
                }
                ids.forEach { child ->
                    StoreAction(
                        onClick = {
                            ui.action(
                                "openExternal",
                                params(
                                    "url" to
                                        "https://steamcommunity.com/sharedfiles/filedetails/?id=$child"
                                ),
                            )
                        }
                    ) {
                        Text(ui.t("工坊项目 {id}").replace("{id}", child))
                    }
                }
            }
        }
    }
}

private fun installedMod(ui: LauncherUi, name: String) =
    ui.state.optJSONArray("mods").objects().find {
        it.optString("id").equals(name, ignoreCase = true) &&
            (it.isNull("error") || it.optString("error").isEmpty())
    }

private data class WorkshopDependency(val title: String, val args: JSONObject)

private suspend fun missingWorkshopDeps(ui: LauncherUi, id: String): List<WorkshopDependency> {
    val info = readWorkshopItem(ui, MODS, id)
    val missing = linkedMapOf<String, WorkshopDependency>()
    for (childId in info.optJSONArray("dependencyIds").storeStrings().distinct()) {
        if (childId == id || !workshopId.matches(childId)) continue
        val child =
            try {
                readWorkshopItem(ui, MODS, childId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        val internal = child?.tag("name").orEmpty()
        if (internal.isNotEmpty() && installedMod(ui, internal) != null) continue
        val args = params("appId" to MODS, "id" to childId)
        if (internal.isNotEmpty()) args.put("expectedMod", internal)
        missing[internal.ifEmpty { childId }.lowercase(Locale.ROOT)] =
            WorkshopDependency(child?.optString("title") ?: childId, args)
    }
    info.tag("modreferences").split(',').map(String::trim).filter(String::isNotBlank).forEach { name
        ->
        if (installedMod(ui, name) == null)
            missing.putIfAbsent(
                name.lowercase(Locale.ROOT),
                WorkshopDependency(name, params("appId" to MODS, "expectedMod" to name)),
            )
    }
    return missing.values.toList()
}

@Composable
internal fun StoreWorkshopDownload(
    ui: LauncherUi,
    target: JSONObject,
    title: String,
    compact: Boolean = false,
) {
    val queue = LocalStoreDownloads.current
    val scope = rememberCoroutineScope()
    val app = target.optInt("appId")
    val id = target.optString("id")
    val source = if (app == MODS) "tModLoader 创意工坊" else "Terraria 创意工坊"
    val task = queue.matching("workshop.download", target)
    val instance = ui.state.optString("activeInstance")
    var failed by remember(instance, title) { mutableStateOf("") }
    var dependencies by
        remember(instance, title) { mutableStateOf(emptyList<WorkshopDependency>()) }
    var checking by remember(instance, title) { mutableStateOf(false) }
    fun enqueue() {
        if (ui.state.optString("activeInstance") == instance)
            queue.enqueue(
                "workshop.download",
                JSONObject(target.toString()).put("title", title),
                title,
                source,
            )
    }
    fun check() {
        if (app != MODS || id.isBlank()) {
            enqueue()
            return
        }
        checking = true
        failed = ""
        scope.launch {
            try {
                val missing = missingWorkshopDeps(ui, id)
                if (ui.state.optString("activeInstance") == instance) {
                    if (missing.isEmpty()) enqueue() else dependencies = missing
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = e.message ?: "读取工坊详情失败"
            } finally {
                checking = false
            }
        }
    }
    val label =
        when {
            task?.status == "paused" -> ui.t("已暂停")
            task?.status == "queued" -> ui.t("排队中")
            task?.status == "running" -> {
                val progress = queue.liveTask(task.id)?.optInt("progress", -1) ?: -1
                if (progress >= 0) "$progress%" else ui.t("下载中")
            }
            checking -> ui.t("正在读取…")
            target.optString("expectedVersion").isNotBlank() ->
                ui.t("更新至 {version}").replace("{version}", target.optString("expectedVersion"))
            else -> ui.t("下载并安装")
        }
    val click: () -> Unit = { if (task != null) queue.focused = task.id else check() }
    val compactPillShape = if (LocalLauncherSkin.current == "liquid") RoundedCornerShape(999.dp) else MaterialTheme.shapes.small
    if (compact) {
        val compactLabel = when {
            task?.status == "paused" -> ui.t("已暂停")
            task?.status == "queued" -> ui.t("排队中")
            task?.status == "running" -> {
                val progress = queue.liveTask(task.id)?.optInt("progress", -1) ?: -1
                if (progress >= 0) "$progress%" else ui.t("下载中")
            }
            checking -> "…"
            else -> ui.t("安装")
        }
        val colors = MaterialTheme.colorScheme
        Text(
            compactLabel,
            Modifier
                .clip(compactPillShape)
                .background(if (task != null) colors.primaryContainer else colors.primary)
                .clickable(enabled = !checking, onClick = click)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (task != null) colors.primary else colors.onPrimary,
            maxLines = 1,
        )
    } else
        StoreAction(onClick = click, enabled = !checking) {
            StoreIcon("download")
            Spacer(Modifier.width(5.dp))
            Text(label)
        }
    if (failed.isNotBlank() || dependencies.isNotEmpty()) {
        val close = {
            failed = ""
            dependencies = emptyList<WorkshopDependency>()
        }
        LauncherAlertDialog(
            onDismissRequest = close,
            title = { Text(ui.t(if (failed.isNotBlank()) "前置模组检查失败" else "下载必需前置模组")) },
            text = {
                Column {
                    if (failed.isNotBlank()) Text(ui.t(failed))
                    else {
                        Text(ui.t("{name} 声明了以下工坊前置。").replace("{name}", title))
                        dependencies.forEach { Text(it.title) }
                    }
                }
            },
            confirmButton = {
                StoreAction(
                    onClick = {
                        if (failed.isNotBlank()) {
                            close()
                            check()
                        } else {
                            if (ui.state.optString("activeInstance") == instance)
                                dependencies.forEach {
                                    queue.enqueue(
                                        "workshop.download",
                                        it.args.put("title", it.title),
                                        it.title,
                                        source,
                                    )
                                }
                            close()
                            enqueue()
                        }
                    }
                ) {
                    Text(ui.t(if (failed.isNotBlank()) "重试" else "一键下载"))
                }
            },
            dismissButton = {
                StoreAction(
                    onClick = {
                        close()
                        enqueue()
                    }
                ) {
                    Text(ui.t("仅下载当前模组"))
                }
            },
        )
    }
}
