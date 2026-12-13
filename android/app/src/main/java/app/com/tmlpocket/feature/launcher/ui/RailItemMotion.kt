package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer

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
