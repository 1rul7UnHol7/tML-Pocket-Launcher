package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun LauncherButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    highlighted: Boolean = false,
    cornerRadius: Dp? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val skin = LocalLauncherSkin.current
    val liquid = skin == "liquid"
    val aero = skin == "aero"
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val input = remember { MutableInteractionSource() }
    val offsetState = if (liquid) null else run {
        val down by input.collectIsPressedAsState()
        animateFloatAsState(
            if (down && LocalLauncherMotion.current) 1f else 0f,
            tween(100),
            label = "button press",
        )
    }
    val fill = when {
        highlighted && skin == "tml" -> if (dark) colors.primaryContainer else Color(0xffd3e0f5)
        selected -> colors.primaryContainer
        skin == "tml" -> if (dark) Color(0xff354881) else Color(0xffe3ebf9)
        else -> colors.surface
    }
    val edge = if (selected) colors.primary else if (skin == "tml" && !dark) Color(0xff24365c) else colors.outline
    val isCapsule = cornerRadius == null
    val effectiveRadius = cornerRadius ?: 28.dp
    val fallbackShape = MaterialTheme.shapes.small
    val shape = remember(liquid, effectiveRadius, isCapsule, fallbackShape) {
        if (liquid) glassShape(effectiveRadius, capsule = isCapsule) else fallbackShape
    }
    Box(
        modifier
            .graphicsLayer {
                alpha = if (enabled) 1f else .5f
                if (offsetState != null) translationY = offsetState.value * 1.dp.toPx()
            }
            .then(
                if (skin == "tml") {
                    // Reserve the same rim space in both states. The selected face ends at its border.
                    Modifier.padding(bottom = 2.dp)
                        .then(if (selected) Modifier else Modifier.background(edge.copy(alpha = .24f), shape))
                        .padding(bottom = 2.dp)
                } else Modifier
            )
            .clip(shape)
            .then(
                when {
                    aero -> Modifier.aeroControl(
                        radius = 6.dp,
                        primary = highlighted,
                        selected = selected,
                    )
                    liquid -> Modifier.launcherGlass(
                        if (selected) GlassRole.Selected else GlassRole.Control,
                        effectiveRadius,
                        capsule = isCapsule,
                    )
                    else -> Modifier.background(fill)
                }
            )
            .then(
                if (liquid && (selected || highlighted))
                    Modifier.background(
                        if (highlighted) colors.primary.copy(alpha = .76f)
                        else colors.primary.copy(alpha = if (dark) .22f else .14f),
                        shape,
                    )
                else Modifier
            )
            .then(
                if (!liquid && !aero) Modifier.border(if (selected) 2.dp else 1.dp, edge, shape)
                else Modifier
            )
            .then(if (liquid && enabled) Modifier.launcherGlassPress(effectiveRadius, capsule = isCapsule) else Modifier)
            .clickable(input, null, enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 46.dp).padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val contentColor = when {
                liquid && highlighted -> Color.White
                aero && (highlighted || selected) -> Color.White
                selected -> colors.onPrimaryContainer
                else -> colors.onSurface
            }
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                content()
            }
        }
    }
}
