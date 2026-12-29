package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.com.tmlpocket.R
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
internal fun FlowSettingsButton(ui: LauncherUi) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.size(44.dp)) {
        Icon(painterResource(R.drawable.launcher_sliders), ui.t("Customize Gradient"), Modifier.size(18.dp))
    }
    if (open) FlowSettingsDialog(ui) { open = false }
}

@Composable
internal fun FlowSettingsDialog(ui: LauncherUi, onDismiss: () -> Unit) {
    val saved = remember { FlowSettings.read(ui.preferences) }
    var speed by rememberSaveable { mutableIntStateOf(saved.speed) }
    var fade by rememberSaveable { mutableIntStateOf(saved.fade) }
    var palette by rememberSaveable { mutableStateOf(saved.palette.toTypedArray()) }
    var slot by rememberSaveable { mutableIntStateOf(0) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < .4f
    val defaults = remember(dark) { flowDefaults(dark) }
    fun rgb(i: Int) = palette[i].removePrefix("#").toIntOrNull(16) ?: (defaults[i].toArgb() and 0xffffff)
    val draft = FlowSettings(speed, fade, palette.toList())
    LauncherAlertDialog(onDismissRequest = onDismiss, title = { Text(ui.t("Customize Gradient")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LiquidBackdrop(dark, draft, Modifier.fillMaxWidth().height(64.dp).clip(MaterialTheme.shapes.small), shareWithGlass = false)
            FlowSlider(ui.t("Flow Speed"), speed, 200) { speed = it }
            FlowSlider(ui.t("Fade Amount"), fade, 100) { fade = it }
            Text(ui.t("Gradient Colors"))
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                palette.indices.forEach { i ->
                    val name = "${ui.t("Gradient Colors")} ${i + 1}"
                    Box(Modifier.size(44.dp).clip(CircleShape).selectable(selected = i == slot, role = Role.RadioButton) { slot = i }
                        .semantics { contentDescription = name }.padding(5.dp)
                        .background(Color(0xff000000.toInt() or rgb(i)), CircleShape)
                        .border(if (slot == i) 3.dp else 1.dp, if (slot == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
                }
            }
            Text("${slot + 1} · #%06X".format(rgb(slot)))
            listOf("R", "G", "B").forEachIndexed { index, label ->
                val shift = 16 - index * 8
                FlowSlider(label, (rgb(slot) shr shift) and 255, 255, "") { v ->
                    val next = (rgb(slot) and (255 shl shift).inv()) or (v shl shift)
                    palette = palette.copyOf().also { it[slot] = "#%06X".format(next) }
                }
            }
            TextButton(onClick = { speed = 100; fade = 0; palette = Array(4) { "" } }) { Text(ui.t("Restore defaults")) }
        }
    }, dismissButton = { LauncherButton(onClick = onDismiss) { Text(ui.t("Cancel")) } }, confirmButton = {
        LauncherButton(onClick = {
            val patch = JSONObject().put("glassFlowSpeed", speed).put("glassFlowFade", fade)
            palette.forEachIndexed { i, hex -> patch.put("glassFlowColor$i", hex) }
            ui.run { ui.request("settings.save", params("preferences" to patch)); onDismiss() }
        }) { Text(ui.t("OK")) }
    })
}

@Composable
private fun FlowSlider(label: String, value: Int, max: Int, unit: String = "%", change: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Slider(value.toFloat(), { change(it.roundToInt()) }, Modifier.weight(1f).semantics { contentDescription = label }, valueRange = 0f..max.toFloat())
        Text("$value$unit", style = MaterialTheme.typography.labelSmall)
    }
}
