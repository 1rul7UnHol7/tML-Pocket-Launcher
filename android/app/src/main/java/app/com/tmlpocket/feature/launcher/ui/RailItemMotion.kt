package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

internal const val RailEntranceMillis = 1500
internal fun railTapAnimationEnabled(motionEnabled: Boolean, returningToGame: Boolean) = motionEnabled && !returningToGame
private const val StaggerMillis = 150
private val travelMillis = RailEntranceMillis - mainRail.lastIndex * StaggerMillis

/** Lives at the window level, including while navigating between the two rail layouts. */
@Composable
internal fun rememberRailEntrance(enabled: Boolean, page: String): State<Float>? {
    var consumed by rememberSaveable { mutableStateOf(false) }
    val clock = remember { Animatable(if (enabled && !consumed) 0f else 1f) }
    LaunchedEffect(enabled, page) {
        val play = enabled && !consumed
        consumed = true
        if (play) clock.animateTo(1f, tween(RailEntranceMillis, easing = LinearEasing))
        else clock.snapTo(1f)
    }
    val complete by remember { derivedStateOf { clock.value >= 1f } }
    return if (enabled && !complete) clock.asState() else null
}

internal fun railItemFraction(clock: Float, index: Int): Float =
    ((clock * RailEntranceMillis - index * StaggerMillis) / travelMillis).coerceIn(0f, 1f)

internal fun railOffsetY(fraction: Float, index: Int, slot: Rect, railHeight: Int): Float {
    val start = if (index < 3) -slot.bottom else railHeight - slot.top
    return start * (1f - FastOutSlowInEasing.transform(fraction))
}

internal fun Modifier.railEntryLayer(clock: State<Float>?, index: Int, slot: Rect?, railHeight: Int): Modifier {
    if (clock == null || index < 0) return this
    return graphicsLayer {
        val fraction = railItemFraction(clock.value, index)
        translationY = if (slot == null) 0f else railOffsetY(fraction, index, slot, railHeight)
        alpha = if (slot == null || railHeight == 0) 0f else (fraction * 1.8f).coerceAtMost(1f)
    }
}

internal const val RailTapMillis = 1500

// One gentle outward stroke and return, with zero speed at both ends.
private fun strokeBeat(time: Float, start: Float = 0f, end: Float = 1f): Float {
    if (time <= start || time >= end) return 0f
    val s = sin(PI * (time - start) / (end - start)).toFloat()
    return s * s
}

// The icon uses its original gesture duration. The label and halo have a longer release.
private fun railGlyphDurationMillis(route: String) = when (route) {
    "settings" -> 650
    "games" -> 480
    else -> 440
}

internal fun railGlyphProgress(route: String, feedback: Float): Float =
    (feedback * RailTapMillis / railGlyphDurationMillis(route)).coerceIn(0f, 1f)

internal fun railTapEmphasis(progress: Float): Float {
    val millis = progress * RailTapMillis
    val envelope = minOf(millis / 120f, (RailTapMillis - millis) / 450f).coerceIn(0f, 1f)
    return envelope * envelope * (3f - 2f * envelope)
}

internal fun railTapScale(glyphProgress: Float) = 1f + .5f * strokeBeat(glyphProgress)

internal fun Modifier.railTapFeedback(route: String, progress: State<Float>, tint: Color, liquid: Boolean): Modifier =
    graphicsLayer {
        val gesture = railGlyphProgress(route, progress.value)
        val beat = strokeBeat(gesture)
        scaleX = railTapScale(gesture)
        scaleY = scaleX
        translationY = -3.dp.toPx() * beat
    }.drawWithContent {
        val t = progress.value
        val gesture = railGlyphProgress(route, t)
        val release = if (liquid) {
            val peakTime = railGlyphDurationMillis(route) / (2f * RailTapMillis)
            val fraction = ((t - peakTime) / (1f - peakTime)).coerceIn(0f, 1f)
            1f - fraction * fraction * (3f - 2f * fraction)
        } else 1f
        val growth = if (liquid) (2f * gesture).coerceAtMost(1f) else gesture
        val radius = size.minDimension * (.48f + .42f * growth) * release
        drawCircle(tint.copy(alpha = .22f * railTapEmphasis(t) * release), radius = radius)
        drawContent()
    }

/** Work in the original 24-unit icon viewport so the same strokes meet the resting drawable. */
internal fun Modifier.railTapGlyph(route: String, progress: State<Float>, tint: Color): Modifier = when (route) {
    "settings" -> graphicsLayer { rotationZ = 360f * FastOutSlowInEasing.transform(railGlyphProgress(route, progress.value)) }
    "manage" -> graphicsLayer {
        transformOrigin = TransformOrigin(.76f, .26f)
        rotationZ = -24f * strokeBeat(railGlyphProgress(route, progress.value))
    }
    "games" -> graphicsLayer {
        val t = railGlyphProgress(route, progress.value)
        transformOrigin = TransformOrigin(.5f, .73f)
        rotationZ = -13f * strokeBeat(t, end = .57f) + 3.5f * strokeBeat(t, .57f)
        translationX = -1.5.dp.toPx() * strokeBeat(t, end = .57f)
    }
    "home", "mods", "controls" -> drawWithContent {
        val t = railGlyphProgress(route, progress.value)
        if (t <= 0f || t >= 1f) {
            drawContent()
        } else withTransform({ scale(size.width / 24f, size.height / 24f, Offset.Zero) }) {
            when (route) {
                "home" -> repeat(3) { i ->
                    val inset = 4f * strokeBeat(t, i * .12f, .76f + i * .12f)
                    val y = 6f + i * 6f
                    drawLine(tint, Offset(4f + inset, y), Offset(20f, y), 1.7f, StrokeCap.Round)
                }
                "mods" -> {
                    val outline = Stroke(width = 2f, join = StrokeJoin.Round)
                    drawRect(tint, Offset(3f, 3f - 1.6f * strokeBeat(t, end = .76f)), Size(18f, 7f), style = outline)
                    val left = strokeBeat(t, .08f, .88f)
                    val right = strokeBeat(t, .2f)
                    drawRect(tint, Offset(3f - 1.4f * left, 14f + 1.1f * left), Size(9f, 7f), style = outline)
                    drawRect(tint, Offset(16f + 1.4f * right, 14f + 1.1f * right), Size(5f, 7f), style = outline)
                }
                "controls" -> repeat(3) { i ->
                    val x = 4f + 8f * i
                    val beat = strokeBeat(t, i * .075f, .85f + i * .075f)
                    val y = when (i) { 0 -> 8f + 4.5f * beat; 1 -> 16f - 5f * beat; else -> 6f + 4f * beat }
                    drawLine(tint, Offset(x, 3f), Offset(x, 21f), 1.7f, StrokeCap.Round)
                    drawLine(tint, Offset(x - 3f, y), Offset(x + 3f, y), 1.7f, StrokeCap.Round)
                }
            }
        }
    }
    else -> this
}

/**
 * The rail item painted at [point]. During the entrance animation items are translated away
 * from their layout slots, so hit testing follows the painted position; where two arriving
 * items briefly overlap, the later-painted item (higher index) wins, matching draw order.
 */
internal fun railRouteAt(point: Offset, slots: Map<String, Rect>, clock: Float?, railHeight: Int): String? {
    for (index in mainRail.indices.reversed()) {
        val id = mainRail[index].first
        val slot = slots[id] ?: continue
        val dy = if (clock == null) 0f else railOffsetY(railItemFraction(clock, index), index, slot, railHeight)
        if (slot.contains(Offset(point.x, point.y - dy))) return id
    }
    return null
}
