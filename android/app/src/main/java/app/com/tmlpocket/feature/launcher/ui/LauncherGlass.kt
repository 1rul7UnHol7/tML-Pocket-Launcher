package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.feature.settings.launcherThemeStyle
import android.os.Build
import android.provider.Settings
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Apple continuous superellipse corner shape (`|x/r|^n + |y/r|^n = 1`, n = 4),
 * matching `GlassSquircleShape` from shayann07/liquidglass (Apache-2.0).
 */
@Immutable
internal data class GlassSquircleShape(
    val cornerRadius: Dp,
    val power: Float = 4f,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { cornerRadius.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        if (radius <= 0f) return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        return Outline.Generic(buildSquirclePath(size, radius, power.coerceAtLeast(2f)))
    }
}

/**
 * [CornerBasedShape] form of [GlassSquircleShape] for MaterialTheme shapes, which require
 * corner-based shapes. Uniform corners only: [copy] keeps the top-start corner.
 */
internal class GlassSquircleCornerShape(
    private val corner: CornerSize,
) : CornerBasedShape(corner, corner, corner, corner) {
    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val radius = topStart.coerceAtMost(minOf(size.width, size.height) / 2f)
        if (radius <= 0f) return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        return Outline.Generic(buildSquirclePath(size, radius, 4f))
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): CornerBasedShape = GlassSquircleCornerShape(topStart)
}

internal fun glassSquircleCornerShape(radius: Dp): GlassSquircleCornerShape =
    GlassSquircleCornerShape(CornerSize(radius))

internal val DefaultSquircleRadius: Dp = 28.dp

private const val SQUIRCLE_SEGMENTS = 16

private val SQUIRCLE_N4_X = FloatArray(SQUIRCLE_SEGMENTS + 1) { i ->
    val angle = (i.toFloat() / SQUIRCLE_SEGMENTS) * (Math.PI.toFloat() / 2f)
    val ca = cos(angle)
    val sa = sin(angle)
    val denom = (abs(ca).pow(4f) + abs(sa).pow(4f)).pow(0.25f)
    ca / denom
}

private val SQUIRCLE_N4_Y = FloatArray(SQUIRCLE_SEGMENTS + 1) { i ->
    val angle = (i.toFloat() / SQUIRCLE_SEGMENTS) * (Math.PI.toFloat() / 2f)
    val ca = cos(angle)
    val sa = sin(angle)
    val denom = (abs(ca).pow(4f) + abs(sa).pow(4f)).pow(0.25f)
    sa / denom
}

private fun buildSquirclePath(size: Size, r: Float, n: Float): Path {
    val w = size.width
    val h = size.height
    val path = Path()
    val useTable = abs(n - 4f) < 0.001f
    val inv = 1f / n
    fun corner(cx: Float, cy: Float, sx: Float, sy: Float, startAtVertical: Boolean) {
        for (i in 0..SQUIRCLE_SEGMENTS) {
            val idx = if (startAtVertical) SQUIRCLE_SEGMENTS - i else i
            val px: Float
            val py: Float
            if (useTable) {
                px = cx + sx * (r * SQUIRCLE_N4_X[idx])
                py = cy + sy * (r * SQUIRCLE_N4_Y[idx])
            } else {
                val angle = (idx.toFloat() / SQUIRCLE_SEGMENTS) * (Math.PI.toFloat() / 2f)
                val ca = cos(angle)
                val sa = sin(angle)
                val denom = (abs(ca).pow(n) + abs(sa).pow(n)).pow(inv)
                px = cx + sx * (r * ca / denom)
                py = cy + sy * (r * sa / denom)
            }
            if (path.isEmpty && i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
    }
    corner(r, r, -1f, -1f, startAtVertical = false)
    corner(w - r, r, 1f, -1f, startAtVertical = true)
    corner(w - r, h - r, 1f, 1f, startAtVertical = false)
    corner(r, h - r, -1f, 1f, startAtVertical = true)
    path.close()
    return path
}

internal fun glassShape(radius: Dp, capsule: Boolean = false): Shape =
    if (capsule) CircleShape else GlassSquircleShape(radius, power = 4f)

internal enum class GlassRole(val opacity: Float, val blurFactor: Float) {
    Popup(.60f, 1f),
    TopBar(.11f, 1.15f),
    Selected(.19f, .55f),
    Control(.13f, .65f),
    Panel(.14f, 1.15f),
    Dock(.095f, 1.15f),
}

internal data class GlassBounds(
    val box: Rect,
    val clip: Rect,
    val radius: Float,
    val cornerPower: Float,
    val role: GlassRole,
    val materialize: Float = 1f,
)

internal class GlassScene {
    var ambientBackdrop by mutableStateOf<FlowingGlassBackdrop?>(null)
    val surfaces = mutableStateMapOf<Any, GlassBounds>()
    var viewport by mutableStateOf(Rect.Zero)
    var pointer by mutableStateOf<Offset?>(null)
    var fallback by mutableStateOf<ImageBitmap?>(null)

    fun frame(p: JSONObject, dark: Boolean): GlassFrame {
        val visible =
            surfaces.values
                .filter { it.clip.overlaps(viewport) }
                .sortedBy { it.role.ordinal }
                .take(40)
        val clear = p.optString("liquidVariant", "clear") != "regular"
        val transparency = p.optInt("liquidTransparency", 48).coerceIn(0, 100)
        val reduceTransparency = ((48 - transparency) / 48f).coerceIn(0f, 1f)
        val tintAmount = (100 - transparency).toFloat().coerceIn(0f, 100f)
        val customTint = Color.Unspecified
        return GlassFrame(
            viewport = viewport,
            regions = visible,
            pointer = if (p.optBoolean("motion", true)) pointer else null,
            blur = p.optInt("liquidBlur", 18),
            refraction = 90,
            dispersion = 65,
            highlight = p.optInt("liquidHighlight", 65),
            clear = clear,
            dark = dark,
            reduceTransparency = reduceTransparency,
            tintAmount = tintAmount,
            customTint = customTint,
        )
    }
}

internal data class GlassFrame(
    val viewport: Rect,
    val regions: List<GlassBounds>,
    val pointer: Offset?,
    val blur: Int,
    val refraction: Int,
    val dispersion: Int,
    val highlight: Int,
    val clear: Boolean,
    val dark: Boolean,
    val reduceTransparency: Float,
    val tintAmount: Float,
    val customTint: Color,
)

internal val LocalGlassScene = staticCompositionLocalOf<GlassScene?> { null }
internal val LocalGlassPageActive = compositionLocalOf { true }
internal val LocalGlassMaterialize = compositionLocalOf { 1f }

private data class Materials(
    val motion: Boolean,
    val dark: Boolean,
    val tint: Color,
    val highlight: Float,
    val transparency: Float,
    val reduceTransparency: Float,
    val tintAmount: Float,
    val clear: Boolean,
    val increaseContrast: Boolean,
    val shaderActive: Boolean,
)

private val LocalMaterials = staticCompositionLocalOf<Materials?> { null }

private fun measuredOpacity(dark: Boolean, tintAmount: Float): Float {
    val t = tintAmount.coerceIn(0f, 100f)
    return if (dark) {
        if (t <= 50f) 0.401f + (0.3985f - 0.401f) * (t / 50f)
        else 0.3985f + (0.703f - 0.3985f) * ((t - 50f) / 50f)
    } else {
        if (t <= 50f) 0.382f + (0.498f - 0.382f) * (t / 50f)
        else 0.498f + (0.682f - 0.498f) * ((t - 50f) / 50f)
    }
}

@Composable
internal fun LauncherGlassHost(preferences: JSONObject, content: @Composable () -> Unit) {
    val enabled = preferences.launcherThemeStyle == "liquid"
    val dark = MaterialTheme.colorScheme.background.luminance() < .4f
    val context = LocalContext.current
    val contrast =
        remember(context) {
            if (Build.VERSION.SDK_INT >= 34)
                context.getSystemService(android.app.UiModeManager::class.java)?.contrast ?: 0f
            else 0f
        }
    val increaseContrast = contrast >= 0.5f
    val systemAnimatorScale =
        remember(context) {
            runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
        }
    val motionEnabled = preferences.optBoolean("motion", true) && systemAnimatorScale > 0f
    val tint = Color.Unspecified
    val transparencyPref = preferences.optInt("liquidTransparency", 48).coerceIn(0, 100)
    val reduceTransparency = if (increaseContrast) 1f else ((48 - transparencyPref) / 48f).coerceIn(0f, 1f)
    val tintAmount = (100 - transparencyPref).toFloat().coerceIn(0f, 100f)
    val clear = preferences.optString("liquidVariant", "clear") != "regular"
    val shaderActive = Build.VERSION.SDK_INT >= 33 && !increaseContrast

    val material =
        if (!enabled) null
        else
            Materials(
                motion = motionEnabled,
                dark = dark,
                tint = tint,
                highlight = preferences.optInt("liquidHighlight", 65).coerceIn(0, 100) / 100f,
                transparency = if (increaseContrast) 0f else transparencyPref / 100f,
                reduceTransparency = reduceTransparency,
                tintAmount = tintAmount,
                clear = clear,
                increaseContrast = increaseContrast,
                shaderActive = shaderActive,
            )
    val scene = remember(enabled, increaseContrast) { if (enabled && !increaseContrast) GlassScene() else null }
    CompositionLocalProvider(
        LocalMaterials provides material,
        LocalGlassScene provides scene,
        content = content,
    )
}

private fun windowOffset(view: View, screen: IntArray = IntArray(2), window: IntArray = IntArray(2)): Offset {
    view.getLocationOnScreen(screen)
    view.getLocationInWindow(window)
    return Offset((screen[0] - window[0]).toFloat(), (screen[1] - window[1]).toFloat())
}

internal fun LayoutCoordinates.glassBox(view: View): Rect {
    val offset = windowOffset(view)
    val start = localToWindow(Offset.Zero) + offset
    val end = localToWindow(Offset(size.width.toFloat(), size.height.toFloat())) + offset
    return Rect(start, end)
}

internal fun Modifier.launcherGlass(
    role: GlassRole,
    radius: Dp = DefaultSquircleRadius,
    capsule: Boolean = false,
    trackPointerLight: Boolean = true,
): Modifier = composed {
    val m = LocalMaterials.current ?: return@composed this
    val scene = LocalGlassScene.current
    val id = remember { Any() }
    val view = LocalView.current
    val density = LocalDensity.current
    val radiusPx = with(density) { radius.toPx() }
    val pageActive = LocalGlassPageActive.current
    val materialize = if (role == GlassRole.Popup) 1f else LocalGlassMaterialize.current.coerceIn(0f, 1f)
    val shape = remember(radius, capsule) { glassShape(radius, capsule) }
    val cornerPower = if (capsule) 2f else 4f
    val registersInScene = scene != null && role != GlassRole.Popup && m.shaderActive && pageActive

    DisposableEffect(scene, id, registersInScene) {
        if (!registersInScene) scene?.surfaces?.remove(id)
        onDispose { scene?.surfaces?.remove(id) }
    }

    var surfaceBox by remember { mutableStateOf(Rect.Zero) }
    var surfaceClip by remember { mutableStateOf(Rect.Zero) }
    val screenPos = remember { IntArray(2) }
    val windowPos = remember { IntArray(2) }
    SideEffect {
        if (registersInScene && scene != null && surfaceBox != Rect.Zero) {
            val effectiveRadius = if (capsule) minOf(surfaceBox.width, surfaceBox.height) / 2f else radiusPx
            val current = scene.surfaces[id]
            if (
                current == null ||
                    current.box != surfaceBox ||
                    current.clip != surfaceClip ||
                    current.radius != effectiveRadius ||
                    current.cornerPower != cornerPower ||
                    current.role != role ||
                    current.materialize != materialize
            ) {
                scene.surfaces[id] = GlassBounds(surfaceBox, surfaceClip, effectiveRadius, cornerPower, role, materialize)
            }
        }
    }
    val trackBounds =
        if (scene == null || role == GlassRole.Popup || !pageActive) Modifier
        else
            Modifier.onGloballyPositioned { c ->
                if (c.isAttached) {
                    val offset = windowOffset(view, screenPos, windowPos)
                    val start = c.localToWindow(Offset.Zero) + offset
                    val end = c.localToWindow(Offset(c.size.width.toFloat(), c.size.height.toFloat())) + offset
                    val box = Rect(start, end)
                    val clip = c.boundsInWindow().translate(offset)
                    if (surfaceBox != box) surfaceBox = box
                    if (surfaceClip != clip) surfaceClip = clip
                    if (m.shaderActive && pageActive) {
                        val effectiveRadius = if (capsule) minOf(box.width, box.height) / 2f else radiusPx
                        val current = scene.surfaces[id]
                        if (
                            current == null ||
                                current.box != box ||
                                current.clip != clip ||
                                current.radius != effectiveRadius ||
                                current.cornerPower != cornerPower ||
                                current.role != role ||
                                current.materialize != materialize
                        ) {
                            scene.surfaces[id] = GlassBounds(box, clip, effectiveRadius, cornerPower, role, materialize)
                        }
                    }
                }
            }

    val trackLight =
        if (trackPointerLight && registersInScene && m.motion)
            Modifier.pointerInput(scene) {
                awaitPointerEventScope {
                    while (true) {
                        val p = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull()?.position
                        if (p != null) scene.pointer = surfaceBox.topLeft + p
                    }
                }
            }
        else Modifier

    val accent = MaterialTheme.colorScheme.primary
    val shadowElevation =
        when (role) {
            GlassRole.Dock, GlassRole.TopBar -> if (m.clear) 4.dp else 5.dp
            GlassRole.Popup -> 10.dp
            else -> 0.dp
        }
    val spotShadowColor = Color.Black.copy(alpha = if (m.dark) 0.36f else 0.14f)
    val ambientShadowColor = Color.Black.copy(alpha = if (m.dark) 0.24f else 0.08f)

    this.then(
            if (shadowElevation > 0.dp)
                Modifier.shadow(
                    elevation = shadowElevation,
                    shape = shape,
                    clip = false,
                    ambientColor = ambientShadowColor,
                    spotColor = spotShadowColor,
                )
            else Modifier
        )
        .then(trackBounds)
        .then(trackLight)
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val outlinePath =
                when (outline) {
                    is Outline.Generic -> outline.path
                    is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                    is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
                }

            // Directional rim lighting aligned with GlassLight.Default = (-0.35, -0.94):
            // key lobe at upper-left, zero/transparent on unlit sides (no uniform stroke),
            // softer counter-light at lower-right.
            val rimBoost = (if (m.shaderActive && role != GlassRole.Popup) 0.42f else 1f) * materialize
            val keyAlpha =
                when {
                    m.clear -> (if (m.dark) 0.56f else 0.88f) * (0.45f + 0.55f * m.highlight) * rimBoost
                    else -> (if (m.dark) 0.30f else 0.72f) * (0.45f + 0.55f * m.highlight) * rimBoost
                }
            val counterAlpha = keyAlpha * if (m.clear) 0.35f else 0.72f
            val directionalRim =
                Brush.linearGradient(
                    0.00f to Color.White.copy(alpha = keyAlpha),
                    0.22f to Color.White.copy(alpha = keyAlpha * 0.28f),
                    0.48f to Color.Transparent,
                    0.78f to Color.White.copy(alpha = counterAlpha * 0.30f),
                    1.00f to Color.White.copy(alpha = counterAlpha),
                    start = Offset(size.width * 0.16f, 0f),
                    end = Offset(size.width * 0.84f, size.height),
                )
            // Unlit-side subtle contour (outerContour analogue) so Clear glass separates on bright grounds
            // without introducing a flat bright border.
            val contourAlpha = (if (m.dark) 0.22f else 0.11f) * rimBoost
            val unlitContour =
                Brush.linearGradient(
                    0.00f to Color.Transparent,
                    0.28f to Color.Black.copy(alpha = contourAlpha),
                    0.50f to Color.Black.copy(alpha = contourAlpha * 1.15f),
                    0.72f to Color.Black.copy(alpha = contourAlpha),
                    1.00f to Color.Transparent,
                    start = Offset(size.width * 0.16f, 0f),
                    end = Offset(size.width * 0.84f, size.height),
                )
            val rimWidth = (if (m.clear) 1.25.dp else 1.0.dp).toPx()

            // Fallback & Popup fill following GlassStyle.Clear / GlassStyle.inApp / GlassStyle.menu
            val minEdgeDp = size.minDimension / this.density
            val sizeFactor = ((minEdgeDp - 56f) / 264f).coerceIn(0f, 1f)
            val clearSizeTerm = 0.9f + 0.35f * sizeFactor
            val fallbackBase =
                when {
                    m.increaseContrast -> if (m.dark) Color(0xFF050505) else Color(0xFFF7F7F7)
                    m.tint != Color.Unspecified -> m.tint
                    m.clear -> if (role == GlassRole.Popup && m.dark) Color(0xFF141824) else Color.White
                    m.dark -> Color(0xFF1B1F2B)
                    else -> Color(0xFFF5F6FA)
                }
            val fallbackAlpha =
                when {
                    m.increaseContrast -> 0.88f
                    role == GlassRole.Popup ->
                        if (m.clear) {
                            (if (m.dark) 0.68f else 0.72f) + 0.18f * m.reduceTransparency
                        } else {
                            if (m.dark) 0.82f else 0.76f
                        }
                    m.shaderActive -> 0f // GPU shader already paints the exact glass tint & tone
                    m.clear -> (0.06f * clearSizeTerm + m.reduceTransparency * 0.35f).coerceIn(0.04f, 0.90f)
                    else -> (measuredOpacity(m.dark, m.tintAmount) + m.reduceTransparency * 0.35f).coerceIn(0.25f, 0.92f)
                }

            onDrawBehind {
                if ((!pageActive || materialize <= 0.004f) && role != GlassRole.Popup) return@onDrawBehind
                // Pre-API-33 fallback backdrop sampling
                if (!m.shaderActive && role != GlassRole.Popup && scene != null) {
                    val target = surfaceBox
                    val stage = scene.viewport
                    val fallbackImg = scene.fallback
                    val ambient = scene.ambientBackdrop
                    if (fallbackImg != null && stage.width > 0f && stage.height > 0f) {
                        val scale = max(stage.width / fallbackImg.width, stage.height / fallbackImg.height)
                        val width = fallbackImg.width * scale
                        val height = fallbackImg.height * scale
                        drawImage(
                            fallbackImg,
                            dstOffset =
                                IntOffset(
                                    (stage.center.x - width / 2f - target.left).roundToInt(),
                                    (stage.center.y - height / 2f - target.top).roundToInt(),
                                ),
                            dstSize =
                                IntSize(
                                    width.roundToInt().coerceAtLeast(1),
                                    height.roundToInt().coerceAtLeast(1),
                                ),
                            filterQuality = FilterQuality.Low,
                        )
                    } else if (ambient != null && stage.width > 0f && stage.height > 0f) {
                        val shift = stage.topLeft - target.topLeft
                        ambient.draw(this, stage.width, stage.height, shift)
                    }
                }

                if (fallbackAlpha > 0.001f) {
                    drawRect(fallbackBase.copy(alpha = fallbackAlpha * materialize))
                }
                if (role == GlassRole.Selected) {
                    drawRect(accent.copy(alpha = (if (m.dark) 0.18f else 0.13f) * materialize))
                }

                // Directional rim or Increase Contrast border
                if (m.increaseContrast) {
                    val contrastStroke = if (m.dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.35f)
                    drawPath(outlinePath, contrastStroke, style = Stroke(width = 1.dp.toPx()))
                } else {
                    drawPath(outlinePath, unlitContour, style = Stroke(width = 1.dp.toPx()))
                    drawPath(outlinePath, directionalRim, style = Stroke(width = rimWidth))
                }
            }
        }
}

/**
 * Calm touch interaction following shayann07/liquidglass (`GlassInteraction.Calm` & `ReducedMotion`):
 * - Subtle critical-spring scale (1.03x) when motion is enabled; zero elastic deformation under Reduce Motion
 * - Soft Gaussian-like touch illumination (+0.06, or +0.03 under Reduce Motion) centered at pointer
 *   with sigma = short edge, fading smoothly from the release point without a material ripple ring.
 */
internal fun Modifier.launcherGlassPress(
    radius: Dp = 22.dp,
    capsule: Boolean = false,
): Modifier = composed {
    val m = LocalMaterials.current ?: return@composed this
    val shape = remember(radius, capsule) { glassShape(radius, capsule) }
    var pressed by remember { mutableStateOf(false) }
    var touchPoint by remember { mutableStateOf(Offset.Unspecified) }
    val glow = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    val pressScale = animateFloatAsState(
        targetValue = if (pressed && m.motion) 1.03f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f),
        label = "glass calm press scale",
    )

    this.graphicsLayer {
            val s = pressScale.value
            scaleX = s
            scaleY = s
        }
        .pointerInput(m.motion) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = true
                touchPoint = down.position
                scope.launch { glow.animateTo(1f, tween(if (m.motion) 110 else 60)) }
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val p = event.changes.firstOrNull { it.id == down.id } ?: break
                        touchPoint = p.position
                        if (!p.pressed) break
                    } while (true)
                } finally {
                    pressed = false
                    scope.launch { glow.animateTo(0f, tween(if (m.motion) 260 else 120)) }
                }
            }
        }
        .clip(shape)
        .drawWithCache {
            onDrawWithContent {
                drawContent()
                val g = glow.value
                val pt = touchPoint
                if (g > 0.005f && pt != Offset.Unspecified && size.minDimension > 0f) {
                    val peak = (if (m.motion) 0.06f else 0.03f) * g * (0.5f + 0.5f * m.highlight)
                    val spread = size.minDimension.coerceAtLeast(1f)
                    val brush =
                        Brush.radialGradient(
                            0.0f to Color.White.copy(alpha = peak),
                            0.55f to Color.White.copy(alpha = peak * 0.42f),
                            1.0f to Color.Transparent,
                            center = pt,
                            radius = spread,
                        )
                    drawRect(brush)
                }
            }
        }
}
