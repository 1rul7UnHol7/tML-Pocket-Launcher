package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
internal fun WorkspaceAction(ui: LauncherUi, label: String, icon: Int, action: () -> Unit) {
    val liquid = LocalLauncherSkin.current == "liquid"
    TextButton(
        onClick = action,
        modifier = if (liquid) Modifier.launcherGlass(GlassRole.Control, 22.dp, capsule = true).launcherGlassPress(22.dp, capsule = true) else Modifier,
    ) {
        Icon(painterResource(icon), null, Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(ui.t(label), fontSize = 12.sp)
    }
}

@Composable
internal fun AppearanceCaption(ui: LauncherUi, caption: String) {
    Text(ui.t(caption), Modifier.padding(start = 22.dp, end = 22.dp, bottom = 20.dp),
        fontSize = 10.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun tintColor(hex: String, fallback: Int) = hex.removePrefix("#").takeIf { it.length == 6 }
    ?.toIntOrNull(16) ?: fallback

private fun tintGradient(hue: Color) = Brush.linearGradient(listOf(lerp(hue, Color.White, .55f), hue))

@Composable
internal fun WallpaperCards(ui: LauncherUi, background: String, busy: Boolean, choose: (String) -> Unit) {
    val compact = LocalConfiguration.current.screenWidthDp <= 480
    val colors = MaterialTheme.colorScheme
    val hue = Color(0xff000000.toInt() or tintColor(ui.preferences.optString("backgroundTint"), 0xa8bea6))
    val liquid = LocalLauncherSkin.current == "liquid"
    val thumbnail = if (background == "custom") wallpaperBitmap(ui.wallpaperVersion, 320) else null
    val gap = if (compact) 9.dp else 12.dp
    val options = if (liquid) listOf("none" to "Solid Color", "custom" to "Background Image", "video" to "Video background")
        else listOf("none" to "Solid Color", "diy" to "Custom Color", "custom" to "Background Image", "video" to "Video background")
    val effectiveBackground = if (liquid && background == "diy") "none" else background
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = if (compact) 18.dp else 22.dp).padding(bottom = 20.dp)) {
        val width = minOf((maxWidth - gap * (options.size - 1)) / options.size, 132.dp)
        val shape = if (liquid) GlassSquircleShape(18.dp) else RoundedCornerShape(10.dp)
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            options.forEach { (id, label) ->
                val selected = id == effectiveBackground
                Box(Modifier.width(width).height(if (compact) 79.dp else 88.dp)
                    .clip(shape).background(if (liquid && selected) colors.primaryContainer else colors.background)
                    .then(if (id == "diy" && !liquid) Modifier.background(tintGradient(hue)) else Modifier)
                    .border(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
                    .selectable(selected, enabled = id != "video" || !busy, role = Role.RadioButton) { choose(id) }) {
                    if (id == "custom" && thumbnail != null) {
                        Image(thumbnail.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .65f)))))
                    } else if (id == "video" || id == "custom") {
                        Icon(painterResource(R.drawable.launcher_plus), null, Modifier.align(Alignment.Center).size(20.dp))
                    }
                    Text(ui.t(if (id == "video" && busy) "Processing video…" else label),
                        Modifier.align(Alignment.BottomStart).padding(if (compact) 8.dp else 11.dp),
                        fontSize = if (compact) 10.sp else 11.sp, lineHeight = 14.sp,
                        color = when {
                            id == "custom" && thumbnail != null -> Color.White
                            id != "diy" -> colors.onSurface
                            hue.red * .299f + hue.green * .587f + hue.blue * .114f > 150f / 255 -> Color(0xff24362e)
                            else -> Color.White
                        })
                    if (selected && id in listOf("none", "diy")) {
                        Icon(painterResource(R.drawable.launcher_check), null, Modifier.align(Alignment.TopEnd)
                            .padding(8.dp).size(14.dp).background(colors.primary, CircleShape).padding(2.dp), tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TintDialog(ui: LauncherUi, glass: Boolean, close: () -> Unit) {
    val initial = tintColor(ui.preferences.optString(if (glass) "liquidTint" else "backgroundTint"), if (glass) 0x0a84ff else 0xa8bea6)
    var rgb by rememberSaveable { mutableIntStateOf(initial) }
    val hex = "#%06X".format(rgb)
    LauncherAlertDialog(close, title = { Text(ui.t(if (glass) "Glass tint" else "Custom Tint")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(ui.t(if (glass) "Adjust the RGB channels and confirm to apply the liquid glass tint." else "Adjust the red, green, and blue channels, then confirm to apply the tint to the launcher background."))
            Spacer(Modifier.fillMaxWidth().height(70.dp).background(tintGradient(Color(0xff000000.toInt() or rgb)), RoundedCornerShape(12.dp)))
            Text(hex, fontSize = 13.sp)
            listOf("R", "G", "B").forEachIndexed { index, label ->
                val shift = 16 - index * 8
                val channel = (rgb shr shift) and 255
                RangeRow(label, channel, 255, "") { value -> rgb = (rgb and (255 shl shift).inv()) or (value shl shift) }
            }
        }
    }, dismissButton = { LauncherButton(onClick = close) { Text(ui.t("Cancel")) } }, confirmButton = {
        LauncherButton(onClick = {
            val patch = if (glass) params("liquidTint" to hex.lowercase()) else params("background" to "diy", "backgroundTint" to hex.lowercase())
            ui.run { ui.request("settings.save", params("preferences" to patch)); close() }
        }) { Text(ui.t("OK")) }
    })
}

@Composable
private fun RangeRow(label: String, value: Int, max: Int, unit: String, change: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 12.sp)
        Slider(value.toFloat(), { change(it.roundToInt()) }, Modifier.weight(1f).semantics { contentDescription = label }, valueRange = 0f..max.toFloat())
        Text("$value$unit", fontSize = 11.sp)
    }
}

private val glassEnter = listOf(floatArrayOf(0f, .28f, .16f, 0f), floatArrayOf(.48f, 1.045f, 1.065f, 1f),
    floatArrayOf(.73f, .988f, .975f, 1f), floatArrayOf(1f, 1f, 1f, 1f))
private val glassExit = listOf(floatArrayOf(0f, 1f, 1f, 1f), floatArrayOf(.22f, 1.025f, 1.045f, 1f),
    floatArrayOf(.65f, .68f, .58f, .9f), floatArrayOf(1f, .18f, .10f, 0f))
private val glassEaseIn = CubicBezierEasing(.25f, .65f, .35f, 1f)
private val glassEaseOut = CubicBezierEasing(.42f, 0f, .58f, 1f)

@Composable
internal fun LiquidControls(ui: LauncherUi) {
    var open by remember { mutableStateOf(false) }
    var retained by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(IntRect.Zero) }
    val density = LocalDensity.current
    val windowHeight = LocalView.current.rootView.height
    val gap = with(density) { 8.dp.roundToPx() }
    val inset = with(density) { 10.dp.roundToPx() }
    Box(Modifier.onGloballyPositioned {
        val offset = it.positionInWindow()
        anchor = IntRect(IntOffset(offset.x.roundToInt(), offset.y.roundToInt()), it.size)
    }) {
        IconButton(onClick = { retained = true; open = true }, modifier = Modifier.size(44.dp)) {
            Icon(painterResource(R.drawable.launcher_sliders), ui.t("Adjust Liquid Glass"), Modifier.size(18.dp))
        }
        if (retained) {
            val below = windowHeight - anchor.bottom - gap - inset
            val above = anchor.top - gap - inset
            val maxHeight = with(density) { maxOf(below, above).coerceAtLeast(1).toDp() }
            var pivot by remember { mutableStateOf(TransformOrigin.Center) }
            val position = remember(gap, inset) {
                object : PopupPositionProvider {
                    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                        val roomBelow = windowSize.height - anchorBounds.bottom - gap - inset
                        val placeAbove = roomBelow < popupContentSize.height && anchorBounds.top - gap - inset > roomBelow
                        val x = (anchorBounds.right - popupContentSize.width).coerceIn(inset, (windowSize.width - popupContentSize.width - inset).coerceAtLeast(inset))
                        val y = if (placeAbove) (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(inset) else anchorBounds.bottom + gap
                        pivot = TransformOrigin((anchorBounds.center.x - x).toFloat() / popupContentSize.width.coerceAtLeast(1),
                            (anchorBounds.center.y - y).toFloat() / popupContentSize.height.coerceAtLeast(1))
                        return IntOffset(x, y)
                    }
                }
            }
            Popup(position, { open = false }, properties = PopupProperties(focusable = true)) {
                val progress = remember { Animatable(0f) }
                val animated = ui.preferences.optBoolean("motion", true)
                LaunchedEffect(open) {
                    if (animated) progress.animateTo(if (open) 1f else 0f, androidx.compose.animation.core.tween(
                        if (open) 410 else 360, easing = androidx.compose.animation.core.LinearEasing))
                    else progress.snapTo(if (open) 1f else 0f)
                    if (!open) {
                        retained = false
                    }
                }
                val shape = GlassSquircleShape(24.dp)
                Column(Modifier.width(286.dp).heightIn(max = maxHeight).graphicsLayer {
                    val t = if (open) progress.value else 1f - progress.value
                    val frames = if (open) glassEnter else glassExit
                    val index = (0 until frames.lastIndex).firstOrNull { t <= frames[it + 1][0] } ?: frames.lastIndex - 1
                    val a = frames[index]
                    val b = frames[index + 1]
                    val blend = (if (open) glassEaseIn else glassEaseOut).transform(((t - a[0]) / (b[0] - a[0])).coerceIn(0f, 1f))
                    scaleX = a[1] + (b[1] - a[1]) * blend
                    scaleY = a[2] + (b[2] - a[2]) * blend
                    alpha = a[3] + (b[3] - a[3]) * blend
                    transformOrigin = pivot
                }.clip(shape).launcherGlass(GlassRole.Popup, 24.dp).verticalScroll(rememberScrollState())) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(ui.t("Adjust Liquid Glass"), style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .4f), CircleShape).padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("clear" to "Clear Glass", "regular" to "Regular Glass").forEach { (id, label) ->
                                val active = ui.preferences.optString("liquidVariant", "clear") == id
                                Box(Modifier.weight(1f).height(36.dp).clip(CircleShape)
                                    .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                    .selectable(active, role = Role.RadioButton) { ui.save("liquidVariant", id) }, contentAlignment = Alignment.Center) {
                                    Text(ui.t(label), fontSize = 12.sp, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        listOf(Triple("liquidBlur", "Background blur", 18), Triple("liquidTransparency", "Transparency", 48)).forEach { (key, label, fallback) ->
                            val saved = ui.preferences.optInt(key, fallback)
                            var value by remember(saved) { mutableIntStateOf(saved) }
                            val title = ui.t(label)
                            Text(title, fontSize = 12.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Slider(value.toFloat(), { value = it.roundToInt() }, Modifier.weight(1f).semantics { contentDescription = title },
                                    valueRange = 0f..(if (key == "liquidBlur") 32f else 100f), onValueChangeFinished = { ui.save(key, value) })
                                Text(if (key == "liquidBlur") "$value px" else "$value%", fontSize = 11.sp)
                            }
                        }
                        TextButton(onClick = { open = false }, modifier = Modifier.align(Alignment.End)) { Text(ui.t("Close")) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActivityList(ui: LauncherUi) {
    var filter by rememberSaveable { mutableStateOf("All") }
    var confirm by remember { mutableStateOf(false) }
    val entries = ui.history.asReversed().filter { filter == "All" || it.kind == filter }
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        listOf("All", "Setup", "Tasks", "Notices").forEach { item ->
            LauncherButton(onClick = { filter = item }, selected = item == filter) { Text(ui.t(item), fontSize = 12.sp) }
        }
    }
    if (entries.isEmpty()) {
        Column(Modifier.fillMaxWidth().heightIn(min = 210.dp).padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            Icon(painterResource(R.drawable.launcher_reset), null, Modifier.size(24.dp))
            Text(if (filter == "All") ui.t("No activity yet") else ui.t("No entries for {filter}").replace("{filter}", ui.t(filter)))
            Text(ui.t("Activity from this session appears here."), fontSize = 12.sp)
        }
    }
    val formatter = remember(ui.language) { DateFormat.getTimeInstance(DateFormat.SHORT, java.util.Locale.forLanguageTag(ui.language)) }
    entries.forEach { entry ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val icon = when (entry.kind) { "Setup" -> R.drawable.launcher_sliders; "Tasks" -> R.drawable.launcher_download; else -> R.drawable.launcher_info }
            Icon(painterResource(icon), null, Modifier.size(18.dp))
            Column { Text(ui.t(entry.text), fontSize = 13.sp); Text(ui.t(entry.kind) + " · " + formatter.format(Date(entry.time)), fontSize = 11.sp) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { confirm = true }) { Text(ui.t("Clear history")) }
        SettingsBadge(ui.t("This session"))
    }
    if (confirm) LauncherAlertDialog({ confirm = false }, title = { Text(ui.t("Clear this session’s activity?")) },
        text = { Text(ui.t("This clears the activity history for this session.")) },
        dismissButton = { LauncherButton(onClick = { confirm = false }) { Text(ui.t("Cancel")) } },
        confirmButton = { LauncherButton(onClick = { ui.history.clear(); filter = "All"; confirm = false }, highlighted = true) { Text(ui.t("Clear activity")) } })
}
