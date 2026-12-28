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

internal val AeroPanelRadius = 6.dp
internal val AeroControlRadius = 5.dp

private fun Modifier.aeroBox(
    radius: Dp,
    top: Color,
    mid: Color,
    bottom: Color,
    outer: Color,
    inner: Color,
    sheen: Color,
    cut: Color,
    streak: Color,
    drawHeadline: Boolean,
    drawCut: Boolean,
    alpha: Float,
): Modifier = graphicsLayer { this.alpha = alpha }.then(
    Modifier.drawWithCache {
        val corner = CornerRadius(radius.toPx(), radius.toPx())
        val w = size.width
        val h = size.height
        val outline = 1.dp.toPx()
        val inset = 1.dp.toPx()
        onDrawBehind {
            if (w <= 0f || h <= 0f) return@onDrawBehind
            val box = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, corner, corner, corner, corner)) }
            clipPath(box) {
                drawRect(Brush.verticalGradient(listOf(top, mid, bottom), startY = 0f, endY = h))
                val glossHeight = (h * if (drawCut) 0.48f else 0.42f).coerceAtLeast(1f)
                drawRect(
                    Brush.verticalGradient(
                        listOf(sheen, Color.White.copy(alpha = sheen.alpha * 0.16f), Color.Transparent),
                        startY = 0f,
                        endY = glossHeight,
                    ),
                    size = Size(w, glossHeight),
                )
                if (streak.alpha > 0.001f) {
                    val ribbon = Path().apply {
                        moveTo(-w * 0.18f, h * 0.10f)
                        lineTo(w * 0.20f, 0f)
                        lineTo(w * 0.54f, 0f)
                        lineTo(w * 0.02f, h)
                        lineTo(-w * 0.28f, h)
                        close()
                    }
                    drawPath(ribbon, streak)
                    val thin = Path().apply {
                        moveTo(w * 0.40f, 0f)
                        lineTo(w * 0.49f, 0f)
                        lineTo(w * 0.27f, h)
                        lineTo(w * 0.18f, h)
                        close()
                    }
                    drawPath(thin, streak.copy(alpha = streak.alpha * 0.55f))
                }
                if (drawCut) {
                    drawLine(
                        cut,
                        Offset(radius.toPx(), glossHeight),
                        Offset((w - radius.toPx()).coerceAtLeast(0f), glossHeight),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                if (drawHeadline && h > 34.dp.toPx()) {
                    val strip = 24.dp.toPx()
                    drawRect(Color(0xFF3F8FE6).copy(alpha = 0.13f), size = Size(w, strip))
                    drawLine(
                        Color(0xFFC7EEFF).copy(alpha = 0.32f),
                        Offset(radius.toPx() + 6.dp.toPx(), strip),
                        Offset((w - radius.toPx() - 6.dp.toPx()).coerceAtLeast(0f), strip),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
            drawRoundRect(color = outer, cornerRadius = corner, style = Stroke(width = outline))
            if (w > inset * 2f && h > inset * 2f) {
                val innerRadius = (radius.toPx() - inset).coerceAtLeast(0f)
                drawRoundRect(
                    color = inner,
                    topLeft = Offset(inset, inset),
                    size = Size(w - inset * 2f, h - inset * 2f),
                    cornerRadius = CornerRadius(innerRadius, innerRadius),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }
    },
)

@Composable
internal fun Modifier.aeroPanel(
    radius: Dp = AeroPanelRadius,
    inset: Boolean = false,
    accent: Color? = null,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val top: Color
    val mid: Color
    val bottom: Color
    val inner: Color
    if (inset) {
        if (dark) {
            top = Color(0xFF0A2747).copy(alpha = 0.74f)
            mid = Color(0xFF061A32).copy(alpha = 0.78f)
            bottom = Color(0xFF03101F).copy(alpha = 0.82f)
            inner = Color(0xFFB9E6FF).copy(alpha = 0.30f)
        } else {
            top = Color(0xFFFFFFFF).copy(alpha = 0.80f)
            mid = Color(0xFFEAF5FF).copy(alpha = 0.88f)
            bottom = Color(0xFFD4E9FF).copy(alpha = 0.94f)
            inner = Color.White.copy(alpha = 0.76f)
        }
    } else {
        if (dark) {
            top = Color(0xFF0C315C)
            mid = Color(0xFF071D38)
            bottom = Color(0xFF03101F)
            inner = Color(0xFFB9E6FF).copy(alpha = 0.58f)
        } else {
            top = Color(0xFFF8FCFF)
            mid = Color(0xFFE3F3FF)
            bottom = Color(0xFFC9E5FF)
            inner = Color.White.copy(alpha = 0.88f)
        }
    }
    val outer = if (dark) Color(0xFF020B18).copy(alpha = 0.96f) else Color(0xFF071C38).copy(alpha = 0.90f)
    val sheen = if (dark) Color.White.copy(alpha = if (inset) 0.08f else 0.14f)
    else Color.White.copy(alpha = if (inset) 0.36f else 0.66f)
    val streak = if (dark) Color(0xFF7FD2FF).copy(alpha = if (inset) 0.035f else 0.065f)
    else Color.White.copy(alpha = if (inset) 0.18f else 0.28f)
    val cut = Color(0xFFAEE6FF).copy(alpha = if (dark) 0.16f else 0.50f)
    val borderColor = accent ?: inner
    val base = aeroBox(
        radius = radius, top = top, mid = mid, bottom = bottom, outer = outer,
        inner = borderColor, sheen = sheen, cut = cut, streak = streak,
        drawHeadline = !inset, drawCut = false, alpha = 1f,
    )
    if (accent == null) return base
    return base.then(
        Modifier.drawWithCache {
            val corner = CornerRadius(radius.toPx(), radius.toPx())
            onDrawBehind {
                drawRoundRect(color = accent, cornerRadius = corner, style = Stroke(width = 1.6.dp.toPx()))
            }
        },
    )
}

@Composable
internal fun Modifier.aeroControl(
    radius: Dp = AeroControlRadius,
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
    val inner: Color
    when {
        destructive -> {
            if (strongDestructive) {
                top = Color(0xFFC23A44)
                mid = Color(0xFF8A1D2B)
                bottom = Color(0xFF540E18)
                inner = Color(0xFFFFC2C2).copy(alpha = 0.84f)
            } else if (dark) {
                top = Color(0xFF6A2530).copy(alpha = 0.92f)
                mid = Color(0xFF40151D).copy(alpha = 0.92f)
                bottom = Color(0xFF260B11).copy(alpha = 0.94f)
                inner = colors.error.copy(alpha = 0.72f)
            } else {
                top = Color(0xFFFFF2F2)
                mid = Color(0xFFFADCDC)
                bottom = Color(0xFFF1BEBE)
                inner = colors.error.copy(alpha = 0.70f)
            }
        }
        strong -> {
            if (dark) {
                top = Color(0xFF3186F0)
                mid = Color(0xFF1563D8)
                bottom = Color(0xFF0A3C99)
                inner = Color(0xFFB6ECFF).copy(alpha = 0.84f)
            } else {
                top = Color(0xFF55A4F8)
                mid = Color(0xFF1A6BDC)
                bottom = Color(0xFF0C4BB3)
                inner = Color(0xFFD7F3FF).copy(alpha = 0.88f)
            }
        }
        else -> {
            if (dark) {
                top = Color(0xFF17528F).copy(alpha = 0.90f)
                mid = Color(0xFF0C2E56).copy(alpha = 0.86f)
                bottom = Color(0xFF061C37).copy(alpha = 0.90f)
                inner = Color(0xFF52C4FF).copy(alpha = 0.66f)
            } else {
                top = Color(0xFFFFFFFF)
                mid = Color(0xFFEAF5FF)
                bottom = Color(0xFFC5E1FB)
                inner = Color(0xFF2870C4).copy(alpha = 0.72f)
            }
        }
    }
    val outer = if (dark) Color(0xFF020A16).copy(alpha = 0.96f) else Color(0xFF071C38).copy(alpha = 0.90f)
    val sheenAlpha = when {
        dark -> if (strong) 0.36f else 0.26f
        else -> if (strong) 0.52f else 0.62f
    }
    val sheen = Color.White.copy(alpha = sheenAlpha)
    val cut = Color(0xFFB8EEFF).copy(alpha = if (dark) 0.38f else 0.68f)
    // Subtle bottom glow is painted in the accent colour of the control.
    val bottomGlow = when {
        destructive -> colors.error
        strong -> Color(0xFF54C8FF)
        else -> if (dark) Color(0xFF4DB8FF) else Color(0xFF3B8CE0)
    }.copy(alpha = if (dark) 0.16f else 0.20f)
    val base = aeroBox(
        radius = radius, top = top, mid = mid, bottom = bottom, outer = outer,
        inner = inner, sheen = sheen, cut = cut, streak = Color.Transparent,
        drawHeadline = false, drawCut = true, alpha = 1f,
    )
    return base.then(
        Modifier.drawWithCache {
            val corner = CornerRadius(radius.toPx(), radius.toPx())
            onDrawBehind {
                val h = size.height
                val w = size.width
                val y = (h * 0.48f).coerceIn(0f, h)
                val box = Path().apply {
                    addRoundRect(RoundRect(0f, y, w, h, CornerRadius.Zero, CornerRadius.Zero, corner, corner))
                }
                clipPath(box) {
                    drawRect(
                        Brush.verticalGradient(listOf(Color.Transparent, bottomGlow), startY = y, endY = h),
                        topLeft = Offset(0f, y),
                        size = Size(w, (h - y).coerceAtLeast(0f)),
                    )
                }
            }
        },
    )
}

@Composable
internal fun Modifier.aeroFrame(
    radius: Dp = AeroPanelRadius,
    accent: Color? = null,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val outer = if (dark) Color(0xFF020B18).copy(alpha = 0.96f) else Color(0xFF071C38).copy(alpha = 0.90f)
    val inner = accent ?: if (dark) Color(0xFFB9E6FF).copy(alpha = 0.58f) else Color.White.copy(alpha = 0.88f)
    val strokeWidth = if (accent != null) 1.6.dp else 1.dp
    return drawWithCache {
        val corner = CornerRadius(radius.toPx(), radius.toPx())
        val inset = 1.dp.toPx()
        onDrawWithContent {
            drawContent()
            drawRoundRect(color = outer, cornerRadius = corner, style = Stroke(width = 1.dp.toPx()))
            if (size.width > inset * 2f && size.height > inset * 2f) {
                val innerRadius = (radius.toPx() - inset).coerceAtLeast(0f)
                drawRoundRect(
                    color = inner,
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
internal fun AeroActionButton(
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
        primary -> Color.White
        destructive -> colors.error
        dark -> Color(0xFFEAF6FF)
        else -> colors.onSurface
    }
    Row(
        modifier
            .heightIn(min = 34.dp)
            .graphicsLayer { alpha = if (enabled) 1f else .45f }
            .clip(RoundedCornerShape(6.dp))
            .aeroControl(radius = 6.dp, primary = primary, destructive = destructive)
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
