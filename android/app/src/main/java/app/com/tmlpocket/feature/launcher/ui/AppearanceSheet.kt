package app.com.tmlpocket.feature.launcher.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.feature.settings.LauncherAppIcon
import app.com.tmlpocket.core.ui.LauncherFont
import app.com.tmlpocket.feature.launcher.LoadingArtwork
import app.com.tmlpocket.feature.launcher.LoadingAudio
import app.com.tmlpocket.feature.launcher.LoadingMusicPlayer
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AppearanceSheet(ui: LauncherUi, sheet: String, close: () -> Unit) {
    val title = when (sheet) {
        "font" -> "Launcher font"
        "icon" -> "TMLP Icon"
        else -> "Loading screen customization"
    }
    SettingsSheet(ui, title, "", close) {
        when (sheet) {
            "font" -> LauncherFontSettings(ui)
            "icon" -> LauncherAppIconSettings(ui)
            else -> LoadingCustomizationSettings(ui)
        }
    }
}

@Composable
private fun Toggle(ui: LauncherUi, title: String, checked: Boolean, change: (Boolean)->Unit) {
    SettingsRow(ui,title) { LauncherSwitch(checked,onCheckedChange = change) }
}

@Composable
private fun SettingToggle(ui: LauncherUi, key: String, title: String, default: Boolean = false) =
    Toggle(ui, title, ui.preferences.optBoolean(key, default)) { ui.save(key, it) }


@Composable
private fun LauncherFontSettings(ui: LauncherUi) {
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    val hasCustomFont = remember(ui.launcherFontVersion) { LauncherFont.custom(context).isFile }
    val selectedFont = ui.preferences.optString("launcherFont", "system")

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            ui.run {
                try {
                    withContext(Dispatchers.IO) { LauncherFont.import(context, uri) }
                    ui.launcherFontVersion++
                    ui.save("launcherFont", "custom")
                    ui.notify(ui.t("Custom font applied"))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: LauncherFont.InvalidFile) {
                    ui.notify(ui.t(error.messageKey))
                } catch (_: Exception) {
                    ui.notify(ui.t("Failed to import font file"))
                } finally {
                    busy = false
                }
            }
        }
    }

    val options = buildMap {
        put("system", "System default")
        put("sans", "Sans-serif")
        put("serif", "Serif")
        put("mono", "Monospace")
        put("cursive", "Cursive")
        if (hasCustomFont) put("custom", "Custom font")
    }
    Choice(ui, "Launcher font", if (selectedFont == "custom" && !hasCustomFont) "system" else selectedFont, options) {
        ui.save("launcherFont", it)
    }
    SettingsRow(ui, "Import custom font", "Supports TTF / OTF font files and applies immediately across the launcher UI.") {
        TextButton(
            enabled = !busy,
            onClick = { fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")) },
        ) {
            Text(ui.t("Choose TTF/OTF"))
        }
        if (hasCustomFont) {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (LauncherFont.clear(context)) {
                        ui.launcherFontVersion++
                        if (selectedFont == "custom") ui.save("launcherFont", "system")
                    } else {
                        ui.notify(ui.t("Could not clear custom font"))
                    }
                },
            ) {
                Text(ui.t("Reset font"))
            }
        }
    }
}

@Composable
private fun LauncherAppIconSettings(ui: LauncherUi) {
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    val selectedPreset = LauncherAppIcon.resolvePreset(ui.preferences.optString("launcherIcon", ""))
    val hasCustomIcon = remember(ui.launcherIconVersion) { LauncherAppIcon.custom(context).isFile }

    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            ui.run {
                try {
                    withContext(Dispatchers.IO) { LauncherAppIcon.importCustom(context, uri) }
                    ui.launcherIconVersion++
                    ui.notify(ui.t("Custom icon updated"))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: LauncherAppIcon.InvalidFile) {
                    ui.notify(ui.t(error.messageKey))
                } catch (_: Exception) {
                    ui.notify(ui.t("Failed to import icon file"))
                } finally {
                    busy = false
                }
            }
        }
    }

    val presetChoices = linkedMapOf(
        LauncherAppIcon.CLASSIC to "Classic (Monochrome)",
        LauncherAppIcon.PREVIEW to "Preview (Color)",
    )
    Choice(
        ui = ui,
        label = "TMLP Icon",
        value = selectedPreset,
        choices = presetChoices,
        before = { LauncherAppIconBadge(ui, Modifier.size(34.dp)) },
    ) { chosen ->
        ui.save("launcherIcon", chosen)
        val ok = LauncherAppIcon.applyLauncherAlias(context, chosen)
        ui.launcherIconVersion++
        ui.notify(ui.t(if (ok) "App icon switched; home-screen icon will refresh shortly" else "Failed to switch app icon"))
    }
    SettingsRow(ui, "Custom in-app icon", "Supports PNG / JPEG / WebP for the launcher badge and in-game floating tools button.") {
        TextButton(
            enabled = !busy,
            onClick = { iconPicker.launch(arrayOf("image/png", "image/jpeg", "image/webp")) },
        ) {
            Text(ui.t("Choose an image"))
        }
        if (hasCustomIcon) {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (LauncherAppIcon.clearCustom(context)) {
                        ui.launcherIconVersion++
                        ui.notify(ui.t("Default icon restored"))
                    } else {
                        ui.notify(ui.t("Could not clear custom icon"))
                    }
                },
            ) {
                Text(ui.t("Reset icon"))
            }
        }
    }
}

@Composable
private fun LoadingCustomizationSettings(ui: LauncherUi) {
    val context = LocalContext.current
    val p = ui.preferences
    var audioBusy by remember { mutableStateOf(false) }
    var previewPlayer by remember { mutableStateOf<LoadingMusicPlayer?>(null) }
    val hasCustomAudio = remember(ui.loadingAudioVersion) { LoadingAudio.custom(context).isFile }
    val hasBgVideoAudio = remember(ui.loadingBackgroundVersion, p) {
        p.optBoolean("loadingBackgroundVideoAudio", false) && LoadingArtwork.isCustomVideo(context, background = true)
    }

    DisposableEffect(Unit) {
        onDispose {
            previewPlayer?.releaseNow()
            previewPlayer = null
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            previewPlayer?.releaseNow()
            previewPlayer = null
            audioBusy = true
            ui.run {
                try {
                    withContext(Dispatchers.IO) { LoadingAudio.import(context, uri) }
                    ui.loadingAudioVersion++
                    ui.notify(ui.t("Custom loading music saved"))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: LoadingAudio.InvalidFile) {
                    ui.notify(ui.t(error.messageKey))
                } catch (_: Exception) {
                    ui.notify(ui.t("Could not save loading music"))
                } finally {
                    audioBusy = false
                }
            }
        }
    }

    val orbitStyle = p.optString("loadingOrbitStyle", "classic")
    val orbitSpeed = p.optString("loadingOrbitSpeed", "normal")
    val orbitIcons = p.optInt("loadingOrbitIcons", 8).coerceIn(4, 12)
    val savedOrbitScale = p.optInt("loadingOrbitScale", 100).coerceIn(75, 135)
    var dragOrbitScale by remember(savedOrbitScale) { mutableStateOf<Int?>(null) }
    val effectiveOrbitScale = dragOrbitScale ?: savedOrbitScale

    val savedArtworkScale = p.optInt("loadingArtworkScale", 100).coerceIn(50, 160)
    var dragArtworkScale by remember(savedArtworkScale) { mutableStateOf<Int?>(null) }
    val effectiveArtworkScale = dragArtworkScale ?: savedArtworkScale

    val savedMusicVol = p.optInt("loadingMusicVolume", 75).coerceIn(0, 100)
    var dragMusicVol by remember(savedMusicVol) { mutableStateOf<Int?>(null) }
    val effectiveMusicVol = dragMusicVol ?: savedMusicVol

    SettingsHeading(ui.t("Loading screen customization"))

    // Custom loading background music (MP3 / MP4 / OGG / M4A / WAV)
    SettingsRow(ui, "Custom loading music", "Loop a custom MP3, MP4 (audio track), OGG, M4A, or WAV during launch & mod reload.") {
        TextButton(
            enabled = !audioBusy,
            onClick = { audioPicker.launch(arrayOf("audio/*", "video/mp4")) },
        ) {
            Text(ui.t("Choose audio / MP4"))
        }
        if (hasCustomAudio) {
            TextButton(
                enabled = !audioBusy,
                onClick = {
                    val active = previewPlayer
                    if (active != null) {
                        active.releaseNow()
                        previewPlayer = null
                    } else {
                        previewPlayer = LoadingMusicPlayer(context, effectiveMusicVol / 100f)
                    }
                },
            ) {
                Text(ui.t(if (previewPlayer != null) "Stop" else "Listen"))
            }
            TextButton(
                enabled = !audioBusy,
                onClick = {
                    previewPlayer?.releaseNow()
                    previewPlayer = null
                    if (LoadingAudio.custom(context).delete()) ui.loadingAudioVersion++
                    else ui.notify(ui.t("Could not remove loading music"))
                },
            ) {
                Text(ui.t("Clear music"))
            }
        }
    }

    if (hasCustomAudio || hasBgVideoAudio) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(ui.t("Loading music volume"), fontSize = 13.sp)
                Text("$effectiveMusicVol%", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = effectiveMusicVol.toFloat(),
                onValueChange = {
                    val v = it.roundToInt().coerceIn(0, 100)
                    dragMusicVol = v
                    previewPlayer?.setVolume(v / 100f)
                },
                onValueChangeFinished = {
                    dragMusicVol?.let { ui.save("loadingMusicVolume", it) }
                    dragMusicVol = null
                },
                valueRange = 0f..100f,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    SettingToggle(ui, "loadingMuteGameMusic", "Mute tModLoader music while loading", true)

    if (p.optBoolean("loadingAnimationEnabled", true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(ui.t("Loading animation size"), fontSize = 13.sp)
                Text("$effectiveArtworkScale%", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = effectiveArtworkScale.toFloat(),
                onValueChange = { dragArtworkScale = it.roundToInt().coerceIn(50, 160) },
                onValueChangeFinished = {
                    dragArtworkScale?.let { ui.save("loadingArtworkScale", it) }
                    dragArtworkScale = null
                },
                valueRange = 50f..160f,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    Choice(
        ui,
        "Mod icon orbit style",
        orbitStyle,
        mapOf(
            "classic" to "Classic Orbit",
            "ophanim2" to "3D Ophanim (2 Rings)",
            "ophanim3" to "3D Ophanim (3 Rings)",
            "off" to "Do not show",
        ),
    ) { ui.save("loadingOrbitStyle", it) }

    if (orbitStyle != "off") {
        Choice(
            ui,
            "Orbit speed",
            orbitSpeed,
            mapOf("slow" to "Slow", "normal" to "Standard", "fast" to "Very fast"),
        ) { ui.save("loadingOrbitSpeed", it) }

        Choice(
            ui,
            "Orbiting mod count",
            orbitIcons.toString(),
            mapOf("4" to "4", "6" to "6", "8" to "8", "10" to "10", "12" to "12"),
        ) { ui.save("loadingOrbitIcons", it.toIntOrNull() ?: 8) }

        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(ui.t("Orbit ring size"), fontSize = 13.sp)
                Text("$effectiveOrbitScale%", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = effectiveOrbitScale.toFloat(),
                onValueChange = { dragOrbitScale = it.roundToInt().coerceIn(75, 135) },
                onValueChangeFinished = {
                    dragOrbitScale?.let { ui.save("loadingOrbitScale", it) }
                    dragOrbitScale = null
                },
                valueRange = 75f..135f,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SettingToggle(ui, "loadingRingGlow", "Ring glow & celestial nodes", true)
    }

    SettingToggle(ui, "loadingShowStages", "5-stage milestone progress bar", true)
    SettingToggle(ui, "loadingShowTimer", "Show elapsed loading timer", true)
    LoadingBarColorSettings(ui)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoadingBarColorSettings(ui: LauncherUi) {
    val p = ui.preferences
    val startHex = p.optString("loadingBarColor", "")
    val endHex = p.optString("loadingBarColorEnd", "")
    var pickerOpen by remember { mutableStateOf(false) }

    val presets = listOf(
        Triple("Theme default", "", ""),
        Triple("Sakura", "#ff8ec7", "#60d5ff"),
        Triple("Ocean", "#3b82f6", "#22d3ee"),
        Triple("Emerald", "#10b981", "#a3e635"),
        Triple("Solar Gold", "#f59e0b", "#fde047"),
        Triple("Crimson", "#ef4444", "#fb923c"),
        Triple("Amethyst", "#8b5cf6", "#ec4899"),
    )

    val previewColors = run {
        val c1 = LoadingUiConfig.parseHexColorOrNull(startHex)
        val c2 = LoadingUiConfig.parseHexColorOrNull(endHex) ?: c1?.let { androidx.compose.ui.graphics.lerp(it, Color.White, 0.30f) }
        if (c1 != null && c2 != null) listOf(c1, c2)
        else listOf(Color(0xFFFF8EC7), Color(0xFFA78BFA), Color(0xFF60D5FF))
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(ui.t("Loading bar color"), fontSize = 13.sp)
                Text(
                    if (startHex.isEmpty()) ui.t("Following active theme gradient") else "$startHex → ${endHex.ifEmpty { ui.t("Auto highlight") }}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                Modifier
                    .width(72.dp)
                    .height(10.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Brush.horizontalGradient(previewColors))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp)),
            )
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (label, sHex, eHex) ->
                val selected = startHex.equals(sHex, ignoreCase = true) && endHex.equals(eHex, ignoreCase = true)
                val dotColor = LoadingUiConfig.parseHexColorOrNull(sHex) ?: MaterialTheme.colorScheme.primary
                LauncherButton(
                    selected = selected,
                    onClick = {
                        ui.run {
                            ui.request(
                                "settings.save",
                                params("preferences" to params("loadingBarColor" to sHex, "loadingBarColorEnd" to eHex)),
                            )
                        }
                    },
                ) {
                    if (sHex.isNotEmpty()) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
                    }
                    Text(ui.t(label), fontSize = 12.sp)
                }
            }
            LauncherButton(onClick = { pickerOpen = true }) {
                Text(ui.t("Custom RGB"), fontSize = 12.sp)
            }
        }
    }

    if (pickerOpen) {
        LoadingBarColorDialog(
            ui = ui,
            initialStartHex = startHex.ifEmpty { "#ff8ec7" },
            initialEndHex = endHex.ifEmpty { "#60d5ff" },
            onDismiss = { pickerOpen = false },
            onConfirm = { sHex, eHex ->
                pickerOpen = false
                ui.run {
                    ui.request(
                        "settings.save",
                        params("preferences" to params("loadingBarColor" to sHex, "loadingBarColorEnd" to eHex)),
                    )
                }
            },
        )
    }
}

@Composable
private fun LoadingBarColorDialog(
    ui: LauncherUi,
    initialStartHex: String,
    initialEndHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    fun hexToRgb(hex: String, fallback: Int): Int =
        hex.removePrefix("#").toIntOrNull(16)?.and(0xFFFFFF) ?: fallback

    var editingEnd by remember { mutableStateOf(false) }
    var startRgb by rememberSaveable { mutableIntStateOf(hexToRgb(initialStartHex, 0xFF8EC7)) }
    var endRgb by rememberSaveable { mutableIntStateOf(hexToRgb(initialEndHex, 0x60D5FF)) }
    val activeRgb = if (editingEnd) endRgb else startRgb
    val startHex = "#%06x".format(startRgb)
    val endHex = "#%06x".format(endRgb)

    LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ui.t("Custom progress bar gradient")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFF000000.toInt() or startRgb),
                                    Color(0xFF000000.toInt() or endRgb),
                                )
                            )
                        )
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LauncherButton(selected = !editingEnd, onClick = { editingEnd = false }, modifier = Modifier.weight(1f)) {
                        Text("${ui.t("Start")} $startHex", fontSize = 12.sp)
                    }
                    LauncherButton(selected = editingEnd, onClick = { editingEnd = true }, modifier = Modifier.weight(1f)) {
                        Text("${ui.t("End")} $endHex", fontSize = 12.sp)
                    }
                }
                listOf("R", "G", "B").forEachIndexed { index, label ->
                    val shift = 16 - index * 8
                    val channel = (activeRgb shr shift) and 255
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(label, fontSize = 12.sp, modifier = Modifier.width(16.dp))
                        Slider(
                            value = channel.toFloat(),
                            onValueChange = { v ->
                                val next = (activeRgb and (255 shl shift).inv()) or (v.roundToInt().coerceIn(0, 255) shl shift)
                                if (editingEnd) endRgb = next else startRgb = next
                            },
                            valueRange = 0f..255f,
                            modifier = Modifier.weight(1f),
                        )
                        Text("$channel", fontSize = 11.sp, modifier = Modifier.width(28.dp))
                    }
                }
            }
        },
        dismissButton = { LauncherButton(onClick = onDismiss) { Text(ui.t("Cancel")) } },
        confirmButton = { LauncherButton(onClick = { onConfirm(startHex, endHex) }) { Text(ui.t("OK")) } },
    )
}
