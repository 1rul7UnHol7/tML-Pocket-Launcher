package app.com.tmlpocket.feature.launcher.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.modTitle() = stripTerrariaAndBbCode(optString("title"))
private data class CachedWorkshopMatch(val candidate: String, val result: JSONObject?)
private val modWorkshopMatchCache = mutableMapOf<String, CachedWorkshopMatch>()
private fun JSONObject.updateTarget(modId: String, title: String) = params(
    "appId" to 1281930, "id" to getString("id"), "expectedMod" to modId,
    "expectedVersion" to getString("version"), "title" to title,
)

private fun modSideLabel(mod: JSONObject): String = when (mod.optInt("side", -1)) {
    0 -> "Both"
    1 -> "Client"
    2 -> "Server"
    3 -> "NoSync"
    else -> mod.optString("side").takeIf { it.isNotBlank() && it.toIntOrNull() == null } ?: "Both"
}

private val grayMatrix = ColorMatrix().apply { setToSaturation(0.15f) }

@Composable
internal fun rememberDecodedIcon(data: String): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, data) {
        if (!data.startsWith("data:image/")) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            runCatching {
                val bytes = Base64.decode(data.substringAfter(','), Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
            }.getOrNull()
        }
    }
    return image
}

@Composable
internal fun LibraryThumbnail(data: String, placeholder: @Composable () -> Unit = {}) {
    if (!data.startsWith("data:image/")) return
    val image = rememberDecodedIcon(data)
    val liquid = LocalLauncherSkin.current == "liquid"
    if (image == null) placeholder()
    image?.let {
        Image(
            it,
            null,
            Modifier.size(44.dp).then(if (liquid) Modifier.clip(GlassSquircleShape(12.dp)) else Modifier),
            contentScale = ContentScale.Crop,
        )
    }
}

/** Crisp 38x22dp pill toggle matching launcher-adaptive-ui.html's toggle-track/toggle-knob. */
@Composable
internal fun CompactModToggle(
    checked: Boolean,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val knobOffset by animateDpAsState(if (checked) 16.dp else 0.dp, tween(140), label = "toggle")
    Box(
        Modifier
            .size(width = 38.dp, height = 22.dp)
            .clip(CircleShape)
            .background(if (checked) colors.primary else Color(0xB30F172A))
            .border(1.dp, if (checked) colors.primary else Color.White.copy(alpha = 0.28f), CircleShape)
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = knobOffset)
                .size(16.dp)
                .clip(CircleShape)
                .background(if (checked) colors.onPrimary else Color(0xFF94A3B8)),
        )
    }
}

@Composable
internal fun LibraryMods(ui: LauncherUi) {
    val entries = ui.state.optJSONArray("mods")
    val mods = remember(entries) { entries.objects() }
    val ready = !ui.state.optBoolean("busy")
    val manageable = remember(mods) { mods.filter { !it.optBoolean("builtin") && it.libraryString("error").isEmpty() } }
    val loader = ui.state.libraryString("tml")
    val candidates = remember(manageable, loader) {
        manageable.filter { it.libraryString("version").isNotBlank() }.map {
            params("id" to it.getString("id"), "version" to it.optString("version"),
                "workshopId" to it.optString("workshopId"), "loader" to loader.ifEmpty { it.libraryString("loaderVersion") }, "changed" to it.optLong("changed"), "size" to it.optLong("size"))
        }
    }
    val candidateKey = remember(candidates) { JSONArray(candidates).toString() }
    val instance = ui.state.optString("activeInstance")
    val queue = LocalStoreDownloads.current
    var refresh by remember(instance) { mutableIntStateOf(0) }
    val cachedMatches = remember(instance, candidateKey, refresh) {
        candidates.mapNotNull { candidate ->
            val id = candidate.getString("id")
            modWorkshopMatchCache["$instance:$id"]
                ?.takeIf { it.candidate == candidate.toString() }
                ?.let { id to it.result }
        }.toMap()
    }
    var matches by remember(instance, candidateKey, refresh) { mutableStateOf(cachedMatches) }
    val icons = remember(instance, candidateKey) { mutableStateMapOf<String, String>() }
    var checking by remember(instance, candidateKey, refresh) {
        mutableStateOf(candidates.any { it.getString("id") !in cachedMatches })
    }
    val updates = remember(matches, mods) {
        mods.mapNotNull { mod ->
            val id = mod.getString("id")
            val match = matches[id]?.takeIf { it.optBoolean("update") } ?: return@mapNotNull null
            val title = mod.modTitle().ifBlank { id }
            title to match.updateTarget(id, title)
        }.distinctBy { it.second.getString("expectedMod") }
    }
    val pendingUpdates = updates.filter { queue.matching("workshop.download", it.second) == null }
    var confirmUpdates by remember(instance, candidateKey, refresh) { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    var sort by rememberSaveable { mutableStateOf("name") }
    var viewMode by rememberSaveable { mutableStateOf("cards") } // "cards" | "compact"
    var required by remember { mutableStateOf<JSONObject?>(null) }
    var pendingBulkEnabled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var detailTarget by remember { mutableStateOf<ModDetailTarget?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(instance, candidateKey, refresh) {
        if (candidates.isEmpty()) return@LaunchedEffect
        val pending = candidates.filter { it.getString("id") !in cachedMatches }
        if (pending.isEmpty()) {
            checking = false
            return@LaunchedEffect
        }
        try {
            val results = matches.toMutableMap()
            pending.chunked(8).forEach { batch ->
                val found = ui.request("workshop.checkMods", params("mods" to JSONArray(batch))) as JSONObject
                batch.forEach {
                    val id = it.getString("id")
                    val entry = found.optJSONObject(id)
                    results[id] = entry
                    modWorkshopMatchCache["$instance:$id"] = CachedWorkshopMatch(it.toString(), entry)
                }
                matches = results.toMap()
            }
            val count = results.values.count { it?.optBoolean("update") == true }
            if (refresh > 0 || count > 0) ui.notify(ui.t("检查完成：{updates} 个可更新，{unknown} 个无法确认。")
                .replace("{updates}", count.toString()).replace("{unknown}", results.values.count { it == null }.toString()))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (refresh > 0) ui.notify(ui.t(e.localizedMessage.orEmpty())) }
        finally { checking = false }
    }
    LaunchedEffect(instance, candidateKey) {
        for (batch in mods.filter { it.libraryString("error").isEmpty() }.chunked(24)) {
            try {
                val found = ui.request("mods.icons", params("ids" to JSONArray(batch.map { it.getString("id") }))) as JSONObject
                found.keys().forEach { icons[it] = found.getString(it) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Icons are optional. */ }
        }
    }
    fun enable(ids: List<String>, enabled: Boolean) {
        scope.launch { ui.libraryCall {
            val result = ui.request("mods.enable", params("ids" to JSONArray(ids), "enabled" to enabled))
            required = (result as? JSONObject)?.optJSONObject("missingDependencies")
        } }
    }
    val sorted = remember(mods, matches, query, filter, sort) {
        val terms = query.trim().lowercase().split(Regex("\\s+")).filter(String::isNotBlank)
        mods.filter { mod ->
            val id = mod.optString("id")
            val matchesFilter = when (filter) {
                "on" -> mod.optBoolean("enabled")
                "off" -> !mod.optBoolean("enabled")
                "updates" -> matches[id]?.optBoolean("update") == true
                else -> true
            }
            if (!matchesFilter) return@filter false
            if (terms.isEmpty()) return@filter true
            val haystack = listOf(mod.modTitle(), mod.optString("author"), id, modSideLabel(mod))
                .joinToString(" ")
                .lowercase()
            terms.all { haystack.contains(it) }
        }.sortedWith(compareByDescending<JSONObject> {
            when (sort) {
                "size" -> it.optLong("size")
                "enabled" -> if (it.optBoolean("enabled")) 1L else 0L
                "updates" -> if (matches[it.optString("id")]?.optBoolean("update") == true) 1L else 0L
                "updated" -> it.optLong("changed")
                else -> 0L
            }
        }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.modTitle().ifBlank { it.optString("id") } })
    }

    val topInset = LocalLiquidTopInset.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val skin = LocalLauncherSkin.current
    val liquid = skin == "liquid"
    val btnShape = if (liquid) RoundedCornerShape(999.dp) else shape

    Column(Modifier.fillMaxSize().padding(top = topInset + 4.dp)) {
        // Sticky toolbar outside LazyVerticalGrid so search input NEVER loses focus or scrolls away
        LibraryModToolbar(
            ui = ui,
            query = query,
            change = { query = it },
            filter = filter,
            setFilter = { filter = it },
            sort = sort,
            setSort = { sort = it },
            updateLabel = when {
                checking -> "正在检查"
                pendingUpdates.isNotEmpty() -> "一键更新"
                updates.isNotEmpty() -> "更新中"
                else -> "检查更新"
            },
            canUpdate = !checking && candidates.isNotEmpty() && (updates.isEmpty() || pendingUpdates.isNotEmpty()),
            update = {
                if (pendingUpdates.isNotEmpty()) confirmUpdates = true
                else if (updates.isEmpty()) {
                    candidates.forEach { modWorkshopMatchCache.remove("$instance:${it.getString("id")}") }
                    refresh++
                }
            },
            canManage = ready && manageable.isNotEmpty(),
            manage = { pendingBulkEnabled = it },
            viewMode = viewMode,
            onToggleViewMode = { viewMode = if (viewMode == "cards") "compact" else "cards" },
            updateCount = pendingUpdates.size,
        )
        Spacer(Modifier.height(6.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = when {
                maxWidth < 520.dp -> 1
                viewMode == "compact" -> 2
                maxWidth >= 900.dp -> 3
                else -> 2
            }
            val bannerHeight = when {
                maxWidth < 520.dp -> 94.dp
                maxWidth >= 900.dp -> 104.dp
                else -> 98.dp
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (sorted.isEmpty() && (mods.isEmpty() || filter != "all" || query.isNotBlank())) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LibraryEmptyMods(ui, mods.isNotEmpty()) { query = ""; filter = "all" }
                    }
                }
                itemsIndexed(sorted, key = { index, mod -> mod.getString("id") + ":" + index }) { _, mod ->
                    val id = mod.getString("id")
                    val rawTitle = mod.optString("title").ifBlank { id }
                    val title = mod.modTitle().ifBlank { id }
                    val richTitle = remember(rawTitle) { formatTerrariaRichText(rawTitle, darkSurface = true, accentColor = colors.primary) }
                    val author = mod.libraryString("author").ifEmpty { id }
                    val version = mod.libraryString("version").let { if (it.isNotBlank() && !it.startsWith("v", true)) "v$it" else it }
                    val error = mod.libraryString("error")
                    val builtin = mod.optBoolean("builtin")
                    val enabled = mod.optBoolean("enabled")
                    val match = matches[id]
                    val hasUpdate = match?.optBoolean("update") == true
                    val workshopId = match?.optString("id").orEmpty()
                    val wsBannerUrl = match?.optString("bannerUrl").orEmpty().ifBlank { match?.optString("previewUrl").orEmpty() }
                    val wsCommentCount = match?.optLong("commentCount") ?: 0L
                    val wsPreviewCount = match?.optInt("previewCount") ?: 0
                    val iconData = icons[id].orEmpty()
                    val iconBmp = rememberDecodedIcon(iconData)
                    val sizeStr = librarySize(mod.optLong("size"))
                    val side = if (builtin) ui.t("内置") else modSideLabel(mod)

                    fun openSheet(tab: String) {
                        detailTarget = ModDetailTarget(
                            appId = 1281930,
                            workshopId = workshopId,
                            localMod = mod,
                            localIconData = iconData,
                            updateMatch = match,
                            initialTab = tab,
                        )
                    }

                    val cardBg = if (liquid) colors.surface.copy(alpha = 0.68f) else colors.surface

                    if (viewMode == "compact") {
                        // Compact density row matching launcher-adaptive-ui.html
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .alpha(if (enabled || builtin) 1f else 0.72f)
                                .background(cardBg)
                                .border(1.dp, if (enabled) colors.primary else colors.outline, shape)
                                .clickable { openSheet("overview") },
                        ) {
                            if (wsBannerUrl.isNotBlank()) {
                                StoreImage(wsBannerUrl, null, Modifier.matchParentSize().alpha(if (enabled || builtin) 0.20f else 0.10f))
                            } else if (iconBmp != null) {
                                Image(
                                    bitmap = iconBmp,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    colorFilter = if (enabled || builtin) null else ColorFilter.colorMatrix(grayMatrix),
                                    modifier = Modifier.matchParentSize().alpha(0.16f),
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .width(3.dp)
                                        .height(34.dp)
                                        .background(if (enabled) colors.primary else colors.outline, shape),
                                )
                                Box(
                                    Modifier
                                        .size(36.dp)
                                        .clip(shape)
                                        .background(Color(0x880A0E1C))
                                        .border(1.dp, if (enabled) colors.primary else colors.outline, shape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (iconBmp != null) {
                                        Image(
                                            bitmap = iconBmp,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            colorFilter = if (enabled || builtin) null else ColorFilter.colorMatrix(grayMatrix),
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Icon(painterResource(R.drawable.launcher_mod), null, Modifier.size(20.dp), tint = colors.primary)
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                        if (hasUpdate) {
                                            Text(
                                                "↑ ${match!!.optString("version")}",
                                                Modifier.background(colors.primary, shape).padding(horizontal = 5.dp, vertical = 1.dp),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.onPrimary,
                                            )
                                        }
                                    }
                                    Text(
                                        listOf(author, version, side).filter(String::isNotBlank).joinToString(" · "),
                                        fontSize = 11.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (!builtin && error.isEmpty()) {
                                    Box(
                                        Modifier
                                            .clip(btnShape)
                                            .background(colors.surfaceVariant.copy(alpha = 0.55f))
                                            .border(1.dp, colors.outline, btnShape)
                                            .clickable { openSheet("config") }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) { Text("⚙", fontSize = 12.sp) }
                                    CompactModToggle(checked = enabled, enabled = ready) { enable(listOf(id), !enabled) }
                                }
                            }
                        }
                    } else {
                        // Rich Visual Banner Manage Card (consistent with Mods Store banner + quick controls)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .alpha(if (enabled || builtin) 1f else 0.78f)
                                .background(cardBg)
                                .border(1.dp, if (enabled) colors.primary else colors.outline, shape)
                                .clickable { openSheet("overview") },
                        ) {
                            // Full-width Visual Banner Header (Workshop screenshot/banner art or mod icon backdrop)
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(bannerHeight)
                                    .background(Color(0xFF0A0E1C)),
                            ) {
                                if (wsBannerUrl.isNotBlank()) {
                                    StoreImage(
                                        wsBannerUrl,
                                        null,
                                        Modifier.matchParentSize().alpha(if (enabled || builtin) 1f else 0.55f),
                                    ) {
                                        if (iconBmp != null) {
                                            Image(
                                                bitmap = iconBmp,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                colorFilter = if (enabled || builtin) null else ColorFilter.colorMatrix(grayMatrix),
                                                modifier = Modifier.matchParentSize().alpha(if (enabled || builtin) 0.72f else 0.35f),
                                            )
                                        }
                                    }
                                } else if (iconBmp != null) {
                                    Image(
                                        bitmap = iconBmp,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        colorFilter = if (enabled || builtin) null else ColorFilter.colorMatrix(grayMatrix),
                                        modifier = Modifier.matchParentSize().alpha(if (enabled || builtin) 0.72f else 0.35f),
                                    )
                                }
                                Box(
                                    Modifier
                                        .matchParentSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(
                                                    Color(0x22080C18),
                                                    Color(0xE0080C18),
                                                ),
                                            ),
                                        )
                                        .padding(8.dp),
                                ) {
                                    // Top Row: Side + Version/Size pills (banner art stays unobstructed on the right)
                                    Row(
                                        Modifier.align(Alignment.TopStart).fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            side,
                                            Modifier
                                                .background(Color(0xBD080C18), shape)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color(0xFFF1F5F9),
                                            maxLines = 1,
                                        )
                                        val verSize = listOf(version, sizeStr).filter(String::isNotBlank).joinToString(" · ")
                                        if (verSize.isNotBlank()) {
                                            Text(
                                                verSize,
                                                Modifier
                                                    .background(Color(0xBD080C18), shape)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = Color(0xFFE2E8F0),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }

                                    // Bottom Row: 34dp Icon + live status dot + Title + Author
                                    Row(
                                        Modifier.align(Alignment.BottomStart).fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(Modifier.size(34.dp)) {
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .clip(shape)
                                                    .background(Color(0xFF131B37))
                                                    .border(1.5.dp, if (enabled) colors.primary else Color.White.copy(alpha = 0.35f), shape),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (iconBmp != null) {
                                                    Image(
                                                        bitmap = iconBmp,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        colorFilter = if (enabled || builtin) null else ColorFilter.colorMatrix(grayMatrix),
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                } else if (wsBannerUrl.isNotBlank()) {
                                                    StoreImage(match?.optString("previewUrl").orEmpty().ifBlank { wsBannerUrl }, null, Modifier.fillMaxSize())
                                                } else {
                                                    Icon(painterResource(R.drawable.launcher_mod), null, Modifier.size(18.dp), tint = colors.primary)
                                                }
                                            }
                                            Box(
                                                Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .offset(x = 2.dp, y = 2.dp)
                                                    .size(9.dp)
                                                    .clip(CircleShape)
                                                    .background(if (enabled || builtin) Color(0xFF4ADE80) else Color(0xFF64748B))
                                                    .border(1.5.dp, Color.Black, CircleShape),
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                richTitle,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                author,
                                                fontSize = 10.sp,
                                                color = Color.White.copy(alpha = 0.80f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }

                            if (error.isNotBlank()) {
                                Text(
                                    ui.t(error),
                                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 11.sp,
                                    color = colors.error,
                                )
                            }

                            HorizontalDivider(color = colors.outline.copy(alpha = 0.55f))

                            // Sleek bottom quick-dock matching mockup (NO Delete button on card)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (!builtin && error.isEmpty()) {
                                        Text(
                                            "⚙ ${ui.t("配置")}",
                                            Modifier
                                                .clip(btnShape)
                                                .background(if (liquid) Color.White.copy(alpha = 0.08f) else colors.surfaceVariant.copy(alpha = 0.45f))
                                                .border(1.dp, colors.outline, btnShape)
                                                .clickable { openSheet("config") }
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.onSurface,
                                        )
                                    }
                                    val detailPillLabel = when {
                                        workshopId.isNotBlank() && wsCommentCount > 0L ->
                                            "${if (wsPreviewCount > 1) "$wsPreviewCount ${ui.t("图")}" else ui.t("详情")} · 💬 ${formatCompactCount(wsCommentCount)}"
                                        workshopId.isNotBlank() -> "${ui.t("详情")} · 💬"
                                        else -> ui.t("详情")
                                    }
                                    Text(
                                        detailPillLabel,
                                        Modifier
                                            .clip(btnShape)
                                            .background(if (liquid) Color.White.copy(alpha = 0.08f) else colors.surfaceVariant.copy(alpha = 0.45f))
                                            .border(1.dp, colors.outline, btnShape)
                                            .clickable { openSheet("overview") }
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (hasUpdate) {
                                        Text(
                                            "↑ ${match.optString("version")}",
                                            Modifier
                                                .clip(btnShape)
                                                .background(colors.primary)
                                                .clickable {
                                                    val upd = match.updateTarget(id, title)
                                                    queue.enqueue("workshop.download", upd, title, "tModLoader 创意工坊")
                                                    ui.notify("${ui.t("已加入更新队列")}：$title")
                                                }
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.onPrimary,
                                        )
                                    }
                                    if (!builtin && error.isEmpty()) {
                                        CompactModToggle(checked = enabled, enabled = ready) { enable(listOf(id), !enabled) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Shared Adaptive Mod Detail Sheet (Overview, Comments, Change Notes, Config & safe 2-tap Delete)
    detailTarget?.let { activeTarget ->
        val freshLocal = mods.find { it.optString("id") == activeTarget.localMod?.optString("id") } ?: activeTarget.localMod
        ModDetailSheet(
            ui = ui,
            target = activeTarget.copy(localMod = freshLocal, updateMatch = matches[freshLocal?.optString("id")]),
            onToggleEnabled = { modId, next -> enable(listOf(modId), next) },
            onDeleted = { detailTarget = null },
            onClose = { detailTarget = null },
        )
    }

    if (confirmUpdates && pendingUpdates.isNotEmpty()) {
        LauncherAlertDialog(onDismissRequest = { confirmUpdates = false },
            title = { Text(ui.t("更新全部模组？")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(ui.t("将下载并安装以下 {count} 个模组的兼容更新。").replace("{count}", pendingUpdates.size.toString()))
                pendingUpdates.forEach { (title, target) -> Text("$title · ${target.getString("expectedVersion")}") }
            } },
            confirmButton = { Button(onClick = {
                if (confirmUpdates && instance == ui.state.optString("activeInstance")) {
                    confirmUpdates = false
                    queue.enqueueModUpdates(pendingUpdates)
                }
            }) { Text(ui.t("确认更新")) } },
            dismissButton = { TextButton(onClick = { confirmUpdates = false }) { Text(ui.t("取消")) } })
    }
    pendingBulkEnabled?.let { enabled ->
        LauncherAlertDialog(onDismissRequest = { pendingBulkEnabled = null },
            title = { Text(ui.t(if (enabled) "全部启用？" else "全部停用？")) },
            text = { Text(ui.t("作用于全部可管理模组。停用时会联动停用依赖项，下次启动生效。")) },
            confirmButton = {
                Button(enabled = ready && manageable.isNotEmpty(), onClick = {
                    pendingBulkEnabled = null
                    enable(manageable.map { it.getString("id") }, enabled)
                }) { Text(ui.t(if (enabled) "全部启用" else "全部停用")) }
            },
            dismissButton = { TextButton(onClick = { pendingBulkEnabled = null }) { Text(ui.t("取消")) } })
    }
    required?.let { missing ->
        LauncherAlertDialog(onDismissRequest = { required = null }, title = { Text(ui.t("缺少必需模组")) },
            text = { Column {
                Text(ui.t("下载以下依赖后，再次启用模组。"))
                missing.keys().forEach { name -> LibraryDependency(ui, params("name" to name, "title" to name,
                    "requiredVersion" to missing.optString(name), "status" to "missing")) }
            } }, confirmButton = { TextButton(onClick = { required = null }) { Text(ui.t("关闭")) } })
    }
}

@Composable
private fun LibraryDependency(ui: LauncherUi, dependency: JSONObject) {
    val name = dependency.getString("name")
    val title = stripTerrariaAndBbCode(dependency.optString("title", name)).ifBlank { name }
    val required = dependency.libraryString("requiredVersion")
    val status = dependency.optString("status")
    val installed = dependency.libraryString("installedVersion")
    val statusLabel = when (status) {
        "missing" -> "缺失"
        "outdated" -> "版本不足"
        "enabled" -> "已启用"
        else -> "未启用"
    }
    Text(listOf(title, ui.t(if (dependency.optBoolean("optional")) "可选" else "必需"), ui.t(statusLabel),
        if (required.isEmpty()) "" else ui.t("至少 {version}").replace("{version}", required),
        if (installed.isEmpty()) "" else ui.t("已安装 {version}").replace("{version}", installed)).filter(String::isNotBlank).joinToString(" · "))
    if (status == "missing" || status == "outdated") {
        val target = params("appId" to 1281930, "expectedMod" to name)
        if (required.isNotEmpty()) target.put("minimumVersion", required)
        StoreWorkshopDownload(ui, target, title)
    }
}
