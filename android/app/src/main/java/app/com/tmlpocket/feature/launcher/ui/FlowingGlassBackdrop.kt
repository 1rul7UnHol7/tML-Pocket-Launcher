package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val GlassFlowPeriodNanos = 28_000_000_000L

// Closed orbits, with a second harmonic to avoid a rigid rotating gradient.
internal fun flowCenter(index: Int, elapsed: Long): Offset {
    val a = 2.0 * PI * (elapsed % GlassFlowPeriodNanos) / GlassFlowPeriodNanos
    val p = index * PI / 2.0
    return Offset((.5 + .37 * cos(a + p) + .09 * sin(2 * a - p)).toFloat(),
        (.5 + .39 * sin(a + p) + .07 * cos(2 * a + p)).toFloat())
}

internal fun flowDefaults(dark: Boolean) = if (dark) listOf(Color(0xb0368099), Color(0xa982468f), Color(0x91695792), Color(0x868c6659))
    else listOf(Color(0xb182d8e6), Color(0xb1e5abdb), Color(0xaeb4a9ed), Color(0xb3ffd39f))

internal data class FlowSettings(val speed: Int, val fade: Int, val palette: List<String>) {
    companion object {
        fun read(p: org.json.JSONObject) = FlowSettings(p.optInt("glassFlowSpeed", 100).coerceIn(0,200),
            p.optInt("glassFlowFade", 0).coerceIn(0,100), List(4) { p.optString("glassFlowColor$it") })
    }
}

internal fun advanceFlow(time: Long, delta: Long, speed: Int) =
    (time + delta.coerceIn(0L, 100_000_000L) * speed.coerceIn(0, 200) / 100) % GlassFlowPeriodNanos

internal class FlowingGlassBackdrop(dark: Boolean, settings: FlowSettings) {
    var elapsed by mutableLongStateOf(0L)
    private val base = if (dark) Color(0xff101728) else Color(0xffedf0fa)
    private val colors = flowDefaults(dark).mapIndexed { i, original ->
        val rgb = settings.palette[i].removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)
        (rgb?.let { Color(0xff000000.toInt() or it) } ?: original).copy(alpha = original.alpha * (1f - settings.fade / 100f))
    }
    // These brushes live in unit space. The canvas transform changes each frame, not the shaders.
    private val fields = colors.map { Brush.radialGradient(listOf(it, it.copy(alpha = it.alpha * .6f), it.copy(alpha = 0f)), center = Offset.Zero, radius = 1f) }

    fun draw(scope: DrawScope, width: Float, height: Float, origin: Offset = Offset.Zero) = with(scope) {
        if (width <= 0f || height <= 0f) return@with
        val time = elapsed
        drawRect(base)
        fields.forEachIndexed { index, brush ->
            val center = flowCenter(index, time)
            withTransform({
                translate(origin.x + width * center.x, origin.y + height * center.y)
                scale(width * .86f, height * .78f, Offset.Zero)
            }) { drawCircle(brush, radius = 1f, center = Offset.Zero) }
        }
    }
}

@Composable
internal fun LiquidBackdrop(dark: Boolean, settings: FlowSettings, modifier: Modifier = Modifier.fillMaxSize(), shareWithGlass: Boolean = true) {
    val scene = if (shareWithGlass) LocalGlassScene.current else null
    val backdrop = remember(dark, settings.fade, settings.palette) { FlowingGlassBackdrop(dark, settings) }
    val clock = remember { mutableLongStateOf(0L) }
    SideEffect { backdrop.elapsed = clock.longValue }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val enabled = launcherMotionEnabled()
    DisposableEffect(scene, backdrop) {
        scene?.ambientBackdrop = backdrop
        onDispose { if (scene?.ambientBackdrop === backdrop) scene.ambientBackdrop = null }
    }
    LaunchedEffect(backdrop, lifecycle, enabled, settings.speed) {
        if (enabled && settings.speed > 0 && settings.fade < 100) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                clock.longValue = advanceFlow(clock.longValue, now - previous, settings.speed)
                backdrop.elapsed = clock.longValue
                previous = now
            }
        }
    }
    Canvas(modifier.graphicsLayer { }) { backdrop.draw(this, size.width, size.height) }
}
