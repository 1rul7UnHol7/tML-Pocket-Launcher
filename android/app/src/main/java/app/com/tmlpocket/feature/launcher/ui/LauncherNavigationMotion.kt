package app.com.tmlpocket.feature.launcher.ui

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal val LocalLauncherSkin = compositionLocalOf { "liquid" }
internal val LocalLauncherMotion = compositionLocalOf { true }
@Composable
internal fun launcherMotionEnabled(): Boolean = LocalLauncherMotion.current &&
    (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())

internal val glassHoldEasing = CubicBezierEasing(.22f,1f,.36f,1f)
private val pageCurve = CubicBezierEasing(.2f,.75f,.25f,1f)
private val railCurve = CubicBezierEasing(.22f,.72f,.25f,1f)
private val tabCurve = CubicBezierEasing(.23f,1f,.32f,1f)

@Composable
internal fun PageFrame(pageKey: String, tabKey: String, modifier: Modifier, content: @Composable (String) -> Unit) {
    val motion = LocalLauncherMotion.current
    val liquid = LocalLauncherSkin.current == "liquid"
    val target = pageKey
    val duration = if (liquid) 160 else 165
    val distance = with(LocalDensity.current) { (if (liquid) 3.dp else 4.dp).roundToPx() }
    AnimatedContent(target, modifier, transitionSpec = {
        if (!motion) EnterTransition.None togetherWith ExitTransition.None
        else {
            val enter = fadeIn(tween(duration, easing = pageCurve), initialAlpha = if (liquid) .82f else .78f) +
                slideInVertically(tween(duration, easing = pageCurve)) { distance }
            (enter togetherWith ExitTransition.None).using(null)
        }
    }, label = "launcher page") { route ->
        var lastTab by remember { mutableStateOf(tabKey) }
        val active = route == pageKey
        val tab = remember(tabKey, active) { Animatable(if (active && motion && lastTab != tabKey) 0f else 1f) }
        if (active) SideEffect { lastTab = tabKey }
        LaunchedEffect(tab, motion, liquid) {
            if (motion && tab.value != 1f) {
                tab.animateTo(
                    1f,
                    tween(if (liquid) 220 else 160, easing = if (liquid) glassHoldEasing else tabCurve),
                )
            } else {
                tab.snapTo(1f)
            }
        }
        CompositionLocalProvider(
            LocalGlassPageActive provides active,
            LocalGlassMaterialize provides if (liquid) tab.value else 1f,
        ) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        alpha = tab.value
                        if (liquid && motion && tab.value < 0.999f) {
                            val s = 0.985f + 0.015f * tab.value
                            scaleX = s
                            scaleY = s
                        }
                    }
                    .blockPopupInput(!active),
            ) { content(route) }
        }
    }
}

internal fun Modifier.measureHighlight(id: String, bounds: MutableMap<String,Rect>): Modifier = onGloballyPositioned {
    val pos = it.positionInParent()
    bounds[id] = Rect(pos.x,pos.y,pos.x + it.size.width,pos.y + it.size.height)
}

@Composable
internal fun MovingHighlight(
    target: Rect?,
    tab: Boolean,
    segmented: Boolean = false,
    held: Boolean = false,
    verticalRail: Boolean = false,
    entryMotion: Modifier = Modifier,
) {
    if (target == null) return
    val motion = LocalLauncherMotion.current
    val skin = LocalLauncherSkin.current
    val liquid = skin == "liquid"
    val spec: FiniteAnimationSpec<Rect> = when {
        !motion -> snap()
        liquid -> spring(dampingRatio = 36f / (2f * sqrt(460f * .82f)), stiffness = 460f / .82f)
        tab -> tween(180,easing = tabCurve)
        else -> tween(240,easing = railCurve)
    }
    val rect = animateValueAsState(target,Rect.VectorConverter,spec,label = "navigation highlight")
    // A held selector lifts gently: the lens grows a few percent while the finger is down.
    // Reduced motion keeps a smaller, quicker response instead of removing feedback entirely.
    val press = animateFloatAsState(if (held) 1f else 0f,
        tween(if (motion) 200 else 120, easing = glassHoldEasing),label = "lens press")
    val shape = RoundedCornerShape(if (skin == "tml") 6.dp else if (verticalRail) 18.dp else 28.dp)
    val base = Modifier.layout { measurable, _ ->
        val frame = rect.value
        val child = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(
            frame.width.roundToInt().coerceAtLeast(0), frame.height.roundToInt().coerceAtLeast(0)))
        layout(child.width, child.height) { child.place(frame.left.roundToInt(), frame.top.roundToInt()) }
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < .45f
    if (segmented) {
        if (liquid) {
            val pillShape = androidx.compose.foundation.shape.CircleShape
            Box(
                base.graphicsLayer { val p = press.value; scaleX = 1f + .045f * p; scaleY = 1f + .045f * p }
                .background(
                    if (dark) Color.White.copy(alpha = .14f) else Color.White.copy(alpha = .62f),
                    pillShape,
                ).border(
                    0.75.dp,
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        0f to Color.White.copy(alpha = if (dark) .34f else .92f),
                        0.5f to Color.Transparent,
                        1f to Color.White.copy(alpha = if (dark) .14f else .35f),
                    ),
                    pillShape,
                ),
            )
        } else {
            Box(base.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(24.dp)))
        }
    } else if (tab) Box(base,contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
        Spacer(Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 2.dp).background(MaterialTheme.colorScheme.primary))
    } else Box(base.then(entryMotion).graphicsLayer { val p = press.value; val lift = if (liquid) .06f else .03f; scaleX = 1f + lift * p; scaleY = 1f + (lift + .01f) * p }
        .then(if (liquid) Modifier.launcherGlass(GlassRole.Selected, if (verticalRail) 18.dp else 28.dp, capsule = !verticalRail)
            else Modifier.background(MaterialTheme.colorScheme.primaryContainer,shape))
        .then(if (skin == "tml") Modifier.border(1.dp,MaterialTheme.colorScheme.primary,shape) else Modifier))
}
