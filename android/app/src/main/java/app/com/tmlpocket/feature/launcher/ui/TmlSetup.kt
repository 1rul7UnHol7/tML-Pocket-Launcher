package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.core.ui.launcherColors
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

@Composable
internal fun TmlSetupFrame(modifier: Modifier, content: @Composable () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < .45f
    val shape = RoundedCornerShape(6.dp)
    CompositionLocalProvider(LocalLauncherSkin provides "tml") {
        MaterialTheme(colorScheme = launcherColors("tml", dark),
            shapes = Shapes(small = shape, medium = shape, large = shape, extraLarge = shape)) {
            val colors = MaterialTheme.colorScheme
            CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                Box(modifier.tmlRim(shape).clip(shape).background(colors.surface).border(2.dp, colors.outline, shape).padding(2.dp)) {
                    content()
                }
            }
        }
    }
}

@Composable
internal fun TmlSetupHeader(ui: LauncherUi, filters: Boolean, toggle: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()
        .padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(ui.t("tModLoader versions"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        LauncherButton(onClick = toggle, selected = filters) {
            Text(ui.t("Filters"), style = MaterialTheme.typography.labelLarge)
        }
        LauncherButton(onClick = close) {
            Text(ui.t("Close"), style = MaterialTheme.typography.labelLarge)
        }
    }
    HorizontalDivider(thickness = 2.dp, color = colors.outline)
}

@Composable
internal fun TmlVersionRow(tag: String, subtitle: AnnotatedString, featured: Boolean, install: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val face = if (featured) colors.surfaceVariant else colors.surface
    Row(Modifier.fillMaxWidth().tmlRim(shape).background(face, shape)
        .border(if (featured) 2.dp else 1.dp, if (featured) colors.primary else colors.outline, shape)
        .padding(horizontal = 12.dp, vertical = if (featured) 10.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(tag, style = if (featured) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        install()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TmlInstallButton(ui: LauncherUi, tag: String, message: String, featured: Boolean, onInstall: () -> Unit) {
    var confirm by rememberSaveable(tag) { mutableStateOf(false) }
    LauncherButton(onClick = { confirm = true }, selected = featured,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)) {
        Text(ui.t("Download and install"), style = MaterialTheme.typography.labelLarge)
    }
    if (confirm) Dialog(onDismissRequest = { confirm = false }) {
        TmlSetupFrame(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("tModLoader $tag", style = MaterialTheme.typography.titleLarge)
                Text(message, style = MaterialTheme.typography.bodyLarge)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    LauncherButton(onClick = { confirm = false }) { Text(ui.t("Cancel")) }
                    LauncherButton(onClick = { confirm = false; onInstall() }, selected = true) { Text(ui.t("Download and install")) }
                }
            }
        }
    }
}
