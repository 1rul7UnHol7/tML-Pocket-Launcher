package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.com.tmlpocket.core.ui.LauncherSurfaceButton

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
    val glass = if (skin == "liquid") {
        val colors = MaterialTheme.colorScheme
        val dark = colors.background.luminance() < .45f
        val capsule = cornerRadius == null
        val radius = cornerRadius ?: 28.dp
        val shape = remember(radius, capsule) { glassShape(radius, capsule = capsule) }
        Modifier.clip(shape)
            .launcherGlass(if (selected) GlassRole.Selected else GlassRole.Control, radius, capsule = capsule)
            .then(
                if (selected || highlighted) Modifier.background(
                    colors.primary.copy(alpha = if (highlighted) .76f else if (dark) .22f else .14f),
                    shape,
                ) else Modifier
            )
            .then(if (enabled) Modifier.launcherGlassPress(radius, capsule = capsule) else Modifier)
    } else null
    LauncherSurfaceButton(
        onClick, modifier, enabled, selected, highlighted,
        tml = skin == "tml", aero = skin == "aero", abyss = skin == "abyss", motion = LocalLauncherMotion.current, glass = glass,
        contentPadding = contentPadding, content = content,
    )
}
