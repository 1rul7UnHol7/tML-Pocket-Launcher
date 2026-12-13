package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

internal enum class GameEntryEdge {
    Top, Right;

    fun offset(width: Int, height: Int, progress: Float): IntOffset {
        val remaining = 1f - progress.coerceIn(0f, 1f)
        return when (this) {
            Top -> IntOffset(0, -(height * remaining).roundToInt())
            Right -> IntOffset((width * remaining).roundToInt(), 0)
        }
    }
}

internal enum class GameLibraryPane(val entry: GameEntryEdge) {
    Editions(GameEntryEdge.Top), Versions(GameEntryEdge.Right), Downloads(GameEntryEdge.Right);

    companion object {
        fun forSelection(tab: String, downloadsOpen: Boolean) = when {
            tab == "terraria" -> Editions
            downloadsOpen -> Downloads
            else -> Versions
        }
    }
}

internal val gameContentTravel = tween<Float>(520, easing = CubicBezierEasing(.22f, .61f, .32f, 1f))
internal val LocalGameEntryEdge = compositionLocalOf<GameEntryEdge?> { null }
private val LocalGamePaneMoving = compositionLocalOf { false }

/** Animate the measured content as a unit so its children, touch targets and glass share one position. */
@Composable
internal fun GameContentEntry(
    edge: GameEntryEdge,
    modifier: Modifier = Modifier,
    replayKey: Any = Unit,
    animateEntry: Boolean = true,
    content: @Composable () -> Unit,
) {
    val enabled = launcherMotionEnabled() && animateEntry
    val parentMoving = LocalGamePaneMoving.current
    val progress = remember(edge, replayKey) { Animatable(if (enabled && !parentMoving) 0f else 1f) }
    LaunchedEffect(progress, enabled, parentMoving) {
        if (!enabled || parentMoving) progress.snapTo(1f)
        else if (progress.value < 1f) progress.animateTo(1f, gameContentTravel)
    }
    val inFlight by remember(progress) { derivedStateOf { progress.value < 1f } }
    val moving = enabled && !parentMoving && inFlight
    val move = if (!moving) Modifier else Modifier.clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        layout(child.width, child.height) {
            val offset = edge.offset(child.width, child.height, progress.value)
            child.placeWithLayer(offset.x, offset.y) {
                alpha = progress.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
        }
    }
    Box(modifier.then(move), propagateMinConstraints = true) {
        val materialize = LocalGlassMaterialize.current * if (moving) progress.value else 1f
        CompositionLocalProvider(
            LocalGameEntryEdge provides edge,
            LocalGamePaneMoving provides (parentMoving || moving),
            LocalGlassMaterialize provides materialize,
            content = content,
        )
    }
}

/** A game-owned menu or dialog lives in a different window, with its own content origin. */
@Composable
internal fun GameOptionContent(content: @Composable () -> Unit) {
    val edge = LocalGameEntryEdge.current
    if (edge == null) content() else CompositionLocalProvider(LocalGamePaneMoving provides false, LocalGlassMaterialize provides 1f) {
        GameContentEntry(edge, content = content)
    }
}
