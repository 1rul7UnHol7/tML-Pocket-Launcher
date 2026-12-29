package app.com.tmlpocket.feature.launcher.ui

import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.feature.mods.TmodReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class ModLoadSnapshot(
    val active: Boolean = false,
    val reload: Boolean = false,
    val error: Boolean = false,
    val stage: Int = 0,
    val stageCount: Int = 5,
    val stageFill: Float = 0f,
    val stageLabel: String = "",
    val modId: String = "",
    val modName: String = "",
    val modVersion: String = "",
    val index: Int = 0,
    val total: Int = 0,
    val sub: String = "",
    val cancelling: Boolean = false,
    val percent: Int = -1,
) {
    val isShaderStage: Boolean
        get() = stage >= 5
    fun displayTitle(): String {
        if (cancelling) return stageLabel.ifBlank { "Cancelling..." }
        val name = modName.ifBlank { modId }
        return when {
            name.isNotBlank() && modVersion.isNotBlank() -> "$name v$modVersion"
            name.isNotBlank() -> name
            stageLabel.isNotBlank() -> stageLabel
            else -> "Loading Mods..."
        }
    }

    fun readableDetail(): String {
        val label = stageLabel.ifBlank { "Loading Mods" }
        val mod = displayTitle()
        val count = if (index > 0 && total > 0) " ($index/$total)" else ""
        return if (mod.isNotBlank() && mod != label) "$label: $mod$count" else "$label$count"
    }

    fun toBundle(): Bundle = Bundle().apply {
        putBoolean("mod_has", true)
        putBoolean("mod_active", active)
        putBoolean("mod_reload", reload)
        putBoolean("mod_error", error)
        putInt("mod_stage", stage)
        putInt("mod_stageCount", stageCount)
        putFloat("mod_stageFill", stageFill)
        putString("mod_stageLabel", stageLabel)
        putString("mod_id", modId)
        putString("mod_name", modName)
        putString("mod_ver", modVersion)
        putInt("mod_index", index)
        putInt("mod_total", total)
        putString("mod_sub", sub)
        putBoolean("mod_cancelling", cancelling)
        putString("detail", readableDetail())
        if (percent in 0..100) putInt("progress", percent)
    }

    companion object {
        internal fun resolveStageAndCount(rawStage: Int, rawStageCount: Int?): Pair<Int, Int> {
            val stage = rawStage.coerceIn(0, STAGE_LABELS.lastIndex)
            val minCount = maxOf(5, stage + 1)
            val count = (rawStageCount ?: minCount).coerceIn(minCount, STAGE_LABELS.size)
            return stage to count
        }

        fun fromJson(raw: String, progressPercent: Int): ModLoadSnapshot? = runCatching {
            val json = JSONObject(raw)
            val rawStageCount = if (json.has("stageCount")) json.optInt("stageCount", 5) else null
            val (stage, stageCount) = resolveStageAndCount(json.optInt("stage", 0), rawStageCount)
            ModLoadSnapshot(
                active = json.optBoolean("active", false),
                reload = json.optBoolean("reload", false),
                error = json.optBoolean("error", false),
                stage = stage,
                stageCount = stageCount,
                stageFill = json.optDouble("stageFill", 0.0).toFloat().coerceIn(0f, 1f),
                stageLabel = json.optString("stageLabel", ""),
                modId = json.optString("modId", ""),
                modName = json.optString("modName", ""),
                modVersion = json.optString("modVersion", ""),
                index = json.optInt("index", 0).coerceAtLeast(0),
                total = json.optInt("total", 0).coerceAtLeast(0),
                sub = json.optString("sub", ""),
                cancelling = json.optBoolean("cancelling", false),
                percent = progressPercent,
            )
        }.getOrNull()

        fun fromBundle(bundle: Bundle?): ModLoadSnapshot? {
            if (bundle == null || !bundle.getBoolean("mod_has", false)) return null
            val rawStageCount = if (bundle.containsKey("mod_stageCount")) bundle.getInt("mod_stageCount", 5) else null
            val (stage, stageCount) = resolveStageAndCount(bundle.getInt("mod_stage", 0), rawStageCount)
            return ModLoadSnapshot(
                active = bundle.getBoolean("mod_active", false),
                reload = bundle.getBoolean("mod_reload", false),
                error = bundle.getBoolean("mod_error", false),
                stage = stage,
                stageCount = stageCount,
                stageFill = bundle.getFloat("mod_stageFill", 0f).coerceIn(0f, 1f),
                stageLabel = bundle.getString("mod_stageLabel", ""),
                modId = bundle.getString("mod_id", ""),
                modName = bundle.getString("mod_name", ""),
                modVersion = bundle.getString("mod_ver", ""),
                index = bundle.getInt("mod_index", 0).coerceAtLeast(0),
                total = bundle.getInt("mod_total", 0).coerceAtLeast(0),
                sub = bundle.getString("mod_sub", ""),
                cancelling = bundle.getBoolean("mod_cancelling", false),
                percent = bundle.getInt("progress", -1),
            )
        }
    }
}

internal data class LoadingUiConfig(
    val orbitStyle: String = "classic",   // "classic" | "ophanim2" | "ophanim3" | "off"
    val orbitSpeed: String = "normal",    // "slow" | "normal" | "fast"
    val orbitIcons: Int = 8,              // 4..12
    val orbitScale: Float = 1f,           // 0.75..1.35
    val artworkScale: Float = 1f,         // 0.50..1.60
    val showAnimation: Boolean = true,
    val ringGlow: Boolean = true,
    val showStages: Boolean = true,
    val showTimer: Boolean = true,
    val musicVolume: Float = 0.75f,
    val barColorHex: String = "",
    val barColorEndHex: String = "",
) {
    val speedMultiplier: Float
        get() = when (orbitSpeed) {
            "slow" -> 0.58f
            "fast" -> 1.55f
            else -> 1f
        }

    val customBarStart: Color?
        get() = parseHexColorOrNull(barColorHex)

    val customBarEnd: Color?
        get() = parseHexColorOrNull(barColorEndHex) ?: customBarStart?.let { lerp(it, Color.White, 0.30f) }

    companion object {
        fun parseHexColorOrNull(raw: String): Color? {
            if (!Regex("^#[0-9a-fA-F]{6}$").matches(raw)) return null
            val rgb = raw.substring(1).toIntOrNull(16) ?: return null
            return Color(0xFF000000.toInt() or rgb)
        }

        fun fromPreferences(prefs: JSONObject): LoadingUiConfig = LoadingUiConfig(
            orbitStyle = prefs.optString("loadingOrbitStyle", "classic").takeIf {
                it in listOf("classic", "ophanim2", "ophanim3", "off")
            } ?: "classic",
            orbitSpeed = prefs.optString("loadingOrbitSpeed", "normal").takeIf {
                it in listOf("slow", "normal", "fast")
            } ?: "normal",
            orbitIcons = prefs.optInt("loadingOrbitIcons", 8).coerceIn(4, 12),
            orbitScale = (prefs.optInt("loadingOrbitScale", 100).coerceIn(75, 135) / 100f),
            artworkScale = (prefs.optInt("loadingArtworkScale", 100).coerceIn(50, 160) / 100f),
            showAnimation = prefs.optBoolean("loadingAnimationEnabled", true),
            ringGlow = prefs.optBoolean("loadingRingGlow", true),
            showStages = prefs.optBoolean("loadingShowStages", true),
            showTimer = prefs.optBoolean("loadingShowTimer", true),
            musicVolume = (prefs.optInt("loadingMusicVolume", 75).coerceIn(0, 100) / 100f),
            barColorHex = prefs.optString("loadingBarColor", ""),
            barColorEndHex = prefs.optString("loadingBarColorEnd", ""),
        )
    }
}

internal data class OrbitModItem(
    val id: String,
    val bitmap: ImageBitmap?,
    val state: OrbitItemState,
)

internal enum class OrbitItemState { DONE, ACTIVE, QUEUED }

internal data class ModIconIndex(
    val enabledOrder: List<String> = emptyList(),
    val icons: Map<String, ImageBitmap?> = emptyMap(),
)

/** Reads enabled mod order and small 64px bitmaps from .tmod archives asynchronously on IO. */
internal object ModLoadIconLoader {
    private const val MAX_ORBIT_ICONS = 8
    private const val MAX_DECODED_ICONS = 40

    fun resolveModsDir(context: android.content.Context, explicitPath: String): String {
        if (explicitPath.isNotBlank() && File(explicitPath).isDirectory) return explicitPath
        return runCatching {
            File(app.com.tmlpocket.feature.installation.platform.GameStorage(context).userData(), "Mods").absolutePath
        }.getOrDefault("")
    }

    private fun collectTmodFiles(modsDir: File): List<File> {
        val out = ArrayList<File>()
        modsDir.listFiles().orEmpty()
            .filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
            .sortedBy { it.name }
            .forEach(out::add)
        // Also scan Workshop mod folder next to Mods/ if present
        val workshopRoot = File(modsDir.parentFile, "workshop/content/1281930")
        if (workshopRoot.isDirectory) {
            workshopRoot.walkTopDown().maxDepth(3)
                .filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
                .forEach(out::add)
        }
        return out
    }

    suspend fun load(modsDirPath: String): ModIconIndex = withContext(Dispatchers.IO) {
        if (modsDirPath.isBlank()) return@withContext ModIconIndex()
        val dir = File(modsDirPath)
        if (!dir.isDirectory) return@withContext ModIconIndex()

        val enabledIds = readEnabledIds(File(dir, "enabled.json"))
        val tmodFiles = collectTmodFiles(dir)
        val byLowerName = tmodFiles.associateBy { it.nameWithoutExtension.lowercase() }

        val orderedIds = if (enabledIds.isNotEmpty()) {
            enabledIds.distinct()
        } else {
            tmodFiles.map { it.nameWithoutExtension }.distinct().sorted()
        }

        val icons = LinkedHashMap<String, ImageBitmap?>()
        val pending = orderedIds.take(MAX_DECODED_ICONS).toMutableSet()

        // Fast pass: direct filename match
        for (id in pending.toList()) {
            val file = byLowerName[id.lowercase()] ?: continue
            val decoded = decodeTmodIcon(file, setOf(id))
            if (decoded != null) {
                icons[decoded.first] = decoded.second
                pending.remove(id)
                pending.remove(decoded.first)
            }
        }
        // Fallback pass: match by internal .tmod header id (handles renamed / Workshop files)
        if (pending.isNotEmpty()) {
            for (file in tmodFiles) {
                if (pending.isEmpty()) break
                val decoded = decodeTmodIcon(file, pending) ?: continue
                icons[decoded.first] = decoded.second
                pending.remove(decoded.first)
            }
        }
        ModIconIndex(enabledOrder = orderedIds, icons = icons)
    }

    suspend fun loadSingle(modsDirPath: String, modId: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (modsDirPath.isBlank() || modId.isBlank()) return@withContext null
        val dir = File(modsDirPath)
        if (!dir.isDirectory) return@withContext null
        val tmodFiles = collectTmodFiles(dir)
        val direct = tmodFiles.firstOrNull { it.nameWithoutExtension.equals(modId, ignoreCase = true) }
        if (direct != null) {
            decodeTmodIcon(direct, setOf(modId))?.second?.let { return@withContext it }
        }
        for (file in tmodFiles) {
            val decoded = decodeTmodIcon(file, setOf(modId)) ?: continue
            return@withContext decoded.second
        }
        null
    }

    fun buildOrbitWindow(
        index: ModIconIndex,
        activeModId: String,
        seenOrder: List<String>,
        maxIcons: Int = MAX_ORBIT_ICONS,
    ): List<OrbitModItem> {
        val cap = maxIcons.coerceIn(4, 12)
        val combined = LinkedHashSet<String>()
        index.enabledOrder.forEach { combined.add(it) }
        seenOrder.forEach { if (it.isNotBlank() && !it.equals("ModLoader", ignoreCase = true)) combined.add(it) }
        if (activeModId.isNotBlank() && !activeModId.equals("ModLoader", ignoreCase = true)) {
            combined.add(activeModId)
        }
        val list = combined.toList()
        if (list.isEmpty()) return emptyList()

        val activePos = list.indexOfFirst { it.equals(activeModId, ignoreCase = true) }
        val windowIds = if (list.size <= cap) {
            list
        } else {
            val pivot = if (activePos >= 0) activePos else 0
            val start = (pivot - (cap / 2)).coerceIn(0, list.size - cap)
            list.subList(start, start + cap)
        }

        return windowIds.map { id ->
            val pos = list.indexOf(id)
            val state = when {
                activePos >= 0 && pos == activePos -> OrbitItemState.ACTIVE
                activePos >= 0 && pos < activePos -> OrbitItemState.DONE
                else -> OrbitItemState.QUEUED
            }
            val bmp = index.icons.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value
            OrbitModItem(id = id, bitmap = bmp, state = state)
        }
    }

    private fun readEnabledIds(file: File): List<String> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).trim()
                    if (id.isNotEmpty()) add(id)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeTmodIcon(file: File, requested: Set<String>): Pair<String, ImageBitmap>? = runCatching {
        val (id, dataUri) = TmodReader.readIcon(file, requested) ?: return null
        val comma = dataUri.indexOf(',')
        if (comma < 0) return null
        val raw = Base64.decode(dataUri.substring(comma + 1), Base64.DEFAULT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / 80).coerceAtLeast(1))
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)?.asImageBitmap() ?: return null
        id to bmp
    }.getOrNull()
}

@Composable
internal fun rememberModIconIndex(modsDirPath: String, activeModId: String): ModIconIndex {
    val context = androidx.compose.ui.platform.LocalContext.current
    val resolvedDir = remember(modsDirPath) { ModLoadIconLoader.resolveModsDir(context, modsDirPath) }
    var index by remember(resolvedDir) { mutableStateOf(ModIconIndex()) }
    LaunchedEffect(resolvedDir) {
        index = ModLoadIconLoader.load(resolvedDir)
    }
    LaunchedEffect(resolvedDir, activeModId) {
        if (activeModId.isNotBlank() &&
            !activeModId.equals("ModLoader", ignoreCase = true) &&
            index.icons.keys.none { it.equals(activeModId, ignoreCase = true) }
        ) {
            val bmp = ModLoadIconLoader.loadSingle(resolvedDir, activeModId)
            if (bmp != null) {
                index = index.copy(icons = index.icons + (activeModId to bmp))
            }
        }
    }
    return index
}

internal val STAGE_LABELS = listOf("Find", "Load", "Setup", "Content", "Recipes", "Shaders")

private fun modAccentColor(id: String): Color {
    val palette = listOf(
        Color(0xFFEF4444),
        Color(0xFFF97316),
        Color(0xFFA855F7),
        Color(0xFF06B6D4),
        Color(0xFF3B82F6),
        Color(0xFFEC4899),
        Color(0xFFEAB308),
        Color(0xFF22C55E),
    )
    return palette[abs(id.lowercase().hashCode()) % palette.size]
}

private data class Vec3(val x: Float, val y: Float, val z: Float)
private data class Proj2(val sx: Float, val sy: Float, val scale: Float, val z: Float)

private fun rot3D(x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float): Vec3 {
    var c = cos(rx); var s = sin(rx)
    val y1 = y * c - z * s; val z1 = y * s + z * c
    c = cos(ry); s = sin(ry)
    val x2 = x * c + z1 * s; val z2 = -x * s + z1 * c
    c = cos(rz); s = sin(rz)
    val x3 = x2 * c - y1 * s; val y3 = x2 * s + y1 * c
    return Vec3(x3, y3, z2)
}

private fun project3D(p: Vec3, cx: Float, cy: Float, focal: Float): Proj2 {
    val sc = focal / (focal - p.z).coerceAtLeast(40f)
    return Proj2(cx + p.x * sc, cy + p.y * sc, sc, p.z)
}

private data class GimbalRingSpec(
    val radiusPx: Float,
    val rx: Float,
    val ry: Float,
    val rz: Float,
    val spin: Float,
    val bandColor: Color,
    val nodeColor: Color,
)

private fun DrawScope.drawGimbalRingHalf(ring: GimbalRingSpec, cx: Float, cy: Float, focal: Float, drawBack: Boolean) {
    val segs = 64
    val pts = Array(segs + 1) { i ->
        val a = (i.toFloat() / segs) * (2f * PI.toFloat()) + ring.spin
        project3D(rot3D(cos(a) * ring.radiusPx, sin(a) * ring.radiusPx, 0f, ring.rx, ring.ry, ring.rz), cx, cy, focal)
    }
    val d = density
    for (i in 0 until segs) {
        val p0 = pts[i]
        val p1 = pts[i + 1]
        val midZ = (p0.z + p1.z) * 0.5f
        if ((midZ < 0f) != drawBack) continue
        val dn = ((midZ / ring.radiusPx) + 1f).coerceIn(0f, 2f) * 0.5f
        val strokeW = (0.85f + dn * dn * 2.5f) * d
        val alpha = (0.14f + dn * dn * 0.70f).coerceIn(0f, 1f)
        drawLine(
            color = ring.bandColor.copy(alpha = alpha),
            start = Offset(p0.sx, p0.sy),
            end = Offset(p1.sx, p1.sy),
            strokeWidth = strokeW,
            cap = StrokeCap.Round,
        )
        if (!drawBack && dn > 0.62f) {
            drawLine(
                color = Color.White.copy(alpha = ((dn - 0.62f) * 0.85f).coerceIn(0f, 0.7f)),
                start = Offset(p0.sx, p0.sy),
                end = Offset(p1.sx, p1.sy),
                strokeWidth = 0.85f * d,
                cap = StrokeCap.Round,
            )
        }
    }
    // Glowing celestial rim nodes ("eyes") along the Ophanim wheel
    val nodes = 12
    for (n in 0 until nodes) {
        val a = (n.toFloat() / nodes) * (2f * PI.toFloat()) + ring.spin
        val pr = project3D(rot3D(cos(a) * ring.radiusPx, sin(a) * ring.radiusPx, 0f, ring.rx, ring.ry, ring.rz), cx, cy, focal)
        if ((pr.z < 0f) != drawBack) continue
        val dn = ((pr.z / ring.radiusPx) + 1f).coerceIn(0f, 2f) * 0.5f
        drawCircle(
            color = ring.nodeColor.copy(alpha = (0.18f + dn * 0.78f).coerceIn(0f, 1f)),
            radius = (1.0f + dn * 1.4f) * d,
            center = Offset(pr.sx, pr.sy),
        )
    }
}

@Composable
internal fun AdaptiveOrbitStage(
    aspectRatio: Float,
    hasCustomArtwork: Boolean,
    orbitActive: Boolean,
    orbitItems: List<OrbitModItem>,
    motion: Boolean,
    liquid: Boolean,
    accentColor: Color,
    config: LoadingUiConfig = LoadingUiConfig(),
    centerContent: @Composable BoxScope.() -> Unit,
) {
    if (config.orbitStyle == "ophanim2" || config.orbitStyle == "ophanim3") {
        OphanimOrbitStage(
            aspectRatio = aspectRatio,
            hasCustomArtwork = hasCustomArtwork,
            orbitActive = orbitActive,
            orbitItems = orbitItems,
            motion = motion,
            liquid = liquid,
            accentColor = accentColor,
            ringCount = if (config.orbitStyle == "ophanim3") 3 else 2,
            config = config,
            centerContent = centerContent,
        )
        return
    }

    val showOrbit = config.orbitStyle != "off" && orbitActive && orbitItems.isNotEmpty()
    if (!config.showAnimation && !showOrbit) return

    val ratio = aspectRatio.coerceIn(0.55f, 2.2f)
    val scale = config.orbitScale
    val artScale = config.artworkScale
    // Built-in mascot floats large & unboxed like Stable; custom GIF/MP4 scales adaptively by aspect ratio & user size.
    val (artW, artH) = if (!config.showAnimation) {
        64.dp to 64.dp
    } else {
        val (baseW, baseH) = if (!hasCustomArtwork) {
            126f to 112f
        } else when {
            ratio > 1.25f -> (92f * ratio).coerceIn(116f, 168f) to 92f
            ratio < 0.85f -> (106f * ratio).coerceIn(66f, 88f) to 106f
            else -> 108f to 108f
        }
        (baseW * artScale).coerceIn(48f, 230f).dp to (baseH * artScale).coerceIn(48f, 175f).dp
    }
    val rx = (artW / 2 + 30.dp) * scale
    val ry = (artH / 2 + 24.dp) * scale
    val stageW = if (config.orbitStyle == "off") (artW + 24.dp) else (rx + 18.dp) * 2
    val stageH = if (config.orbitStyle == "off") (artH + 20.dp) else (ry + 18.dp) * 2

    val orbitAlpha by animateFloatAsState(
        targetValue = if (showOrbit) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "orbitAlpha",
    )

    val durationMs = (18000f / config.speedMultiplier).roundToInt().coerceIn(5000, 36000)
    val angleRad: Float = if (motion && showOrbit) {
        val infinite = rememberInfiniteTransition(label = "orbitLoop")
        val deg by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = durationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbitAngle",
        )
        (deg * PI / 180.0).toFloat()
    } else {
        0f
    }

    Box(
        modifier = Modifier.size(width = stageW, height = stageH),
        contentAlignment = Alignment.Center,
    ) {
        if (config.ringGlow && orbitAlpha > 0.01f) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(orbitAlpha)
            ) {
                val rxPx = rx.toPx()
                val ryPx = ry.toPx()
                val left = (size.width / 2f) - rxPx
                val top = (size.height / 2f) - ryPx
                drawOval(
                    color = Color.White.copy(alpha = 0.22f),
                    topLeft = Offset(left, top),
                    size = Size(rxPx * 2f, ryPx * 2f),
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f),
                    ),
                )
            }
        }

        // Center artwork: unboxed & unclipped for transparent mascot; rounded corners for custom media.
        if (config.showAnimation) {
            val centerModifier = if (hasCustomArtwork) {
                Modifier
                    .size(width = artW, height = artH)
                    .clip(RoundedCornerShape(14.dp))
            } else {
                Modifier.size(width = artW, height = artH)
            }
            Box(
                modifier = centerModifier,
                contentAlignment = Alignment.Center,
                content = centerContent,
            )
        }

        if (orbitAlpha > 0.01f && orbitItems.isNotEmpty()) {
            val count = orbitItems.size
            orbitItems.forEachIndexed { idx, item ->
                val theta = angleRad + (idx.toFloat() / count.toFloat()) * (2f * PI.toFloat()) - (PI.toFloat() / 2f)
                val itemAccent = modAccentColor(item.id)
                val iconScale by animateFloatAsState(
                    targetValue = when (item.state) {
                        OrbitItemState.ACTIVE -> 1.24f
                        OrbitItemState.DONE -> 1.0f
                        OrbitItemState.QUEUED -> 0.90f
                    },
                    animationSpec = tween(220),
                    label = "iconScale",
                )
                val itemAlpha = when (item.state) {
                    OrbitItemState.ACTIVE -> 1f
                    OrbitItemState.DONE -> 0.90f
                    OrbitItemState.QUEUED -> 0.40f
                } * orbitAlpha
                val borderColor = when (item.state) {
                    OrbitItemState.ACTIVE -> Color(0xFFFDE047)
                    OrbitItemState.DONE -> Color(0xFF34D399)
                    OrbitItemState.QUEUED -> Color.White.copy(alpha = 0.22f)
                }
                val borderWidth = if (item.state == OrbitItemState.ACTIVE) 2.dp else 1.dp
                val tileBg = if (item.bitmap != null) Color(0xCC121828) else itemAccent.copy(alpha = 0.85f)

                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (cos(theta) * rx.toPx()).roundToInt(),
                                y = (sin(theta) * ry.toPx()).roundToInt(),
                            )
                        }
                        .scale(iconScale)
                        .alpha(itemAlpha)
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(tileBg)
                        .border(borderWidth, borderColor, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    OrbitModTileInner(item)
                }
            }
        }
    }
}

@Composable
private fun OrbitModTileInner(item: OrbitModItem) {
    if (item.bitmap != null) {
        Image(
            bitmap = item.bitmap,
            contentDescription = item.id,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        val initials = item.id.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "M" }
        Text(
            text = initials,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun OphanimOrbitStage(
    aspectRatio: Float,
    hasCustomArtwork: Boolean,
    orbitActive: Boolean,
    orbitItems: List<OrbitModItem>,
    motion: Boolean,
    liquid: Boolean,
    accentColor: Color,
    ringCount: Int,
    config: LoadingUiConfig,
    centerContent: @Composable BoxScope.() -> Unit,
) {
    if (!config.showAnimation && (!orbitActive || orbitItems.isEmpty())) return

    val ratio = aspectRatio.coerceIn(0.55f, 2.2f)
    val artScale = config.artworkScale
    val (artW, artH) = if (!config.showAnimation) {
        64.dp to 64.dp
    } else {
        val (baseW, baseH) = if (!hasCustomArtwork) {
            118f to 104f
        } else when {
            ratio > 1.25f -> (86f * ratio).coerceIn(112f, 158f) to 86f
            ratio < 0.85f -> (98f * ratio).coerceIn(62f, 84f) to 98f
            else -> 102f to 102f
        }
        (baseW * artScale).coerceIn(48f, 220f).dp to (baseH * artScale).coerceIn(48f, 168f).dp
    }
    val baseRadiusDp = (maxOf(artW.value, artH.value) * 0.78f + 16f) * config.orbitScale
    val stageW = (baseRadiusDp * 2.55f).coerceIn(180f, 400f).dp
    val stageH = (baseRadiusDp * 1.65f).coerceIn(120f, 230f).dp

    val orbitAlpha by animateFloatAsState(
        targetValue = if (orbitActive && orbitItems.isNotEmpty()) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "ophanimAlpha",
    )

    var timeSec by remember { mutableFloatStateOf(0.8f) }
    LaunchedEffect(motion, orbitActive, config.speedMultiplier) {
        if (!motion || !orbitActive) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNs != 0L) {
                    val dt = ((now - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    timeSec += dt * config.speedMultiplier
                }
                lastNs = now
            }
        }
    }

    val density = LocalDensity.current
    val baseRadiusPx = with(density) { baseRadiusDp.dp.toPx() }
    val focalPx = with(density) { 310.dp.toPx() }
    val camDist = 12f * density.density

    val t = timeSec
    val rings = buildList {
        add(
            GimbalRingSpec(
                radiusPx = baseRadiusPx * 1.05f,
                rx = 1.12f + sin(t * 0.42f) * 0.30f,
                ry = 0.35f + cos(t * 0.35f) * 0.38f,
                rz = 0.42f + sin(t * 0.28f) * 0.22f,
                spin = t * 0.85f,
                bandColor = if (liquid) Color(0xFF93C5FD) else accentColor,
                nodeColor = Color(0xFFFDE047),
            )
        )
        add(
            GimbalRingSpec(
                radiusPx = baseRadiusPx * 0.90f,
                rx = 1.08f + cos(t * 0.46f) * 0.34f,
                ry = -0.45f - sin(t * 0.38f) * 0.36f,
                rz = -0.52f + cos(t * 0.30f) * 0.24f,
                spin = -t * 0.78f + 1.1f,
                bandColor = if (liquid) Color(0xFFFFA8DC) else Color(0xFFA9C6FF),
                nodeColor = Color(0xFFA78BFA),
            )
        )
        if (ringCount >= 3) {
            add(
                GimbalRingSpec(
                    radiusPx = baseRadiusPx * 0.76f,
                    rx = 0.65f + sin(t * 0.52f) * 0.42f,
                    ry = t * 0.32f,
                    rz = 0.18f + cos(t * 0.36f) * 0.25f,
                    spin = t * 0.95f + 2.3f,
                    bandColor = Color(0xFFFDE047),
                    nodeColor = Color.White,
                )
            )
        }
    }

    Box(
        modifier = Modifier.size(width = stageW, height = stageH),
        contentAlignment = Alignment.Center,
    ) {
        // BACK 3D RING ARCS (z < 0, behind mascot)
        if (config.ringGlow && orbitAlpha > 0.01f) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1f)
                    .alpha(orbitAlpha)
            ) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                rings.forEach { drawGimbalRingHalf(it, cx, cy, focalPx, drawBack = true) }
            }
        }

        // CENTER HERO ARTWORK (z == 0, unboxed mascot or adaptive rounded GIF/MP4)
        if (config.showAnimation) {
            val centerModifier = if (hasCustomArtwork) {
                Modifier
                    .zIndex(10f)
                    .size(width = artW, height = artH)
                    .clip(RoundedCornerShape(14.dp))
            } else {
                Modifier
                    .zIndex(10f)
                    .size(width = artW, height = artH)
            }
            Box(
                modifier = centerModifier,
                contentAlignment = Alignment.Center,
                content = centerContent,
            )
        }

        // FRONT 3D RING ARCS (z >= 0, sweeping in front of mascot)
        if (config.ringGlow && orbitAlpha > 0.01f) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(15f)
                    .alpha(orbitAlpha)
            ) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                rings.forEach { drawGimbalRingHalf(it, cx, cy, focalPx, drawBack = false) }
            }
        }

        // 3D FORESHORTENED MOD ICONS (split behind zIndex 2..8 vs in front zIndex 20..30!)
        if (orbitAlpha > 0.01f && orbitItems.isNotEmpty()) {
            val total = orbitItems.size
            orbitItems.forEachIndexed { idx, item ->
                val ring = rings[idx % rings.size]
                val slot = idx / rings.size
                val perRing = (total + rings.size - 1) / rings.size
                val a = ring.spin + (slot.toFloat() / perRing.coerceAtLeast(1)) * (2f * PI.toFloat())
                val p3 = rot3D(cos(a) * ring.radiusPx, sin(a) * ring.radiusPx, 0f, ring.rx, ring.ry, ring.rz)
                val pr = project3D(p3, 0f, 0f, focalPx)
                val depthNorm = ((pr.z / ring.radiusPx) + 1f).coerceIn(0f, 2f) * 0.5f

                val perspScale = 0.64f + depthNorm * 0.58f
                val finalScale = if (item.state == OrbitItemState.ACTIVE) perspScale * 1.18f else perspScale
                val rotY = (p3.x / ring.radiusPx) * 34f
                val rotX = -(p3.y / ring.radiusPx) * 24f
                val baseAlpha = when (item.state) {
                    OrbitItemState.ACTIVE -> 1f
                    OrbitItemState.DONE -> 0.94f
                    OrbitItemState.QUEUED -> 0.50f
                }
                val finalAlpha = baseAlpha * (0.34f + depthNorm * 0.66f) * orbitAlpha
                val itemZ = if (pr.z < 0f) 2f + depthNorm * 5f else 20f + depthNorm * 10f

                val borderColor = when (item.state) {
                    OrbitItemState.ACTIVE -> Color(0xFFFDE047)
                    OrbitItemState.DONE -> Color(0xFF34D399)
                    OrbitItemState.QUEUED -> Color.White.copy(alpha = 0.22f)
                }
                val borderWidth = if (item.state == OrbitItemState.ACTIVE) 2.dp else 1.dp
                val tileBg = if (item.bitmap != null) Color(0xCC121828) else modAccentColor(item.id).copy(alpha = 0.88f)

                Box(
                    modifier = Modifier
                        .zIndex(itemZ)
                        .offset { IntOffset(pr.sx.roundToInt(), pr.sy.roundToInt()) }
                        .graphicsLayer {
                            scaleX = finalScale
                            scaleY = finalScale
                            rotationY = rotY
                            rotationX = rotX
                            cameraDistance = camDist
                            alpha = finalAlpha
                        }
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(tileBg)
                        .border(borderWidth, borderColor, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    OrbitModTileInner(item)
                }
            }
        }
    }
}

@Composable
internal fun SegmentedModProgressBlock(
    t: (String) -> String,
    title: String,
    counterText: String,
    subDetail: String,
    percent: Int,
    fraction: Float,
    modLoad: ModLoadSnapshot?,
    skin: String,
    showStages: Boolean = true,
    config: LoadingUiConfig = LoadingUiConfig(),
    modifier: Modifier = Modifier,
) {
    val liquid = skin == "liquid"
    val colors = MaterialTheme.colorScheme
    val trackShape = RoundedCornerShape(if (skin == "tml") 2.dp else 999.dp)
    val trackColor = if (liquid) Color(0xEA232A42) else colors.surfaceVariant
    val customStart = config.customBarStart
    val customEnd = config.customBarEnd
    val fillBrush = Brush.horizontalGradient(
        colors = if (customStart != null && customEnd != null) {
            listOf(customStart, customEnd)
        } else if (liquid) {
            listOf(
                Color(0xFFFF8EC7),
                Color(0xFFA78BFA),
                Color(0xFF60D5FF),
            )
        } else {
            listOf(colors.outline, colors.primary)
        },
    )
    val inkColor = if (liquid) Color(0xFFF6F7FB) else colors.onSurface
    val mutedColor = if (liquid) Color(0xFF9AA8C7) else colors.onSurfaceVariant
    val pctColor = customEnd ?: if (liquid) Color(0xFFFFCBE5) else colors.primary
    val doneLabelColor = customEnd?.copy(alpha = 0.88f) ?: if (liquid) Color(0xFF93C5FD) else colors.primary.copy(alpha = 0.85f)

    val isModActive = modLoad?.active == true

    Column(
        modifier = modifier.width(360.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Single crisp header row: Title + counter (left) | % (right)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    color = inkColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (counterText.isNotEmpty()) {
                    Text(
                        text = counterText,
                        color = pctColor.copy(alpha = 0.82f),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = "${percent.coerceIn(0, 100)}%",
                color = pctColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
        }

        Spacer(Modifier.height(7.dp))

        // Unified 5- or 6-segment milestone bar during mod load (+ cold shader warmup), or sleek single bar during pre-mod boot
        if (isModActive && showStages) {
            val visibleStages = modLoad.stageCount.coerceIn(maxOf(5, modLoad.stage + 1), STAGE_LABELS.size)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (i in 0 until visibleStages) {
                    val targetSeg = when {
                        i < modLoad.stage -> 1f
                        i == modLoad.stage -> modLoad.stageFill.coerceIn(0.08f, 1f)
                        else -> 0f
                    }
                    val animSeg by animateFloatAsState(
                        targetValue = targetSeg,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                        label = "segFill_$i",
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(trackShape)
                            .background(trackColor),
                    ) {
                        if (animSeg > 0.005f) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(animSeg)
                                    .clip(trackShape)
                                    .background(fillBrush),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(5.dp))

            // Clean borderless micro stage labels aligned under each segment
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (i in 0 until visibleStages) {
                    val label = t(STAGE_LABELS[i])
                    val labelColor = when {
                        i == modLoad.stage -> inkColor
                        i < modLoad.stage -> doneLabelColor
                        else -> mutedColor.copy(alpha = 0.50f)
                    }
                    Text(
                        text = label,
                        color = labelColor,
                        fontSize = if (visibleStages > 5) 10.sp else 11.sp,
                        fontWeight = if (i == modLoad.stage) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(trackShape)
                    .background(trackColor),
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                        .clip(trackShape)
                        .background(fillBrush),
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Text(
            text = subDetail.ifBlank { t("Preparing game…") },
            color = mutedColor,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
