package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val AbyssPanelRadius = 12.dp
internal val AbyssControlRadius = 9.dp

private fun Modifier.abyssBox(
    radius: Dp,
    top: Color,
    mid: Color,
    bottom: Color,
    outerGlow: Color,
    innerRim: Color,
    topGlow: Color,
    botGlow: Color,
    scanAlpha: Float,
    alpha: Float,
): Modifier = graphicsLayer { this.alpha = alpha }.then(
    Modifier.drawWithCache {
        val r = radius.toPx()
        val corner = CornerRadius(r, r)
        val w = size.width
        val h = size.height
        val rimStroke = 1.dp.toPx()
        val haloStroke = 1.5.dp.toPx()
        val inset = 0.75.dp.toPx()
        val scanStep = 3.dp.toPx().coerceAtLeast(2f)
        onDrawBehind {
            if (w <= 0f || h <= 0f) return@onDrawBehind
            // Soft outer periwinkle bloom halo.
            drawRoundRect(
                color = outerGlow,
                topLeft = Offset(-haloStroke * 0.5f, -haloStroke * 0.5f),
                size = Size(w + haloStroke, h + haloStroke),
                cornerRadius = CornerRadius(r + haloStroke * 0.5f, r + haloStroke * 0.5f),
                style = Stroke(width = haloStroke),
            )
            val box = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, corner, corner, corner, corner)) }
            clipPath(box) {
                drawRect(Brush.verticalGradient(listOf(top, mid, bottom), startY = 0f, endY = h))
                val topH = (h * 0.34f).coerceAtLeast(1f)
                drawRect(
                    Brush.verticalGradient(listOf(topGlow, Color.Transparent), startY = 0f, endY = topH),
                    size = Size(w, topH),
                )
                val botStart = (h * 0.66f).coerceIn(0f, h)
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, botGlow), startY = botStart, endY = h),
                    topLeft = Offset(0f, botStart),
                    size = Size(w, (h - botStart).coerceAtLeast(0f)),
                )
                if (scanAlpha > 0.002f) {
                    val scanColor = Color.Black.copy(alpha = scanAlpha)
                    var sy = 0f
                    while (sy < h) {
                        drawRect(color = scanColor, topLeft = Offset(0f, sy), size = Size(w, 1f))
                        sy += scanStep
                    }
                }
            }
            if (w > inset * 2f && h > inset * 2f) {
                val innerRadius = (r - inset).coerceAtLeast(0f)
                drawRoundRect(
                    color = innerRim,
                    topLeft = Offset(inset, inset),
                    size = Size(w - inset * 2f, h - inset * 2f),
                    cornerRadius = CornerRadius(innerRadius, innerRadius),
                    style = Stroke(width = rimStroke),
                )
            }
        }
    },
)

@Composable
internal fun Modifier.abyssPanel(
    radius: Dp = AbyssPanelRadius,
    inset: Boolean = false,
    accent: Color? = null,
): Modifier {
    val dark = MaterialTheme.colorScheme.background.luminance() < .45f
    val top: Color
    val mid: Color
    val bottom: Color
    val innerRim: Color
    val outerGlow: Color
    if (inset) {
        if (dark) {
            top = Color(0xFF141840).copy(alpha = 0.78f)
            mid = Color(0xFF0C0F2E).copy(alpha = 0.84f)
            bottom = Color(0xFF07081C).copy(alpha = 0.88f)
            innerRim = Color(0xFF9EA6F5).copy(alpha = 0.34f)
            outerGlow = Color(0xFF6B74F0).copy(alpha = 0.14f)
        } else {
            top = Color(0xFFF6F7FF).copy(alpha = 0.84f)
            mid = Color(0xFFEAECFF).copy(alpha = 0.90f)
            bottom = Color(0xFFDCE0FC).copy(alpha = 0.94f)
            innerRim = Color(0xFF6D76CE).copy(alpha = 0.34f)
            outerGlow = Color(0xFF5A63D0).copy(alpha = 0.10f)
        }
    } else {
        if (dark) {
            top = Color(0xFF13163E).copy(alpha = 0.94f)
            mid = Color(0xFF0A0C28).copy(alpha = 0.96f)
            bottom = Color(0xFF050616).copy(alpha = 0.97f)
            innerRim = Color(0xFFA8B0FF).copy(alpha = 0.44f)
            outerGlow = Color(0xFF6E77FF).copy(alpha = 0.22f)
        } else {
            top = Color(0xFFF9FAFF)
            mid = Color(0xFFECEEFF)
            bottom = Color(0xFFDCE0FF)
            innerRim = Color(0xFF646DC8).copy(alpha = 0.42f)
            outerGlow = Color(0xFF545DD4).copy(alpha = 0.14f)
        }
    }
    val topGlow = Color(0xFF8E98FF).copy(alpha = if (dark) 0.12f else 0.24f)
    val botGlow = Color(0xFF808AFF).copy(alpha = if (dark) 0.10f else 0.14f)
    val base = abyssBox(
        radius = radius,
        top = top,
        mid = mid,
        bottom = bottom,
        outerGlow = outerGlow,
        innerRim = accent ?: innerRim,
        topGlow = topGlow,
        botGlow = botGlow,
        scanAlpha = if (dark) 0.045f else 0.02f,
        alpha = 1f,
    )
    if (accent == null) return base
    return base.then(
        Modifier.drawWithCache {
            val corner = CornerRadius(radius.toPx(), radius.toPx())
            onDrawBehind {
                drawRoundRect(color = accent, cornerRadius = corner, style = Stroke(width = 1.4.dp.toPx()))
            }
        },
    )
}

@Composable
internal fun Modifier.abyssControl(
    radius: Dp = AbyssControlRadius,
    primary: Boolean = false,
    selected: Boolean = false,
    destructive: Boolean = false,
    strongDestructive: Boolean = false,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val strong = primary || selected
    val top: Color
    val mid: Color
    val bottom: Color
    val innerRim: Color
    val outerGlow: Color
    val topGlow: Color
    val botGlow: Color
    when {
        destructive -> {
            if (strongDestructive) {
                top = Color(0xFF963258)
                mid = Color(0xFF70284A)
                bottom = Color(0xFF4A1830)
                innerRim = Color(0xFFF3BDD4).copy(alpha = 0.72f)
                outerGlow = Color(0xFFB54476).copy(alpha = 0.26f)
            } else if (dark) {
                top = Color(0xFF5D213B).copy(alpha = 0.90f)
                mid = Color(0xFF3F1528).copy(alpha = 0.92f)
                bottom = Color(0xFF280D1A).copy(alpha = 0.94f)
                innerRim = Color(0xFFDF8BAE).copy(alpha = 0.56f)
                outerGlow = Color(0xFFA63E6B).copy(alpha = 0.16f)
            } else {
                top = Color(0xFFFDF2F6)
                mid = Color(0xFFF6DCE7)
                bottom = Color(0xFFEBBECE)
                innerRim = colors.error.copy(alpha = 0.62f)
                outerGlow = Color(0xFFB8456A).copy(alpha = 0.10f)
            }
            topGlow = Color(0xFFFFD8E8).copy(alpha = if (dark) 0.16f else 0.34f)
            botGlow = Color(0xFFC25E8A).copy(alpha = 0.16f)
        }
        strong -> {
            if (dark) {
                top = Color(0xFF6B73F0)
                mid = Color(0xFF5058D8)
                bottom = Color(0xFF373EA8)
                innerRim = Color(0xFFC6CCFF).copy(alpha = 0.76f)
                outerGlow = Color(0xFF7F88FF).copy(alpha = 0.28f)
            } else {
                top = Color(0xFF767EF0)
                mid = Color(0xFF5860DD)
                bottom = Color(0xFF424AB8)
                innerRim = Color(0xFFDADFFF).copy(alpha = 0.80f)
                outerGlow = Color(0xFF5E66DE).copy(alpha = 0.20f)
            }
            topGlow = Color.White.copy(alpha = if (dark) 0.20f else 0.30f)
            botGlow = Color(0xFF9EA6FF).copy(alpha = 0.20f)
        }
        else -> {
            if (dark) {
                top = Color(0xFF1E2258).copy(alpha = 0.90f)
                mid = Color(0xFF131642).copy(alpha = 0.88f)
                bottom = Color(0xFF0A0C28).copy(alpha = 0.92f)
                innerRim = Color(0xFF8891E8).copy(alpha = 0.50f)
                outerGlow = Color(0xFF6870EA).copy(alpha = 0.16f)
            } else {
                top = Color(0xFFFFFFFF)
                mid = Color(0xFFECEDFF)
                bottom = Color(0xFFD8DCFC)
                innerRim = Color(0xFF646DC8).copy(alpha = 0.58f)
                outerGlow = Color(0xFF646DC8).copy(alpha = 0.10f)
            }
            topGlow = Color(0xFFA8B0FF).copy(alpha = if (dark) 0.16f else 0.32f)
            botGlow = Color(0xFF8A92FF).copy(alpha = if (dark) 0.14f else 0.16f)
        }
    }
    return abyssBox(
        radius = radius,
        top = top,
        mid = mid,
        bottom = bottom,
        outerGlow = outerGlow,
        innerRim = innerRim,
        topGlow = topGlow,
        botGlow = botGlow,
        scanAlpha = if (dark) 0.03f else 0.015f,
        alpha = 1f,
    )
}

@Composable
internal fun Modifier.abyssFrame(
    radius: Dp = AbyssPanelRadius,
    accent: Color? = null,
): Modifier {
    val dark = MaterialTheme.colorScheme.background.luminance() < .45f
    val outerGlow = if (dark) Color(0xFF6E77FF).copy(alpha = 0.22f) else Color(0xFF545DD4).copy(alpha = 0.14f)
    val innerRim = accent ?: if (dark) Color(0xFFA8B0FF).copy(alpha = 0.44f) else Color(0xFF646DC8).copy(alpha = 0.42f)
    val strokeWidth = if (accent != null) 1.4.dp else 1.dp
    return drawWithCache {
        val r = radius.toPx()
        val corner = CornerRadius(r, r)
        val inset = 0.75.dp.toPx()
        val halo = 1.5.dp.toPx()
        onDrawWithContent {
            drawContent()
            drawRoundRect(
                color = outerGlow,
                topLeft = Offset(-halo * 0.5f, -halo * 0.5f),
                size = Size(size.width + halo, size.height + halo),
                cornerRadius = CornerRadius(r + halo * 0.5f, r + halo * 0.5f),
                style = Stroke(width = halo),
            )
            if (size.width > inset * 2f && size.height > inset * 2f) {
                val innerRadius = (r - inset).coerceAtLeast(0f)
                drawRoundRect(
                    color = innerRim,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    cornerRadius = CornerRadius(innerRadius, innerRadius),
                    style = Stroke(width = strokeWidth.toPx()),
                )
            }
        }
    }
}

@Composable
internal fun AbyssActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    destructive: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val contentColor = when {
        primary -> Color(0xFFF4F5FF)
        destructive -> if (dark) Color(0xFFFFD4E3) else colors.error
        dark -> Color(0xFFEEF0FF)
        else -> colors.onSurface
    }
    Row(
        modifier
            .heightIn(min = 34.dp)
            .graphicsLayer { alpha = if (enabled) 1f else .45f }
            .clip(RoundedCornerShape(AbyssControlRadius))
            .abyssControl(radius = AbyssControlRadius, primary = primary, destructive = destructive)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}
