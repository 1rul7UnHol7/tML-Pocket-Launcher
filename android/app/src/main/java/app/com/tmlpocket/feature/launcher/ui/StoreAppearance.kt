package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

internal val steamBlue = Color(0xff66c0f4)
private val steamPanel = Color(0xff192634)
private val steamText = Color(0xffd6dce4)
private val steamMuted = Color(0xffa0afbf)
private val steamTheme =
    darkColorScheme(
        primary = steamBlue,
        surface = steamPanel,
        onSurface = steamText,
        onSurfaceVariant = steamMuted,
        error = Color(0xffffb5ac),
    )

// Paths from the original launcher's icon sprite, in its 24-unit coordinate space.
private val storeIcons =
    mapOf(
            "folder" to "M3 5h6l2 2h10v12H3z",
            "cloud" to "M6 18H5a4 4 0 0 1 -1 -7.87A7 7 0 0 1 17.7 9a4.5 4.5 0 0 1 .3 9h-1M12 10v10m-3.5 -3.5L12 20l3.5 -3.5",
            "refresh" to "M20 8a8 8 0 1 0 0 8M20 3v5h-5",
            "card-grid" to "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z",
            "compact-list" to "M3 5h2M9 5h12M3 12h2M9 12h12M3 19h2M9 19h12",
            "download" to "M12 3v12m-5-5 5 5 5-5M4 16v5h16v-5",
            "lock" to
                "M7 10h10q2 0 2 2v7q0 2 -2 2H7q-2 0 -2 -2v-7q0 -2 2 -2zM8 10V7a4 4 0 0 1 8 0v3m-4 5v2",
            "search" to "M17 10.5a6.5 6.5 0 1 1 -13 0a6.5 6.5 0 1 1 13 0zM16 16l5 5",
            "sliders" to "M4 3v18M12 3v18M20 3v18M1 8h6m2 8h6m2-10h6",
            "close" to "m6 6 12 12M6 18 18 6",
            "mod" to "M3 4h18v16H3zM3 10h18M12 10v10",
            "wallpaper" to "M12 17v4M8 21h8m-7-4 6.1-6.1a2 2 0 0 1 2.81.01L22 15M2 3h20v14H2z",
            "user" to "M16 8a4 4 0 1 1 -8 0a4 4 0 1 1 8 0zM4 21v-2a8 8 0 0 1 16 0v2",
        )
        .mapValues { PathParser().parsePathString(it.value).toPath() }

@Composable
internal fun StoreIcon(
    name: String,
    modifier: Modifier = Modifier.size(18.dp),
    label: String? = null,
    color: Color = LocalContentColor.current,
) {
    Canvas(modifier.semantics { if (label != null) contentDescription = label }) {
        val unit = size.minDimension / 24f
        scale(unit, unit, androidx.compose.ui.geometry.Offset.Zero) {
            storeIcons[name]?.let {
                drawPath(
                    it,
                    color,
                    style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}

@Composable
internal fun StoreDialog(
    ui: LauncherUi,
    title: String,
    close: () -> Unit,
    gog: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    LauncherPopup(
        onDismissRequest = close,
        kind = if (gog) LauncherPopupKind.Gog else LauncherPopupKind.Modal,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                when (LocalLauncherSkin.current) {
                    "aero" -> AeroActionButton(
                        onClick = close,
                        modifier = Modifier.size(36.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        StoreIcon("close", label = ui.t("Close"))
                    }
                    "abyss" -> AbyssActionButton(
                        onClick = close,
                        modifier = Modifier.size(36.dp),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        StoreIcon("close", label = ui.t("Close"))
                    }
                    else -> IconButton(onClick = close, modifier = Modifier.size(36.dp)) {
                        StoreIcon("close", label = ui.t("Close"))
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun StoreAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val skin = LocalLauncherSkin.current
    val liquid = skin == "liquid"
    if (skin == "aero" || skin == "abyss") {
        LauncherButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            highlighted = primary,
            contentPadding = PaddingValues(horizontal = if (primary) 14.dp else 10.dp, vertical = 4.dp),
            content = content,
        )
    } else {
        val radius = if (liquid) 22.dp else 9.dp
        val shape = if (liquid) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(radius)
        val surface =
            if (liquid)
                modifier
                    .launcherGlass(if (primary) GlassRole.Selected else GlassRole.Control, radius, capsule = true)
                    .then(if (enabled) Modifier.launcherGlassPress(radius, capsule = true) else Modifier)
            else modifier
        if (primary && !liquid) {
            Button(onClick, surface, enabled = enabled, shape = shape, content = content)
        } else {
            OutlinedButton(
                onClick,
                surface,
                enabled = enabled,
                shape = shape,
                border = if (liquid) null else ButtonDefaults.outlinedButtonBorder(enabled),
                contentPadding = PaddingValues(horizontal = if (liquid) 14.dp else 10.dp, vertical = 4.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun StoreCard(content: @Composable ColumnScope.() -> Unit) {
    val skin = LocalLauncherSkin.current
    val liquid = skin == "liquid"
    val aero = skin == "aero"
    val abyss = skin == "abyss"
    val radius = if (liquid) 24.dp else if (aero) 6.dp else if (abyss) AbyssPanelRadius else 12.dp
    val shape = if (liquid) GlassSquircleShape(radius) else RoundedCornerShape(radius)
    Surface(
        modifier = Modifier.fillMaxWidth().then(
            when {
                liquid -> Modifier.launcherGlass(GlassRole.Panel, radius)
                aero -> Modifier.aeroPanel(radius)
                abyss -> Modifier.abyssPanel(radius)
                else -> Modifier
            }
        ),
        color = if (liquid || aero || abyss) Color.Transparent else MaterialTheme.colorScheme.surface,
        shape = shape,
        border = if (liquid || aero || abyss) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(content = content)
    }
}

internal val gogColors = steamTheme.copy(background = Color(0xff181f29), surfaceVariant = Color(0xff303945), onBackground = steamText)
