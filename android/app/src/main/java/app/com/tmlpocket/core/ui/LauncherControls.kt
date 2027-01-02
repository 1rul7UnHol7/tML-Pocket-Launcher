package app.com.tmlpocket.core.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.feature.launcher.ui.abyssControl
import app.com.tmlpocket.feature.launcher.ui.aeroControl

/** The launcher and in-game tools share button layout, colors and press feedback. */
@Composable
internal fun LauncherSurfaceButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    highlighted: Boolean = false,
    tml: Boolean,
    aero: Boolean = false,
    abyss: Boolean = false,
    motion: Boolean,
    glass: Modifier? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val liquid = glass != null
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val input = remember { MutableInteractionSource() }
    val offsetState = if (liquid) null else run {
        val down by input.collectIsPressedAsState()
        animateFloatAsState(
            if (down && motion) 1f else 0f,
            tween(100),
            label = "button press",
        )
    }
    val fill = when {
        highlighted && tml -> if (dark) colors.primaryContainer else Color(0xffd3e0f5)
        selected -> colors.primaryContainer
        tml -> if (dark) Color(0xff354881) else Color(0xffe3ebf9)
        else -> colors.surface
    }
    val edge = if (selected) colors.primary else if (tml && !dark) Color(0xff24365c) else colors.outline
    val shape = MaterialTheme.shapes.small
    val surface = when {
        glass != null -> glass
        aero -> Modifier.clip(shape).aeroControl(radius = 6.dp, primary = highlighted, selected = selected)
        abyss -> Modifier.clip(shape).abyssControl(radius = 9.dp, primary = highlighted, selected = selected)
        else -> Modifier.clip(shape).background(fill).border(if (selected) 2.dp else 1.dp, edge, shape)
    }
    Box(
        modifier
            .graphicsLayer {
                alpha = if (enabled) 1f else .5f
                if (offsetState != null) translationY = offsetState.value * 1.dp.toPx()
            }
            .then(
                if (tml) {
                    // Reserve the same rim space in both states. The selected face ends at its border.
                    Modifier.padding(bottom = 2.dp)
                        .then(if (selected) Modifier else Modifier.background(edge.copy(alpha = .24f), shape))
                        .padding(bottom = 2.dp)
                } else Modifier
            )
            .then(surface)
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
                (aero || abyss) && (highlighted || selected) -> Color.White
                selected -> colors.onPrimaryContainer
                else -> colors.onSurface
            }
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                content()
            }
        }
    }
}

internal val TmlShape = RoundedCornerShape(6.dp)

internal fun launcherTypography(fontFamily: FontFamily): Typography {
    fun type(size: Int, height: Int, weight: FontWeight = FontWeight.Normal) =
        TextStyle(fontSize = size.sp, lineHeight = height.sp, fontWeight = weight, fontFamily = fontFamily)
    return Typography(
        headlineMedium = type(24,29,FontWeight.SemiBold), headlineSmall = type(20,25,FontWeight.SemiBold),
        titleLarge = type(18,23,FontWeight.SemiBold), titleMedium = type(15,20,FontWeight.SemiBold),
        titleSmall = type(13,18,FontWeight.SemiBold), bodyLarge = type(14,20), bodyMedium = type(13,18),
        bodySmall = type(12,16),labelLarge = type(13,18,FontWeight.Medium),labelMedium = type(11,15),
    )
}
