package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.feature.mods.TranslationScope
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private data class ConfigFieldModel(
    val key: String,
    val label: String,
    val tooltip: String,
    val header: String,
    val kind: String, // "bool" | "int" | "float" | "string" | "enum" | "color" | "nested" | "object" | "array"
    val defaultValue: Any?,
    val reloadRequired: Boolean,
    val hasRange: Boolean,
    val useSlider: Boolean,
    val min: Double,
    val max: Double,
    val step: Double,
    val enumValues: List<String>,
    val enumLabels: List<String>,
    val nestedFields: List<ConfigFieldModel>,
)

private data class ConfigTabModel(
    val className: String,
    val fileName: String,
    val displayName: String,
    val scope: String,
    val existsOnDisk: Boolean,
    val fromAssembly: Boolean,
    val fields: List<ConfigFieldModel>,
    val initialJson: String,
    val rawOnly: Boolean,
)

internal fun parseModConfigDraft(text: String): JSONObject {
    val input = JSONTokener(text)
    val draft = JSONObject(input)
    require(input.nextClean() == '\u0000') { "Unexpected content after the JSON object" }
    return draft
}

private fun parseFieldArray(arr: JSONArray?): List<ConfigFieldModel> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { j ->
        val f = arr.optJSONObject(j) ?: return@mapNotNull null
        val hasRange = f.has("min") && f.has("max")
        val enumVals = f.optJSONArray("enumValues").storeStrings()
        val enumLbls = f.optJSONArray("enumLabels").storeStrings().takeIf { it.size == enumVals.size } ?: enumVals
        ConfigFieldModel(
            key = f.optString("key"),
            label = f.optString("label").ifBlank { f.optString("key") },
            tooltip = f.optString("tooltip"),
            header = f.optString("header"),
            kind = f.optString("kind", "string"),
            defaultValue = if (f.isNull("defaultValue")) null else f.opt("defaultValue"),
            reloadRequired = f.optBoolean("reloadRequired"),
            hasRange = hasRange,
            useSlider = hasRange && f.optBoolean("slider", true),
            min = f.optDouble("min", 0.0),
            max = f.optDouble("max", 100.0),
            step = f.optDouble("step", 0.0),
            enumValues = enumVals,
            enumLabels = enumLbls,
            nestedFields = parseFieldArray(f.optJSONArray("nestedFields")),
        )
    }
}

private fun parseConfigTabs(schema: JSONObject): List<ConfigTabModel> {
    val arr = schema.optJSONArray("configs") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val obj = arr.optJSONObject(i) ?: return@mapNotNull null
        ConfigTabModel(
            className = obj.optString("className"),
            fileName = obj.optString("fileName"),
            displayName = obj.optString("displayName").ifBlank { obj.optString("className") },
            scope = obj.optString("scope", "ClientSide"),
            existsOnDisk = obj.optBoolean("existsOnDisk"),
            fromAssembly = obj.optBoolean("fromAssembly"),
            fields = parseFieldArray(obj.optJSONArray("fields")),
            initialJson = obj.getString("rawJson"),
            rawOnly = obj.optBoolean("rawOnly"),
        )
    }
}

private fun valuesDiffer(current: Any?, defaultVal: Any?): Boolean {
    if (defaultVal == null || current == null) return false
    return when {
        current === JSONObject.NULL -> true
        current is Number && defaultVal is Number -> abs(current.toDouble() - defaultVal.toDouble()) > 1e-4
        current is Boolean && defaultVal is Boolean -> current != defaultVal
        current is JSONObject && defaultVal is JSONObject -> current.toString() != defaultVal.toString()
        current is JSONArray && defaultVal is JSONArray -> current.toString() != defaultVal.toString()
        else -> current.toString() != defaultVal.toString()
    }
}

private data class ConfigSection(
    val header: String,
    val fields: List<ConfigFieldModel>,
)

private fun groupIntoSections(fields: List<ConfigFieldModel>, filterQuery: String): List<ConfigSection> {
    val q = filterQuery.trim().lowercase()
    val result = mutableListOf<ConfigSection>()
    var curHeader = ""
    var curList = mutableListOf<ConfigFieldModel>()
    for (f in fields) {
        if (f.header.isNotBlank()) {
            if (curList.isNotEmpty()) {
                result += ConfigSection(curHeader, curList)
                curList = mutableListOf()
            }
            curHeader = f.header
        }
        val matches = q.isEmpty() ||
            stripTerrariaAndBbCode(f.label).lowercase().contains(q) ||
            f.key.lowercase().contains(q) ||
            stripTerrariaAndBbCode(f.tooltip).lowercase().contains(q) ||
            stripTerrariaAndBbCode(curHeader).lowercase().contains(q) ||
            f.nestedFields.any { stripTerrariaAndBbCode(it.label).lowercase().contains(q) || it.key.lowercase().contains(q) }
        if (matches) curList += f
    }
    if (curList.isNotEmpty()) result += ConfigSection(curHeader, curList)
    return result
}

@Composable
internal fun ModConfigEditorTab(
    ui: LauncherUi,
    modId: String,
    modTitle: String,
    original: Boolean,
    onResult: (TranslationResult) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val skin = LocalLauncherSkin.current
    val aero = skin == "aero"
    val btnShape = if (skin == "liquid") RoundedCornerShape(999.dp) else shape
    val scope = rememberCoroutineScope()
    val gameRunning = ui.state.optBoolean("gameRunning")

    var loading by remember(modId) { mutableStateOf(true) }
    var saving by remember(modId) { mutableStateOf(false) }
    var configTabs by remember(modId) { mutableStateOf<List<ConfigTabModel>>(emptyList()) }
    var activeIndex by rememberSaveable(modId) { mutableIntStateOf(0) }
    var rawJson by remember(modId) { mutableStateOf("{}") }
    var draftJson by remember(modId) { mutableStateOf<JSONObject?>(null) }
    var rawMode by rememberSaveable(modId) { mutableStateOf(false) }
    var fieldFilter by rememberSaveable(modId, activeIndex) { mutableStateOf("") }
    var dirty by remember(modId) { mutableStateOf(false) }
    var errorMsg by remember(modId) { mutableStateOf("") }
    var confirmReset by remember { mutableStateOf(false) }

    fun selectTab(tabs: List<ConfigTabModel>, idx: Int) {
        if (tabs.isEmpty()) return
        val safe = idx.coerceIn(0, tabs.lastIndex)
        activeIndex = safe
        val tab = tabs[safe]
        rawJson = tab.initialJson
        draftJson = if (tab.rawOnly) null else runCatching { parseModConfigDraft(rawJson) }.getOrNull()
        if (draftJson == null) rawMode = true
        dirty = false
        errorMsg = if (draftJson == null) ui.t("Raw JSON has a syntax error. Fix it before switching back to visual view.") else ""
    }

    fun loadSchema() {
        scope.launch {
            loading = true
            errorMsg = ""
            try {
                val schema = ui.request("mods.configs.schema", params("modId" to modId)) as JSONObject
                val tabs = parseConfigTabs(schema)
                configTabs = tabs
                selectTab(tabs, activeIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMsg = e.message ?: ui.t("Failed to read mod config schema")
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(modId) { loadSchema() }

    val sourceTab = configTabs.getOrNull(activeIndex)
    val texts = remember(configTabs, sourceTab, rawMode) {
        buildList {
            addAll(configTabs.map { it.displayName })
            fun collect(fields: List<ConfigFieldModel>) {
                for (field in fields) {
                    add(field.label)
                    add(field.tooltip)
                    add(field.header)
                    addAll(field.enumLabels)
                    collect(field.nestedFields)
                }
            }
            if (!rawMode) collect(sourceTab?.fields.orEmpty())
        }.filter(String::isNotBlank).distinct()
    }
    val translationResult = rememberTranslationResult(ui, texts, TranslationScope("config", modId))
    SideEffect { onResult(translationResult) }
    val translations = translationResult.display(original)
    val activeTab = remember(sourceTab, translations) {
        fun display(text: String) = translations[text] ?: text
        fun localize(field: ConfigFieldModel): ConfigFieldModel = field.copy(
            label = display(field.label), tooltip = display(field.tooltip), header = display(field.header),
            enumLabels = field.enumLabels.map(::display), nestedFields = field.nestedFields.map(::localize),
        )
        sourceTab?.copy(displayName = display(sourceTab.displayName), fields = sourceTab.fields.map(::localize))
    }

    fun mutateJson(action: (JSONObject) -> Unit) {
        val current = draftJson ?: return
        val copy = JSONObject(current.toString())
        action(copy)
        draftJson = copy
        rawJson = copy.toString(2)
        dirty = true
    }

    fun saveConfig() {
        val tab = activeTab ?: return
        if (gameRunning || saving) return
        val textToSave = if (rawMode) rawJson else (draftJson?.toString(2) ?: rawJson)
        val parsed = runCatching { parseModConfigDraft(textToSave) }.getOrElse { err ->
            errorMsg = "${ui.t("Invalid JSON")}：${err.message}"
            return
        }
        scope.launch {
            saving = true
            errorMsg = ""
            try {
                val res = ui.request(
                    "mods.configs.save",
                    params("file" to tab.fileName, "content" to parsed.toString(2)),
                ) as JSONObject
                rawJson = res.optString("content", parsed.toString(2))
                draftJson = runCatching { JSONObject(rawJson) }.getOrDefault(parsed)
                configTabs = configTabs.mapIndexed { i, t ->
                    if (i == activeIndex) t.copy(existsOnDisk = true, initialJson = rawJson, rawOnly = false) else t
                }
                dirty = false
                ui.notify("${ui.t("Config saved")} (${tab.displayName})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMsg = e.message ?: ui.t("Failed to save config")
            } finally {
                saving = false
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (gameRunning) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(colors.errorContainer, shape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    ui.t("Game is running: close the game before editing mod configs to prevent conflicts."),
                    fontSize = 12.sp,
                    color = colors.onErrorContainer,
                )
            }
        }

        when {
            loading -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
                        Text(ui.t("Inspecting mod config schema…"), fontSize = 12.sp, color = colors.onSurfaceVariant)
                    }
                }
            }
            configTabs.isEmpty() || activeTab == null -> {
                Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(ui.t("This mod does not declare any ModConfig"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            ui.t("\"{mod}\" has no ModConfig classes in its assembly or saved JSON files.")
                                .replace("{mod}", modTitle.ifBlank { modId }),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                        if (errorMsg.isNotEmpty()) Text(errorMsg, fontSize = 11.sp, color = colors.error)
                        if (aero) {
                            AeroActionButton(onClick = { loadSchema() }) { Text(ui.t("Rescan")) }
                        } else {
                            TextButton(onClick = { loadSchema() }) { Text(ui.t("Rescan")) }
                        }
                    }
                }
            }
            else -> {
                // Config class tabs + Raw JSON / Reset
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        configTabs.forEachIndexed { idx, tab ->
                            val active = idx == activeIndex
                            val scopeTag = if (tab.scope.equals("ServerSide", true)) ui.t("Server") else ui.t("Client")
                            Row(
                                Modifier
                                    .clip(btnShape)
                                    .then(
                                        if (aero) Modifier.aeroControl(radius = 6.dp, selected = active)
                                        else Modifier.background(if (active) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.4f))
                                            .border(1.dp, if (active) colors.primary else colors.outline, btnShape)
                                    )
                                    .clickable { if (idx != activeIndex) selectTab(configTabs, idx) }
                                    .padding(horizontal = 9.dp, vertical = if (aero) 6.dp else 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stripTerrariaAndBbCode(translations[tab.displayName] ?: tab.displayName).ifBlank { tab.className },
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (aero) {
                                        if (active) Color.White else if (colors.background.isDarkSurface()) Color(0xFFEAF6FF) else colors.onSurface
                                    } else {
                                        if (active) colors.primary else colors.onSurface
                                    },
                                    maxLines = 1,
                                )
                                Text(
                                    scopeTag,
                                    fontSize = 9.sp,
                                    color = if (aero && active) Color(0xFFD6EEFF) else colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        val rawEnabled = draftJson != null || dirty
                        val toggleRaw: () -> Unit = {
                            if (rawMode) {
                                val parsed = runCatching { parseModConfigDraft(rawJson) }.getOrNull()
                                if (parsed == null) {
                                    errorMsg = ui.t("Raw JSON has a syntax error. Fix it before switching back to visual view.")
                                } else {
                                    draftJson = parsed
                                    errorMsg = ""
                                    rawMode = false
                                }
                            } else {
                                rawJson = draftJson?.toString(2) ?: rawJson
                                rawMode = true
                            }
                        }
                        if (aero) {
                            AeroActionButton(
                                onClick = toggleRaw,
                                enabled = rawEnabled,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                            ) {
                                Text(ui.t(if (rawMode) "Visual" else "Raw JSON"), fontSize = 11.sp)
                            }
                            AeroActionButton(
                                onClick = { confirmReset = true },
                                enabled = !gameRunning && !saving,
                                destructive = true,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                            ) {
                                Text(ui.t("Reset to default values"), fontSize = 11.sp, color = colors.error)
                            }
                        } else {
                            TextButton(
                                enabled = rawEnabled,
                                onClick = toggleRaw,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(ui.t(if (rawMode) "Visual" else "Raw JSON"), fontSize = 11.sp)
                            }
                            TextButton(
                                onClick = { confirmReset = true },
                                enabled = !gameRunning && !saving,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(ui.t("Reset to default values"), fontSize = 11.sp, color = colors.error)
                            }
                        }
                    }
                }

                // Path + inline quick search when config has many options
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "ModConfigs/${activeTab.fileName}" + if (!activeTab.existsOnDisk) " · ${ui.t("Defaults")}" else "",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    if (!rawMode && activeTab.fields.size > 6) {
                        Row(
                            Modifier
                                .widthIn(min = 120.dp, max = 200.dp)
                                .height(28.dp)
                                .clip(btnShape)
                                .then(
                                    if (aero) Modifier.aeroPanel(radius = 6.dp, inset = true)
                                    else Modifier.background(colors.surfaceVariant.copy(alpha = 0.45f))
                                        .border(1.dp, colors.outline, btnShape)
                                )
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            BasicTextField(
                                value = fieldFilter,
                                onValueChange = { fieldFilter = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface, fontSize = 11.sp),
                                cursorBrush = SolidColor(colors.primary),
                                decorationBox = { inner ->
                                    Box {
                                        if (fieldFilter.isEmpty()) Text(ui.t("Filter options…"), fontSize = 11.sp, color = colors.onSurfaceVariant, maxLines = 1)
                                        inner()
                                    }
                                },
                            )
                            if (fieldFilter.isNotEmpty()) {
                                Text("×", Modifier.clickable { fieldFilter = "" }, fontSize = 13.sp, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }

                if (errorMsg.isNotEmpty()) {
                    Text(errorMsg, fontSize = 12.sp, color = colors.error)
                }

                // Body: Adaptive 2-column (Landscape/Tablet) / 1-column (Portrait) Visual Editor OR Raw JSON
                // IMPORTANT: scrollState is keyed ONLY on activeIndex so edits NEVER reset scroll position or kill focus!
                if (rawMode || draftJson == null) {
                    OutlinedTextField(
                        value = rawJson,
                        onValueChange = {
                            rawJson = it
                            dirty = true
                            errorMsg = ""
                        },
                        enabled = !gameRunning,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        shape = if (aero) RoundedCornerShape(6.dp) else RoundedCornerShape(4.dp),
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    )
                } else {
                    val currentObj = draftJson!!
                    val scrollState = remember(modId, activeIndex) { ScrollState(0) }
                    val sections = remember(activeTab.fields, fieldFilter) {
                        groupIntoSections(activeTab.fields, fieldFilter)
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val twoCol = maxWidth >= 540.dp
                        Column(
                            Modifier.fillMaxSize().verticalScroll(scrollState),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (activeTab.fields.isEmpty()) {
                                Text(ui.t("No public editable fields found in this config class; switch to Raw JSON to view."), fontSize = 12.sp, color = colors.onSurfaceVariant)
                            } else if (sections.isEmpty()) {
                                Text(ui.t("No matching config options."), fontSize = 12.sp, color = colors.onSurfaceVariant)
                            } else {
                                sections.forEach { section ->
                                    if (section.header.isNotBlank()) {
                                        val dark = colors.surface.isDarkSurface()
                                        val headerText = remember(section.header, dark, colors.primary) {
                                            formatTerrariaRichText(section.header, darkSurface = dark, accentColor = colors.primary)
                                        }
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            HorizontalDivider(Modifier.width(18.dp), color = colors.primary.copy(alpha = 0.6f))
                                            Text(
                                                headerText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.primary,
                                            )
                                            HorizontalDivider(Modifier.weight(1f), color = colors.primary.copy(alpha = 0.45f))
                                        }
                                    }
                                    ConfigFieldGrid(
                                        ui = ui,
                                        fields = section.fields,
                                        container = currentObj,
                                        twoCol = twoCol,
                                        enabled = !gameRunning,
                                        onMutateKey = { key, nextVal -> mutateJson { it.put(key, nextVal) } },
                                    )
                                }
                            }
                        }
                    }
                }

                // Footer: status + Save button
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        ui.t(if (dirty) "Unsaved changes (atomic save + JSON validation)" else "Configuration up to date"),
                        fontSize = 11.sp,
                        color = if (dirty) colors.primary else colors.onSurfaceVariant,
                    )
                    LauncherButton(
                        onClick = ::saveConfig,
                        enabled = (dirty || !activeTab.existsOnDisk) && !gameRunning && !saving,
                    ) {
                        Text(ui.t(if (saving) "Saving…" else "Save Config"), fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (confirmReset && activeTab != null) {
        LauncherAlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(ui.t("Reset to Defaults?")) },
            text = {
                Text(
                    ui.t("Reset all options in \"{file}\" back to their defaults?")
                        .replace("{file}", activeTab.displayName),
                    fontSize = 12.sp,
                )
            },
            dismissButton = {
                if (aero) {
                    AeroActionButton(onClick = { confirmReset = false }) { Text(ui.t("Cancel")) }
                } else {
                    TextButton(onClick = { confirmReset = false }) { Text(ui.t("Cancel")) }
                }
            },
            confirmButton = {
                LauncherButton(onClick = {
                    confirmReset = false
                    scope.launch {
                        saving = true
                        try {
                            ui.request("mods.configs.reset", params("file" to activeTab.fileName))
                            ui.notify(ui.t("Reset to defaults"))
                            loadSchema()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            errorMsg = e.message ?: ui.t("Reset failed")
                        } finally {
                            saving = false
                        }
                    }
                }) { Text(ui.t("Confirm Reset")) }
            },
        )
    }
}

@Composable
private fun ConfigFieldGrid(
    ui: LauncherUi,
    fields: List<ConfigFieldModel>,
    container: JSONObject,
    twoCol: Boolean,
    enabled: Boolean,
    onMutateKey: (String, Any) -> Unit,
) {
    if (!twoCol) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            fields.forEach { field ->
                SchemaConfigFieldRow(ui, field, container, enabled) { nextVal -> onMutateKey(field.key, nextVal) }
            }
        }
        return
    }
    // Pair compact fields into 2-column rows; give nested/color/object/array full width
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        val pending = mutableListOf<ConfigFieldModel>()
        fun isFullWidth(f: ConfigFieldModel) = f.kind in setOf("nested", "color", "object", "array")
        @Composable
        fun flushPending() {
            var i = 0
            while (i < pending.size) {
                val left = pending[i]
                val right = pending.getOrNull(i + 1)
                if (right != null) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            SchemaConfigFieldRow(ui, left, container, enabled) { onMutateKey(left.key, it) }
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            SchemaConfigFieldRow(ui, right, container, enabled) { onMutateKey(right.key, it) }
                        }
                    }
                    i += 2
                } else {
                    SchemaConfigFieldRow(ui, left, container, enabled) { onMutateKey(left.key, it) }
                    i += 1
                }
            }
            pending.clear()
        }
        for (f in fields) {
            if (isFullWidth(f)) {
                flushPending()
                SchemaConfigFieldRow(ui, f, container, enabled) { onMutateKey(f.key, it) }
            } else {
                pending += f
            }
        }
        flushPending()
    }
}

@Composable
private fun SchemaConfigFieldRow(
    ui: LauncherUi,
    field: ConfigFieldModel,
    container: JSONObject,
    enabled: Boolean,
    onUpdate: (Any) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val skin = LocalLauncherSkin.current
    val aero = skin == "aero"
    val btnShape = if (skin == "liquid") RoundedCornerShape(999.dp) else shape
    // opt returns the JSON null sentinel for an explicit null and Kotlin null for an absent key.
    val currentValue = container.opt(field.key) ?: field.defaultValue
    val modified = valuesDiffer(currentValue, field.defaultValue)

    val dark = colors.surface.isDarkSurface()
    val richLabel = remember(field.label, dark, colors.primary) {
        formatTerrariaRichText(field.label, darkSurface = dark, accentColor = colors.primary)
    }
    val richTooltip = remember(field.tooltip, dark, colors.primary) {
        formatTerrariaRichText(field.tooltip, darkSurface = dark, accentColor = colors.primary)
    }

    val headerLabel: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    richLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (field.reloadRequired) {
                    Text(
                        ui.t("Reload"),
                        Modifier
                            .clip(shape)
                            .then(
                                if (aero) Modifier.aeroControl(radius = 4.dp, selected = true)
                                else Modifier.background(colors.primaryContainer, shape)
                            )
                            .padding(horizontal = 5.dp, vertical = if (aero) 2.dp else 1.dp),
                        fontSize = 9.sp,
                        color = if (aero) Color.White else colors.primary,
                    )
                }
                if (modified && field.defaultValue != null && enabled) {
                    Text(
                        "↺",
                        Modifier
                            .clip(btnShape)
                            .clickable { onUpdate(field.defaultValue) }
                            .padding(horizontal = 3.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                }
            }
            if (richTooltip.text.isNotBlank()) {
                Text(
                    richTooltip,
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                    lineHeight = 14.sp,
                )
            }
        }
    }

    val borderCol = if (modified) colors.primary.copy(alpha = 0.65f) else colors.outline
    val fieldSurface = when (skin) {
        "aero" -> Modifier.aeroPanel(radius = 6.dp, inset = true, accent = if (modified) colors.primary else null)
        "abyss" -> Modifier.abyssPanel(radius = AbyssControlRadius, inset = true, accent = if (modified) colors.primary else null)
        else -> Modifier.background(colors.surfaceVariant.copy(alpha = 0.35f), shape).border(1.dp, borderCol, shape)
    }

    if (currentValue === JSONObject.NULL && field.kind != "string") {
        Row(
            Modifier.fillMaxWidth().then(fieldSurface).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { headerLabel() }
            Text("null", fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
        }
        return
    }

    when (field.kind) {
        "bool" -> {
            val checked = (currentValue as? Boolean) ?: (field.defaultValue as? Boolean) ?: false
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(fieldSurface)
                    .clickable(enabled = enabled) { onUpdate(!checked) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(end = 8.dp)) { headerLabel() }
                CompactModToggle(checked = checked, enabled = enabled, onToggle = { onUpdate(!checked) })
            }
        }
        "int", "float" -> {
            val isInt = field.kind == "int"
            val numVal = (currentValue as? Number)?.toDouble()
                ?: (field.defaultValue as? Number)?.toDouble()
                ?: if (field.hasRange) field.min else 0.0
            if (field.useSlider && field.max > field.min) {
                var sliderVal by remember(field.key, numVal) {
                    mutableFloatStateOf(numVal.toFloat().coerceIn(field.min.toFloat(), field.max.toFloat()))
                }
                val step = if (field.step > 0) field.step else if (isInt) 1.0 else 0.0
                val displayText = if (isInt) sliderVal.roundToInt().toString()
                    else String.format(java.util.Locale.US, "%.2f", sliderVal).trimEnd('0').trimEnd('.')
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(fieldSurface)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).padding(end = 8.dp)) { headerLabel() }
                        Text(
                            displayText,
                            Modifier
                                .clip(shape)
                                .then(
                                    if (aero) Modifier.aeroControl(radius = 4.dp, selected = true)
                                    else Modifier.background(colors.primaryContainer, shape)
                                )
                                .padding(horizontal = 7.dp, vertical = if (aero) 3.dp else 2.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (aero) Color.White else colors.primary,
                        )
                    }
                    Slider(
                        value = sliderVal,
                        onValueChange = { raw ->
                            val snapped = if (step > 0) {
                                val stepsFromMin = ((raw - field.min) / step).roundToInt()
                                (field.min + stepsFromMin * step).coerceIn(field.min, field.max).toFloat()
                            } else raw
                            sliderVal = snapped
                        },
                        onValueChangeFinished = {
                            if (isInt) onUpdate(sliderVal.roundToInt())
                            else onUpdate((sliderVal.toDouble() * 1000.0).roundToInt() / 1000.0)
                        },
                        valueRange = field.min.toFloat()..field.max.toFloat(),
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().height(26.dp),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (isInt) field.min.roundToInt().toString() else field.min.toString(), fontSize = 10.sp, color = colors.onSurfaceVariant)
                        Text(if (isInt) field.max.roundToInt().toString() else field.max.toString(), fontSize = 10.sp, color = colors.onSurfaceVariant)
                    }
                }
            } else {
                var draft by remember(field.key, numVal) {
                    mutableStateOf(if (isInt) numVal.roundToInt().toString() else numVal.toString())
                }
                val step = if (field.step > 0) field.step else if (isInt) 1.0 else 0.1
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(fieldSurface)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(end = 6.dp)) { headerLabel() }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(btnShape)
                                .then(
                                    if (aero) Modifier.aeroControl(radius = 6.dp)
                                    else Modifier.background(colors.surface).border(1.dp, colors.outline, btnShape)
                                )
                                .clickable(enabled = enabled) {
                                    val rawNext = numVal - step
                                    val next = if (field.hasRange) rawNext.coerceIn(field.min, field.max) else rawNext
                                    if (isInt) { draft = next.roundToInt().toString(); onUpdate(next.roundToInt()) }
                                    else { val r = (next * 1000.0).roundToInt() / 1000.0; draft = r.toString(); onUpdate(r) }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text("−", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                        BasicTextField(
                            value = draft,
                            onValueChange = { text ->
                                draft = text
                                if (isInt) text.trim().toLongOrNull()?.let { v ->
                                    onUpdate(if (field.hasRange) v.coerceIn(field.min.toLong(), field.max.toLong()) else v)
                                } else text.trim().toDoubleOrNull()?.let { v ->
                                    onUpdate(if (field.hasRange) v.coerceIn(field.min, field.max) else v)
                                }
                            },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            modifier = Modifier
                                .width(68.dp)
                                .height(28.dp)
                                .then(
                                    if (aero) Modifier.clip(btnShape).aeroPanel(radius = 6.dp, inset = true)
                                    else Modifier.background(colors.surface, shape).border(1.dp, colors.outline, shape)
                                )
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        )
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(btnShape)
                                .then(
                                    if (aero) Modifier.aeroControl(radius = 6.dp)
                                    else Modifier.background(colors.surface).border(1.dp, colors.outline, btnShape)
                                )
                                .clickable(enabled = enabled) {
                                    val rawNext = numVal + step
                                    val next = if (field.hasRange) rawNext.coerceIn(field.min, field.max) else rawNext
                                    if (isInt) { draft = next.roundToInt().toString(); onUpdate(next.roundToInt()) }
                                    else { val r = (next * 1000.0).roundToInt() / 1000.0; draft = r.toString(); onUpdate(r) }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text("+", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        "enum" -> {
            val currentStr = currentValue?.toString().orEmpty().ifBlank { field.enumValues.firstOrNull().orEmpty() }
            val currentIdx = field.enumValues.indexOfFirst { it.equals(currentStr, ignoreCase = true) }.coerceAtLeast(0)
            val currentLabel = stripTerrariaAndBbCode(field.enumLabels.getOrElse(currentIdx) { currentStr }).ifBlank { currentStr }
            var menuOpen by remember { mutableStateOf(false) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(fieldSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(end = 8.dp)) { headerLabel() }
                Box {
                    Text(
                        "$currentLabel ⌄",
                        Modifier
                            .clip(btnShape)
                            .then(
                                if (aero) Modifier.aeroControl(radius = 6.dp, selected = true)
                                else Modifier.background(colors.primaryContainer).border(1.dp, colors.primary, btnShape)
                            )
                            .clickable(enabled = enabled && field.enumValues.isNotEmpty()) { menuOpen = true }
                            .padding(horizontal = 9.dp, vertical = if (aero) 5.dp else 4.dp),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (aero) Color.White else colors.primary,
                        maxLines = 1,
                    )
                    LauncherSelectMenu(menuOpen, { menuOpen = false }) {
                        field.enumValues.forEachIndexed { idx, opt ->
                            val lbl = stripTerrariaAndBbCode(field.enumLabels.getOrElse(idx) { opt }).ifBlank { opt }
                            DropdownMenuItem(
                                text = { Text(lbl, fontSize = 12.sp) },
                                onClick = {
                                    menuOpen = false
                                    onUpdate(opt)
                                },
                            )
                        }
                    }
                }
            }
        }
        "color" -> {
            val obj = (currentValue as? JSONObject) ?: (field.defaultValue as? JSONObject) ?: JSONObject()
            var r by remember(field.key, obj.optInt("R", 255)) { mutableIntStateOf(obj.optInt("R", 255).coerceIn(0, 255)) }
            var g by remember(field.key, obj.optInt("G", 255)) { mutableIntStateOf(obj.optInt("G", 255).coerceIn(0, 255)) }
            var b by remember(field.key, obj.optInt("B", 255)) { mutableIntStateOf(obj.optInt("B", 255).coerceIn(0, 255)) }
            var a by remember(field.key, obj.optInt("A", 255)) { mutableIntStateOf(obj.optInt("A", 255).coerceIn(0, 255)) }
            var expanded by rememberSaveable(field.key) { mutableStateOf(false) }
            fun commitColor() {
                onUpdate(JSONObject().put("R", r).put("G", g).put("B", b).put("A", a))
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(fieldSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(end = 8.dp)) { headerLabel() }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(shape)
                                .background(Color(r, g, b, a))
                                .border(1.dp, colors.outline, shape),
                        )
                        Text("#%02X%02X%02X".format(r, g, b), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
                        Text(if (expanded) "▴" else "▾", fontSize = 12.sp, color = colors.primary)
                    }
                }
                if (expanded) {
                    listOf(
                        Triple("R", r) { v: Int -> r = v },
                        Triple("G", g) { v: Int -> g = v },
                        Triple("B", b) { v: Int -> b = v },
                        Triple("A", a) { v: Int -> a = v },
                    ).forEach { (ch, v, setter) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(ch, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(14.dp))
                            Slider(
                                value = v.toFloat(),
                                onValueChange = { setter(it.roundToInt().coerceIn(0, 255)) },
                                onValueChangeFinished = { commitColor() },
                                valueRange = 0f..255f,
                                enabled = enabled,
                                modifier = Modifier.weight(1f).height(24.dp),
                            )
                            Text(v.toString(), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(28.dp))
                        }
                    }
                }
            }
        }
        "nested" -> {
            var expanded by rememberSaveable(field.key) { mutableStateOf(false) }
            val subObj = (currentValue as? JSONObject) ?: (field.defaultValue as? JSONObject) ?: JSONObject()
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(fieldSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(end = 8.dp)) { headerLabel() }
                    Text(
                        "${field.nestedFields.size} ${ui.t("fields")} ${if (expanded) "▴" else "▾"}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.primary,
                    )
                }
                if (expanded) {
                    HorizontalDivider(color = colors.outline.copy(alpha = 0.6f))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        field.nestedFields.forEach { child ->
                            SchemaConfigFieldRow(ui, child, subObj, enabled) { nextChildVal ->
                                val copy = JSONObject(subObj.toString())
                                copy.put(child.key, nextChildVal)
                                onUpdate(copy)
                            }
                        }
                    }
                }
            }
        }
        "string" -> {
            var draft by remember(field.key, currentValue) {
                mutableStateOf(if (currentValue === JSONObject.NULL) "" else currentValue?.toString().orEmpty())
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(fieldSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                headerLabel()
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it; onUpdate(it) },
                    placeholder = { if (currentValue === JSONObject.NULL) Text("null", fontFamily = FontFamily.Monospace) },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                    shape = if (aero) RoundedCornerShape(6.dp) else RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        else -> {
            var expanded by rememberSaveable(field.key) { mutableStateOf(false) }
            val serialized = remember(currentValue) {
                when (currentValue) {
                    is JSONObject -> currentValue.toString(2)
                    is JSONArray -> currentValue.toString(2)
                    else -> currentValue?.toString() ?: if (field.kind == "array") "[]" else "{}"
                }
            }
            var draft by remember(field.key, serialized) { mutableStateOf(serialized) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(fieldSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(end = 8.dp)) { headerLabel() }
                    Text(if (expanded) "▴" else "▾", fontSize = 12.sp, color = colors.primary)
                }
                if (expanded) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { text ->
                            draft = text
                            if (field.kind == "array") runCatching { JSONArray(text) }.getOrNull()?.let(onUpdate)
                            else runCatching { JSONObject(text) }.getOrNull()?.let(onUpdate)
                        },
                        enabled = enabled,
                        textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                        shape = if (aero) RoundedCornerShape(6.dp) else RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 180.dp),
                    )
                }
            }
        }
    }
}
