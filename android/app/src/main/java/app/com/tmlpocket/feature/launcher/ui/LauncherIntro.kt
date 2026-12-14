package app.com.tmlpocket.feature.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.dp
import app.com.tmlpocket.R

private const val RevealHomeAt = 1450
private const val FadeAt = 1610
private const val IntroDuration = 2370

private fun Float.phase(start: Int, end: Int): Float {
    val t = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Composable
internal fun LauncherIntro(enabled: Boolean, startAngle: Float, content: @Composable (Boolean) -> Unit) {
    // The launcher intro has its own switch. Still respect Android's reduced motion setting.
    val motion = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled()
    var playing by remember { mutableStateOf(enabled && motion) }
    val clock = remember { Animatable(0f) }
    val showHome by remember { derivedStateOf { clock.value >= RevealHomeAt } }
    val visible = playing && enabled && motion
    Box(Modifier.fillMaxSize()) {
        // Mount the home screen under the opaque logo just before the crossfade.
        if (!visible || showHome) content(visible)
        if (visible) {
            LaunchedEffect(startAngle) {
                // The system can hand off a few frames after the first Compose draw.
                clock.snapTo(0f)
                clock.animateTo(IntroDuration.toFloat(), tween(IntroDuration, easing = LinearEasing))
                playing = false
            }
            BackHandler { playing = false }
            val gear = ImageBitmap.imageResource(R.drawable.launch_intro_gear)
            val trunk = ImageBitmap.imageResource(R.drawable.launch_intro_trunk)
            val crown = ImageBitmap.imageResource(R.drawable.launch_intro_crown)
            val background = colorResource(R.color.launch_intro_background)
            Canvas(Modifier.fillMaxSize()
                .graphicsLayer { alpha = 1f - clock.value.phase(FadeAt, IntroDuration) }
                .pointerInput(Unit) { detectTapGestures { playing = false } }) {
                val ms = clock.value
                drawRect(background)
                val diameter = minOf(160.dp.toPx(), size.minDimension * .58f)
                val ratio = diameter / gear.width
                val origin = center - Offset(diameter / 2f, diameter / 2f)
                // The enclosing scale maps these 512 px artwork coordinates to the screen.
                val hub = origin + Offset(256f, 256f)
                val root = origin + Offset(256f, 415f)
                val fork = origin + Offset(256f, 289f)
                val turn = (ms / 930f).coerceIn(0f, 1f)
                // Continue clockwise at 600 degrees/sec and land exactly upright at rest.
                val travel = (if (startAngle < 160f) 360f else 720f) - startAngle
                val remaining = 1f - turn
                val angle = remaining * remaining * (558f * turn - travel * (1f + 2f * turn))
                val stem = ms.phase(670, 1190)
                val bloom = ms.phase(1010, 1420)
                val settle = ms.phase(1420, 1540)
                scale(ratio, ratio, origin) {
                    rotate(angle, hub) { drawImage(gear, origin) }
                    if (bloom > 0f) {
                        val spread = bloom + .035f * (bloom - settle)
                        scale(spread, bloom, fork) { drawImage(crown, origin) }
                    }
                    if (stem > 0f) {
                        scale(.55f + .45f * stem, stem, root) { drawImage(trunk, origin) }
                    }
                }
            }
        }
    }
}
