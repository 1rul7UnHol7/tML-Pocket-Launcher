package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import org.json.JSONArray

@Composable
internal fun Modifier.tmlRim(shape: Shape): Modifier {
    val light = MaterialTheme.colorScheme.background.luminance() > .45f
    return this.background(if (light) Color(0x3324365c) else Color(0x80090e21), shape).padding(bottom = 2.dp)
}

@Composable
internal fun LauncherPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val skin = LocalLauncherSkin.current
    val aero = skin == "aero"
    val abyss = skin == "abyss"
    val shape = if (skin == "liquid") GlassSquircleShape(DefaultSquircleRadius) else MaterialTheme.shapes.medium
    val panel = when {
        skin == "liquid" -> Modifier.launcherGlass(GlassRole.Panel, DefaultSquircleRadius)
        aero -> Modifier.aeroPanel(radius = 6.dp)
        abyss -> Modifier.abyssPanel(radius = AbyssPanelRadius)
        else -> Modifier.background(MaterialTheme.colorScheme.surface, shape)
            .border(
                if (skin == "tml") 2.dp else 1.dp,
                if (skin == "tml" && MaterialTheme.colorScheme.background.luminance() > .45f) Color(0xff8b9bb6) else MaterialTheme.colorScheme.outline,
                shape,
            )
    }
    Column(
        modifier.then(if (skin == "tml") Modifier.tmlRim(shape) else Modifier).clip(shape)
            .then(panel).padding(if (skin == "tml") 2.dp else 0.dp),
        content = content,
    )
}

internal val quickDetails = linkedMapOf(
    "mods" to "Activation and dependencies",
    "browse" to "Browse and update",
    "packs" to "Save enabled mods",
    "patches" to "Compatibility and extensions",
    "controls" to "Controls and input",
    "hoster" to "tML Pocket Hoster",
    "storage" to "Assets and saves",
    "tasks" to "Progress and queue",
    "accounts" to "Steam / GOG",
    "logs" to "Launch and troubleshooting",
    "activity" to "Current session",
)

@Composable
internal fun ShortcutPicker(ui: LauncherUi, close: () -> Unit) {
    val narrow = LocalConfiguration.current.screenWidthDp <= 480
    val liquid = LocalLauncherSkin.current == "liquid"
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .45f
    val tools = ui.preferences.optJSONArray("quickTools")?.libraryStrings() ?: listOf("mods", "browse", "controls", "hoster")
    val draft = remember { mutableStateListOf<String>().apply { addAll(tools) } }
    var full by remember { mutableStateOf(false) }
    val saveLayout = {
        ui.run {
            ui.request("settings.save", params("preferences" to params("quickTools" to JSONArray(draft.toList()))))
            close()
            ui.notify("Home shortcuts saved.", "Setup")
        }
    }
    LauncherPopup(close, LauncherPopupKind.Sheet) {
        if (liquid) {
            val hairline = colors.onSurface.copy(alpha = if (dark) 0.12f else 0.08f)
            val cardShape = GlassSquircleShape(18.dp)
            val iconShape = GlassSquircleShape(11.dp)
            val countPillColor = if (full) colors.error.copy(alpha = if (dark) 0.24f else 0.14f)
            else colors.primary.copy(alpha = if (dark) 0.20f else 0.12f)
            val countTextColor = if (full) colors.error else colors.primary
            Column(Modifier.fillMaxSize().padding(if (narrow) 20.dp else 24.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(ui.t("Customize shortcuts"), style = MaterialTheme.typography.headlineSmall)
                        Text(ui.t("Choose four shortcuts for Home. They appear in the order you select them."), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = if (dark) 0.11f else 0.07f), CircleShape)
                            .launcherGlassPress(18.dp, capsule = true)
                            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = close),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.launcher_close), ui.t("Close"), Modifier.size(16.dp), tint = colors.onSurface)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(
                        Modifier.clip(CircleShape).background(countPillColor, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    ) {
                        Text(
                            if (full) ui.t("Deselect a shortcut to add another") else ui.t("{count} / 4 selected").replace("{count}", draft.size.toString()),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = countTextColor,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = hairline)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickDetails.filterKeys { it != "patches" || it in draft }.entries.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (id, detail) ->
                                val orderIndex = draft.indexOf(id)
                                val selected = orderIndex >= 0
                                val dimmed = !selected && draft.size >= 4
                                val fill = if (selected) colors.primary.copy(alpha = if (dark) 0.22f else 0.13f)
                                else colors.onSurface.copy(alpha = if (dark) 0.07f else 0.045f)
                                val stroke = if (selected) colors.primary.copy(alpha = if (dark) 0.58f else 0.42f)
                                else colors.onSurface.copy(alpha = if (dark) 0.10f else 0.07f)
                                Row(
                                    Modifier.weight(1f).height(76.dp)
                                        .graphicsLayer { alpha = if (dimmed) 0.58f else 1f }
                                        .clip(cardShape)
                                        .background(fill, cardShape)
                                        .border(1.dp, stroke, cardShape)
                                        .launcherGlassPress(18.dp)
                                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Checkbox) {
                                            full = false
                                            if (id in draft) draft.remove(id) else if (draft.size < 4) draft.add(id) else full = true
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier.size(34.dp).clip(iconShape)
                                            .background(
                                                if (selected) colors.primary.copy(alpha = if (dark) 0.26f else 0.16f)
                                                else colors.onSurface.copy(alpha = if (dark) 0.09f else 0.06f),
                                                iconShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            painterResource(routeIcon(id)),
                                            null,
                                            Modifier.size(17.dp),
                                            tint = if (selected) colors.primary else colors.onSurfaceVariant,
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            ui.t(quickLabel(id)),
                                            fontSize = 12.5.sp,
                                            lineHeight = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = colors.onSurface,
                                        )
                                        Text(
                                            ui.t(detail),
                                            fontSize = 10.sp,
                                            lineHeight = 13.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    if (selected) {
                                        Box(
                                            Modifier.size(22.dp).clip(CircleShape).background(colors.primary, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                (orderIndex + 1).toString(),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                HorizontalDivider(color = hairline)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        ui.t("Deselect a shortcut to replace it. Save the layout to apply your changes."),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Box(
                        Modifier.height(40.dp).clip(CircleShape)
                            .background(colors.onSurface.copy(alpha = if (dark) 0.11f else 0.07f), CircleShape)
                            .launcherGlassPress(20.dp, capsule = true)
                            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = close)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(ui.t("Cancel"), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                    }
                    val canSave = draft.size == 4
                    Box(
                        Modifier.height(40.dp)
                            .graphicsLayer { alpha = if (canSave) 1f else 0.42f }
                            .clip(CircleShape)
                            .background(colors.primary, CircleShape)
                            .then(if (canSave) Modifier.launcherGlassPress(20.dp, capsule = true) else Modifier)
                            .clickable(remember { MutableInteractionSource() }, null, enabled = canSave, role = Role.Button, onClick = saveLayout)
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(ui.t("Save layout"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(if (narrow) 20.dp else 30.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.t("Customize shortcuts"), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    IconButton(onClick = close) { Icon(painterResource(R.drawable.launcher_close), ui.t("Close"), Modifier.size(18.dp)) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(ui.t("Choose four shortcuts for Home. They appear in the order you select them."), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (full) ui.t("Deselect a shortcut to add another") else ui.t("{count} / 4 selected").replace("{count}", draft.size.toString()),
                        Modifier.padding(top = 20.dp, bottom = 12.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    quickDetails.filterKeys { it != "patches" || it in draft }.entries.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 7.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            pair.forEach { (id, detail) ->
                                LauncherButton(
                                    onClick = {
                                        full = false
                                        if (id in draft) draft.remove(id) else if (draft.size < 4) draft.add(id) else full = true
                                    },
                                    modifier = Modifier.weight(1f).height(76.dp),
                                    selected = id in draft,
                                    cornerRadius = 20.dp,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Icon(painterResource(routeIcon(id)), null, Modifier.size(18.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(ui.t(quickLabel(id)), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        Text(ui.t(detail), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (id in draft) Icon(painterResource(R.drawable.launcher_check), null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text(ui.t("Deselect a shortcut to replace it. Save the layout to apply your changes."), Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        LauncherButton(onClick = close) { Text(ui.t("Cancel")) }
                        LauncherButton(onClick = saveLayout, enabled = draft.size == 4, highlighted = true) { Text(ui.t("Save layout")) }
                    }
                }
            }
        }
    }
}
