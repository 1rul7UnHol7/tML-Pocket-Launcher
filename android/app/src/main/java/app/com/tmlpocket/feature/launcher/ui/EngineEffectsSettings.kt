package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import app.com.tmlpocket.core.config.EngineEffectsConfig
import kotlin.math.roundToInt
import org.json.JSONObject

private val WarningYellow = Color(0xFFF59E0B)
private val WarningYellowDark = Color(0xFFB45309)

private data class EffectTierOption(
    val id: String,
    val name: String,
    val tag: String,
    val summary: String,
    val guide: String,
    val pairChips: List<String>,
)

private val effectTierOptions = listOf(
    EffectTierOption(
        id = "low",
        name = "Low-End",
        tag = "Best FPS",
        summary = "Fewer particles, best FPS",
        guide = "Made for older phones or heavy modpacks. Cuts extra sparks and effects so boss fights stay smooth.",
        pairChips = listOf("60 FPS", "75% Resolution", "Save Texture Memory: ON"),
    ),
    EffectTierOption(
        id = "mid",
        name = "Mid-End",
        tag = "Balanced",
        summary = "Smooth & balanced",
        guide = "Best all-around pick. Keeps the game looking normal while cutting lag in big modded fights.",
        pairChips = listOf("60 FPS", "Balanced / High Profile", "Auto Memory"),
    ),
    EffectTierOption(
        id = "high",
        name = "High-End",
        tag = "Pretty",
        summary = "More effects, light cooling",
        guide = "Great for strong phones. Keeps rich effects and gently trims them only if your phone gets hot.",
        pairChips = listOf("60 FPS", "High Profile", "100% Resolution"),
    ),
    EffectTierOption(
        id = "flagship",
        name = "Flagship",
        tag = "Max FX",
        summary = "Full effects, max detail",
        guide = "For top gaming phones. Keeps all vanilla particles while still speeding up world rendering.",
        pairChips = listOf("60–120 FPS", "High / Max Profile", "100% Resolution"),
    ),
    EffectTierOption(
        id = "ultra",
        name = "Ultra",
        tag = "Extreme",
        summary = "250 particles · 4× cache · thermal scaling off",
        guide = "For frame rate tests with large mods. Caps particles at 250, uses 4× world caching, disables in-game thermal scaling and hides other players’ attack effects.",
        pairChips = listOf("Uncapped FPS", "Extreme performance", "4x Max"),
    ),
)

private fun tierTitle(id: String): String =
    effectTierOptions.find { it.id == id }?.name ?: "Mid-End"

private fun comfortDustCeiling(recommendedTier: String): Int = when (recommendedTier) {
    "low" -> 1200
    "mid" -> 2500
    "high" -> 4500
    else -> 6000
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EngineEffectsSettings(ui: LauncherUi) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val isLight = colors.background.luminance() > 0.45f
    val warnColor = if (isLight) WarningYellowDark else WarningYellow
    val warnBg = WarningYellow.copy(alpha = if (isLight) 0.14f else 0.12f)
    val warnBorder = WarningYellow.copy(alpha = if (isLight) 0.55f else 0.45f)

    val deviceInfo = ui.state.optJSONObject("deviceInfo")
    val recommendedTier = deviceInfo?.optString("recommendedEngineTier")
        ?.takeIf { it in EngineEffectsConfig.TIERS }
        ?: "mid"
    val savedEffects = ui.state.optJSONObject("engineEffects")
        ?: EngineEffectsConfig.preset(recommendedTier).put("tier", recommendedTier)

    var expanded by rememberSaveable { mutableStateOf(false) }
    var customizeOpen by rememberSaveable { mutableStateOf(false) }
    var dragDust by remember { mutableStateOf<Int?>(null) }
    var pendingDust by remember { mutableStateOf<Int?>(null) }

    val savedDust = savedEffects.optInt("MaxActiveDustBudget", 2000)
        .coerceIn(EngineEffectsConfig.MIN_DUST_BUDGET, EngineEffectsConfig.MAX_DUST_BUDGET)
    LaunchedEffect(savedDust) {
        if (pendingDust == savedDust) pendingDust = null
    }
    val effectiveDust = (dragDust ?: pendingDust ?: savedDust)
        .coerceIn(EngineEffectsConfig.MIN_DUST_BUDGET, EngineEffectsConfig.MAX_DUST_BUDGET)
    val lightingBudget = savedEffects.optInt("LightingUpdateBudget", 1)
        .coerceIn(EngineEffectsConfig.MIN_LIGHTING_BUDGET, EngineEffectsConfig.MAX_LIGHTING_BUDGET)
    val rtCadence = savedEffects.optInt("RenderTargetCadence", 2)
        .coerceIn(EngineEffectsConfig.MIN_RT_CADENCE, EngineEffectsConfig.MAX_RT_CADENCE)
    val lowEndMargins = savedEffects.optBoolean("LowEndCullMargins", false)
    val thermalMode = EngineEffectsConfig.normalizeThermalMode(
        if (savedEffects.has("ThermalStepDownMode")) savedEffects.opt("ThermalStepDownMode")
        else savedEffects.opt("ThermalAutoStepDown"),
        "on",
    )
    val skipOffscreenParticles = savedEffects.optBoolean("OffscreenDustCulling", true) &&
        savedEffects.optBoolean("OffscreenGoreCulling", true)
    val skipOffscreenVisuals = savedEffects.optBoolean("OffscreenVisualDrawCulling", true)
    val tileBatching = savedEffects.optBoolean("TileBatching", true)
    val reduceMiniFreezes = savedEffects.optBoolean("GcSustainedLowLatency", true) &&
        savedEffects.optBoolean("HotLoopPooling", true)
    val fasterGlow = savedEffects.optBoolean("SimdLightBlur", true) &&
        savedEffects.optBoolean("AssetLookupCache", true)
    val multiCoreBoost = savedEffects.optBoolean("BigLittleParallelTuning", true)
    val compactMemory = savedEffects.optBoolean("CompactMemory", true)
    val poolAssetBuffers = savedEffects.optBoolean("PoolAssetBuffers", true)
    val lazyMusic = savedEffects.optBoolean("LazyMusic", true)
    val trimHookMemory = savedEffects.optBoolean("TrimHookMemory", true)
    val lazyTextures = savedEffects.optBoolean("LazyTextures", true)
    val backgroundXnbPreload = savedEffects.optBoolean("BackgroundXnbPreload", true)
    val modPackFixes = savedEffects.optBoolean("ModPackFixes", true)
    val interfaceListPerTick = savedEffects.optBoolean("InterfaceListPerTick", true)
    val preframeSections = savedEffects.optBoolean("PreframeSections", true)
    val spreadWorldUpdate = savedEffects.optBoolean("SpreadWorldUpdate", true)
    val blurLightInBackground = savedEffects.optBoolean("BlurLightInBackground", true)
    val replayEntityDraws = savedEffects.optBoolean("ReplayEntityDraws", true)
    val splitTicks = savedEffects.optBoolean("SplitTicks", true)
    val blockClientTileSpawns = savedEffects.optBoolean("BlockClientTileSpawns", true)
    val tileStreaming = savedEffects.optBoolean("TileStreaming", true)
    val smoothOtherPlayers = savedEffects.optBoolean("SmoothOtherPlayers", true)
    val weakPcMode = savedEffects.optBoolean("WeakPcMode", false)
    val hideOtherPlayersAttacks = savedEffects.optBoolean("HideOtherPlayersAttacks", false)

    val activeTier = savedEffects.optString("tier").ifBlank { EngineEffectsConfig.detectTier(savedEffects) }
    val mobilePerfEnabled = ui.state.optJSONArray("patches").objects()
        .any { it.optString("id") == "mobile-perf" && it.optBoolean("enabled") }
    val perfFixesConflict = evaluatePerfFixesConflict(ui.state)
    val knownOptMods = setOf("toptimization", "highfpssupport", "ultraoptimizer", "lagremover")
    val detectedOptMods = ui.state.optJSONArray("mods").objects()
        .filter { it.optBoolean("enabled") && !it.optBoolean("builtin") }
        .filter { mod ->
            val id = mod.optString("id").lowercase()
            val title = mod.optString("title").lowercase().replace(" ", "")
            id in knownOptMods || title in knownOptMods
        }
        .map { it.optString("title").ifBlank { it.optString("id") } }
        .distinct()

    fun saveTier(tier: String) {
        dragDust = null
        pendingDust = null
        ui.action("engineEffects.save", params("tier" to tier))
    }

    fun toggleSuite(enabled: Boolean) {
        if (enabled && !savedEffects.optBoolean("exists")) {
            saveTier(recommendedTier)
        } else {
            ui.action("patches.toggle", params("id" to "mobile-perf", "enabled" to enabled))
        }
    }

    fun savePatch(vararg pairs: Pair<String, Any>) {
        ui.action("engineEffects.save", params(*pairs))
    }

    val recRank = EngineEffectsConfig.tierRank(recommendedTier)
    val activeRank = EngineEffectsConfig.tierRank(activeTier)
    val dustCeiling = comfortDustCeiling(recommendedTier)
    val isAboveRecommendedTier = activeRank > recRank && recRank >= 0
    val isCustomOverloaded = activeTier == "custom" && (
        effectiveDust > dustCeiling ||
            (recommendedTier == "low" && (!skipOffscreenParticles || lightingBudget == 1 || !lowEndMargins)) ||
            (recommendedTier != "flagship" && thermalMode == "off")
        )

    val columns = if (LocalConfiguration.current.screenWidthDp <= 840) 2 else effectTierOptions.size
    val boxStyle = Modifier
        .fillMaxWidth()
        .background(colors.surfaceVariant.copy(alpha = 0.35f), shape)
        .border(1.dp, colors.outline, shape)
        .padding(horizontal = 10.dp, vertical = 8.dp)

    SettingsPanel {
        Row(
            Modifier.fillMaxWidth().padding(end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f)
                    .clickable(role = Role.Button, onClickLabel = ui.t(if (expanded) "Hide details" else "Show details")) { expanded = !expanded }
                    .heightIn(min = 48.dp).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.launcher_chevron), null,
                    Modifier.size(16.dp).rotate(if (expanded) 90f else 0f), tint = colors.onSurfaceVariant)
                Text(ui.t("Game Effects & Speed"), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    ui.t(if (mobilePerfEnabled) "On" else "Off"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (mobilePerfEnabled) colors.primary else colors.onSurfaceVariant,
                )
                LauncherSwitch(
                    checked = mobilePerfEnabled,
                    onCheckedChange = { toggleSuite(it) },
                )
            }
        }
        if (!expanded) return@SettingsPanel
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.primaryContainer,
                        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            ui.t("Best for your phone: {tier}").replace("{tier}", ui.t(tierTitle(recommendedTier))),
                            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onPrimaryContainer,
                        )
                    }
                    if (mobilePerfEnabled && activeTier == "custom") {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surfaceVariant,
                            border = BorderStroke(1.dp, colors.outline),
                        ) {
                            Text(
                                ui.t("Custom configuration"),
                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LauncherButton(onClick = { ui.action("engineEffects.applyRecommended") }) {
                        Text(ui.t("Apply Recommended"), fontSize = 11.sp)
                    }
                    if (mobilePerfEnabled && activeTier != recommendedTier) {
                        LauncherButton(onClick = { saveTier(recommendedTier) }) {
                            Text(ui.t("Restore recommended"), fontSize = 11.sp)
                        }
                    }
                }
            }

            if (!mobilePerfEnabled) {
                Text(
                    ui.t("Currently Off (using vanilla game effects). Flip the switch above or tap any preset below to turn it on."),
                    boxStyle,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                )
            }

            if (perfFixesConflict != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(warnBg, shape)
                        .border(1.dp, warnBorder, shape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        ui.t("⚠ \"{mods}\" mod is enabled and conflicts with the launcher's local performance fixes.")
                            .replace("{mods}", perfFixesConflict.modNames.joinToString(ui.t(", "))),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = warnColor,
                        fontWeight = FontWeight.Medium,
                    )
                    LauncherButton(
                        onClick = { ui.disablePerfFixesMod(perfFixesConflict.modIds, perfFixesConflict.modNames) },
                        highlighted = true,
                    ) {
                        Text(ui.t("Disable Mod"), fontSize = 11.sp)
                    }
                }
            }

            if (detectedOptMods.isNotEmpty()) {
                val modNames = detectedOptMods.joinToString(", ")
                if (mobilePerfEnabled) {
                    Text(
                        ui.t("⚠ Optimization mod detected ({mods}). Stacking it with Game Effects & Speed can lower FPS — turn one off if FPS drops.")
                            .replace("{mods}", modNames),
                        Modifier
                            .fillMaxWidth()
                            .background(warnBg, shape)
                            .border(1.dp, warnBorder, shape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = warnColor,
                        fontWeight = FontWeight.Medium,
                    )
                } else {
                    Text(
                        ui.t("Optimization mod detected ({mods}) — keeping this off avoids double-optimization conflicts.").replace("{mods}", modNames),
                        boxStyle,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                effectTierOptions.chunked(columns).forEach { group ->
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        group.forEach { option ->
                            val active = mobilePerfEnabled && activeTier == option.id
                            val isRecommended = recommendedTier == option.id
                            val lightTml = LocalLauncherSkin.current == "tml" && isLight
                            val fill = if (lightTml) (if (active) Color(0xffd3e0f5) else Color(0xffe3ebf9))
                            else if (active) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.62f)
                            val rim = if (LocalLauncherSkin.current == "tml" && !active) Modifier.tmlRim(shape) else Modifier
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .heightIn(min = 66.dp)
                                    .then(rim)
                                    .clip(shape)
                                    .background(fill)
                                    .border(
                                        if (active) 2.dp else 1.dp,
                                        if (active) colors.primary else if (lightTml) Color(0xff24365c) else colors.onSurfaceVariant,
                                        shape,
                                    )
                                    .selectable(active, role = Role.RadioButton) { saveTier(option.id) }
                                    .padding(9.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        ui.t(option.name),
                                        Modifier.weight(1f),
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val badgeLabel = if (isRecommended) ui.t("Best") else ui.t(option.tag)
                                    Text(
                                        badgeLabel,
                                        Modifier
                                            .background(
                                                if (active || isRecommended) colors.primary else colors.primaryContainer,
                                                shape,
                                            )
                                            .padding(horizontal = 4.dp),
                                        color = if (active || isRecommended) colors.onPrimary else colors.onSurfaceVariant,
                                        fontSize = 9.5.sp,
                                        lineHeight = 15.sp,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    ui.t(option.summary),
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (mobilePerfEnabled && (isAboveRecommendedTier || isCustomOverloaded)) {
                val warnMessage = when {
                    isAboveRecommendedTier && recommendedTier == "low" ->
                        ui.t("⚠ Your phone is best suited for Low-End. Picking {selected} may cause lag, frame drops, or overheating.")
                            .replace("{selected}", ui.t(tierTitle(activeTier)))
                    isAboveRecommendedTier ->
                        ui.t("⚠ Your phone is recommended for {rec}. Picking {selected} works your phone harder and may lower FPS or run hotter.")
                            .replace("{rec}", ui.t(tierTitle(recommendedTier)))
                            .replace("{selected}", ui.t(tierTitle(activeTier)))
                    else ->
                        ui.t("⚠ Your custom effects are above your phone's comfort range and may cause lower FPS or heat in big fights.")
                }
                Text(
                    warnMessage,
                    Modifier
                        .fillMaxWidth()
                        .background(warnBg, shape)
                        .border(1.dp, warnBorder, shape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = warnColor,
                    fontWeight = FontWeight.Medium,
                )
            }

            if (mobilePerfEnabled) {
                val guideTier = effectTierOptions.find { it.id == activeTier }
                    ?: effectTierOptions.find { it.id == recommendedTier }
                    ?: effectTierOptions[1]
                val guideText = if (activeTier == "custom") {
                    ui.t("Custom settings active. Tap \"{tier}\" above anytime to jump back to the safest setup for your phone.")
                        .replace("{tier}", ui.t(tierTitle(recommendedTier)))
                } else {
                    ui.t(guideTier.guide)
                }
                Column(boxStyle, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        guideText,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = colors.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            ui.t("Pairs best with:"),
                            Modifier.align(Alignment.CenterVertically),
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant,
                        )
                        guideTier.pairChips.forEach { chip ->
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.surface,
                                border = BorderStroke(1.dp, colors.outline),
                            ) {
                                Text(
                                    ui.t(chip),
                                    Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            val lightingLabel = when (lightingBudget) {
                1 -> "Smooth"
                2 -> "Fast"
                3 -> "Faster"
                else -> "Fastest"
            }
            val rtLabel = when (rtCadence) {
                0 -> "Off"
                1 -> "Empty Skip"
                2 -> "2x Balanced"
                3 -> "3x Faster"
                else -> "4x Max"
            }
            val thermalLabel = when (thermalMode) {
                "on" -> "On"
                "light" -> "Mild"
                else -> "Off"
            }

            FlowRow(
                boxStyle,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "${ui.t("Particles")} $effectiveDust · ${ui.t("Lighting")} ${ui.t(lightingLabel)} · ${ui.t("World Cache")} ${ui.t(rtLabel)} · ${ui.t("Cooling")} ${ui.t(thermalLabel)}",
                    Modifier.align(Alignment.CenterVertically),
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                )
                Box(
                    Modifier
                        .height(28.dp)
                        .clickable { customizeOpen = !customizeOpen }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        ui.t(if (customizeOpen) "Hide settings" else "Customize settings"),
                        fontSize = 11.sp,
                        color = colors.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (customizeOpen) {
                Column(
                    boxStyle,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 1. Particle Limit slider + quick chips
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(ui.t("Particle Limit"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    ui.t("How many sparks, dust, and spell effects show on screen at once."),
                                    fontSize = 10.5.sp,
                                    lineHeight = 15.sp,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.surfaceVariant.copy(alpha = 0.75f),
                                border = BorderStroke(1.dp, colors.outlineVariant),
                            ) {
                                Text(
                                    effectiveDust.toString(),
                                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Slider(
                            value = effectiveDust.toFloat(),
                            onValueChange = { raw ->
                                val stepped = ((raw / 50f).roundToInt() * 50)
                                    .coerceIn(EngineEffectsConfig.MIN_DUST_BUDGET, EngineEffectsConfig.MAX_DUST_BUDGET)
                                dragDust = stepped
                            },
                            onValueChangeFinished = {
                                val next = dragDust ?: return@Slider
                                dragDust = null
                                pendingDust = if (next == savedDust) null else next
                                savePatch("MaxActiveDustBudget" to next)
                            },
                            valueRange = EngineEffectsConfig.MIN_DUST_BUDGET.toFloat()..EngineEffectsConfig.MAX_DUST_BUDGET.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                250 to "250",
                                600 to "${ui.t("Low")} · 600",
                                1500 to "1500",
                                2000 to "${ui.t("Medium")} · 2000",
                                3500 to "${ui.t("High")} · 3500",
                                6000 to "${ui.t("Maximum")} · 6000",
                            ).forEach { (budget, label) ->
                                LauncherButton(
                                    onClick = {
                                        dragDust = null
                                        pendingDust = if (budget == savedDust) null else budget
                                        savePatch("MaxActiveDustBudget" to budget)
                                    },
                                    selected = effectiveDust == budget,
                                ) { Text(label, fontSize = 11.sp) }
                            }
                        }
                        if (effectiveDust > dustCeiling) {
                            Text(
                                ui.t("⚠ Above your phone's comfort range — this option may result in lower performance in big fights."),
                                fontSize = 10.5.sp,
                                lineHeight = 15.sp,
                                color = warnColor,
                            )
                        }
                    }

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 2. Cool Down When Hot (On / Light / Off)
                    EffectChoiceGroup(
                        title = ui.t("Cool Down When Hot"),
                        subtitle = ui.t("Lowers some effects automatically if your phone gets hot to prevent lag."),
                        options = listOf(
                            "on" to ui.t("On"),
                            "light" to ui.t("Mild"),
                            "off" to ui.t("Off"),
                        ),
                        selectedId = thermalMode,
                        warning = when {
                            thermalMode == "off" && recommendedTier != "flagship" ->
                                ui.t("⚠ Turning this off may result in lower performance or overheating during long play.")
                            thermalMode == "light" && recommendedTier == "low" ->
                                ui.t("⚠ Low-End phones work best with On so your phone stays smooth when warm.")
                            else -> null
                        },
                        warnColor = warnColor,
                        onSelect = { mode -> savePatch("ThermalStepDownMode" to mode) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 3. Lighting Smoothness (1..4)
                    EffectChoiceGroup(
                        title = ui.t("Lighting Smoothness"),
                        subtitle = ui.t("How often torches and glow update. Slower updates give better FPS."),
                        options = listOf(
                            "1" to ui.t("Smooth"),
                            "2" to ui.t("Fast"),
                            "3" to ui.t("Faster"),
                            "4" to ui.t("Fastest"),
                        ),
                        selectedId = lightingBudget.toString(),
                        warning = if (lightingBudget == 1 && recommendedTier == "low") {
                            ui.t("⚠ Smooth lighting works harder on Low-End phones and may result in lower performance.")
                        } else null,
                        warnColor = warnColor,
                        onSelect = { id ->
                            id.toIntOrNull()?.let { savePatch("LightingUpdateBudget" to it) }
                        },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 4. Smart World Layer Cache (RenderTargetCadence 0..4)
                    EffectChoiceGroup(
                        title = ui.t("Smart World Layer Cache"),
                        subtitle = ui.t("Skips rebuilding empty or unchanged tile, wall, and water layers. Huge FPS boost on every phone with no visual loss."),
                        options = listOf(
                            "0" to ui.t("Off"),
                            "1" to ui.t("Empty Skip"),
                            "2" to ui.t("2x Balanced"),
                            "3" to ui.t("3x Faster"),
                            "4" to ui.t("4x Max"),
                        ),
                        selectedId = rtCadence.toString(),
                        warning = if (rtCadence == 0) {
                            ui.t("⚠ Turning off World Layer Cache drops FPS noticeably in modded worlds.")
                        } else null,
                        warnColor = warnColor,
                        onSelect = { id ->
                            id.toIntOrNull()?.let { savePatch("RenderTargetCadence" to it) }
                        },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 4. Off-Screen Effect Range
                    EffectChoiceGroup(
                        title = ui.t("Off-Screen Effect Range"),
                        subtitle = ui.t("How far outside your screen particles stay active."),
                        options = listOf(
                            "tight" to ui.t("Close (Less Lag)"),
                            "normal" to ui.t("Regular"),
                        ),
                        selectedId = if (lowEndMargins) "tight" else "normal",
                        warning = if (!lowEndMargins && recommendedTier == "low") {
                            ui.t("⚠ Normal range runs more off-screen effects and may result in lower performance on Low-End phones.")
                        } else null,
                        warnColor = warnColor,
                        onSelect = { id -> savePatch("LowEndCullMargins" to (id == "tight")) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 5. Speed-boost switches
                    EffectToggleRow(
                        title = ui.t("Skip Off-Screen Particles"),
                        subtitle = ui.t("Stops running sparks and debris you can't see on screen."),
                        checked = skipOffscreenParticles,
                        warning = if (!skipOffscreenParticles && recommendedTier != "flagship") {
                            ui.t("⚠ Turning this off may result in lower performance.")
                        } else null,
                        warnColor = warnColor,
                        onCheckedChange = { checked ->
                            savePatch(
                                "OffscreenDustCulling" to checked,
                                "OffscreenGoreCulling" to checked,
                            )
                        },
                    )
                    EffectToggleRow(
                        title = ui.t("Skip Off-Screen Visuals"),
                        subtitle = ui.t("Skips drawing visual-only effects outside your screen (no visual change)."),
                        checked = skipOffscreenVisuals,
                        warning = if (!skipOffscreenVisuals) ui.t("⚠ Turning this off may result in lower performance.") else null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("OffscreenVisualDrawCulling" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Faster Block Drawing"),
                        subtitle = ui.t("Draws blocks and walls faster (no visual change)."),
                        checked = tileBatching,
                        warning = if (!tileBatching) ui.t("⚠ Turning this off may result in lower performance.") else null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("TileBatching" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Reduce Mini-Freezes"),
                        subtitle = ui.t("Smooths out sudden stutter spikes while exploring (no visual change)."),
                        checked = reduceMiniFreezes,
                        warning = if (!reduceMiniFreezes) ui.t("⚠ Turning this off may result in lower performance.") else null,
                        warnColor = warnColor,
                        onCheckedChange = { checked ->
                            savePatch(
                                "GcSustainedLowLatency" to checked,
                                "HotLoopPooling" to checked,
                            )
                        },
                    )
                    EffectToggleRow(
                        title = ui.t("Faster Glow & Lighting"),
                        subtitle = ui.t("Speeds up torch glow and game asset loading (no visual change)."),
                        checked = fasterGlow,
                        warning = if (!fasterGlow) ui.t("⚠ Turning this off may result in lower performance.") else null,
                        warnColor = warnColor,
                        onCheckedChange = { checked ->
                            savePatch(
                                "SimdLightBlur" to checked,
                                "AssetLookupCache" to checked,
                            )
                        },
                    )
                    EffectToggleRow(
                        title = ui.t("Multi-Core Boost"),
                        subtitle = ui.t("Helps your phone's fast CPU cores share work better (no visual change)."),
                        checked = multiCoreBoost,
                        warning = if (!multiCoreBoost && recommendedTier != "flagship") ui.t("⚠ Turning this off may result in lower performance.") else null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BigLittleParallelTuning" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 6. Memory & Asset Loading optimizations
                    Text(
                        ui.t("Memory & Asset Loading"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("Compact Memory & Pool Trimming"),
                        subtitle = ui.t("Deduplicates bestiary entries, trims shared array pools, and clears unloaded mod references to cut RAM usage in heavy modpacks."),
                        checked = compactMemory,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("CompactMemory" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Pool Asset Buffers"),
                        subtitle = ui.t("Reuses large raw-image and XNB decompression buffers to reduce RAM spikes and loading hitches."),
                        checked = poolAssetBuffers,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("PoolAssetBuffers" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Lazy Music Decoding"),
                        subtitle = ui.t("Opens modded music streams only when played and closes idle tracks automatically, saving significant RAM in music packs."),
                        checked = lazyMusic,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("LazyMusic" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Trim Hook IL Memory"),
                        subtitle = ui.t("Releases redundant MonoMod IL clone caches after mod load to save tens of MB of RAM (restored automatically before unload)."),
                        checked = trimHookMemory,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("TrimHookMemory" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Lazy Texture Loading (Experimental)"),
                        subtitle = ui.t("Defers loading mod textures until first drawn to sharply cut RAM/VRAM usage; may cause a brief first-frame hitch on some mod sprites."),
                        checked = lazyTextures,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("LazyTextures" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Background Vanilla Texture Preload (Experimental)"),
                        subtitle = ui.t("Pre-decompresses nearby vanilla XNB textures in the background (24 MB cap) to reduce first-frame hitches when entering new areas."),
                        checked = backgroundXnbPreload,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BackgroundXnbPreload" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 7. Rendering, UI & Modpack Fixes
                    Text(
                        ui.t("Rendering, UI & Modpack Fixes"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("Heavy Modpack Optimizations"),
                        subtitle = ui.t("Built-in targeted fixes for high-overhead hot paths in Calamity, Luminance, Calamity Entropy, Calamity Overhaul, InnoVault, Fargo's, Magic Storage, Recipe Browser, Realistic Sky, and more."),
                        checked = modPackFixes,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("ModPackFixes" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Reuse & Cache UI Layer List"),
                        subtitle = ui.t("Reuses the per-frame UI layer list and caches mod layer edits per tick while keeping mobile touch controls responsive."),
                        checked = interfaceListPerTick,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("InterfaceListPerTick" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Pre-frame World Sections"),
                        subtitle = ui.t("Pre-frames nearby unfinished tile sections along camera movement under a small per-tick budget to prevent exploration stutters."),
                        checked = preframeSections,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("PreframeSections" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 8. High-FPS Advanced Optimizations
                    Text(
                        ui.t("High-FPS Optimizations (>60 FPS)"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("Spread Singleplayer World Update (Experimental)"),
                        subtitle = ui.t("Spreads singleplayer world updates into half-tick intervals above 60 FPS for smoother frame pacing."),
                        checked = spreadWorldUpdate,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("SpreadWorldUpdate" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Background Light Blur (Experimental)"),
                        subtitle = ui.t("Runs lighting blur passes on a background thread to reduce main-thread frame time."),
                        checked = blurLightInBackground,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BlurLightInBackground" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Replay Entity Draws Between Ticks (Experimental)"),
                        subtitle = ui.t("Reuses unchanged NPC, projectile, player, and dust draw vertices between render frames above 60 FPS."),
                        checked = replayEntityDraws,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("ReplayEntityDraws" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Split Tick Updates (HighFPSSupport)"),
                        subtitle = ui.t("Splits singleplayer world updates into 4 sub-stages when HighFPSSupport motion interpolation is active."),
                        checked = splitTicks,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("SplitTicks" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 9. Multiplayer Optimizations
                    Text(
                        ui.t("Multiplayer Optimizations"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("Block Client Ghost Spawns"),
                        subtitle = ui.t("Blocks stray client-side NPC spawns triggered when mining modded tiles in multiplayer, preventing ghost enemies."),
                        checked = blockClientTileSpawns,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BlockClientTileSpawns" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Multiplayer Tile Streaming"),
                        subtitle = ui.t("Holds velocity smoothly at unloaded section edges on clients and streams upcoming sections ahead of player velocity on hosts."),
                        checked = tileStreaming,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("TileStreaming" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Smooth Remote Players"),
                        subtitle = ui.t("Smoothly blends server position corrections for other players in multiplayer so movement looks less jittery."),
                        checked = smoothOtherPlayers,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("SmoothOtherPlayers" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Multiplayer Low-End Throttle"),
                        subtitle = ui.t("Throttles far off-screen non-boss entities to 1/6 update rate in multiplayer to reduce client lag on lower-end phones."),
                        checked = weakPcMode,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("WeakPcMode" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("Hide Other Players' Attacks"),
                        subtitle = ui.t("Skips updating and drawing other players' friendly attack projectiles in multiplayer while keeping healing, enemy, and PvP projectiles."),
                        checked = hideOtherPlayersAttacks,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("HideOtherPlayersAttacks" to it) },
                    )
                }
            }

            Text(
                ui.t("Adjusts in-game particles, lighting, and speed tricks only — never changes resolution, RAM, or Performance Profile. Saved per instance to userdata/PerfConfig.json; applies on next launch."),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EffectChoiceGroup(
    title: String,
    subtitle: String,
    options: List<Pair<String, String>>,
    selectedId: String,
    warning: String?,
    warnColor: Color,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, fontSize = 10.5.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (id, label) ->
                LauncherButton(
                    onClick = { onSelect(id) },
                    selected = selectedId == id,
                ) { Text(label, fontSize = 11.sp) }
            }
        }
        if (warning != null) {
            Text(warning, fontSize = 10.5.sp, lineHeight = 15.sp, color = warnColor)
        }
    }
}

@Composable
private fun EffectToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    warning: String?,
    warnColor: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LauncherSwitch(checked = checked, onCheckedChange = onCheckedChange)
        }
        if (warning != null) {
            Text(warning, fontSize = 10.5.sp, lineHeight = 15.sp, color = warnColor)
        }
    }
}
