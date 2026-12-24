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
import app.com.tmlpocket.feature.launcher.EngineEffectsConfig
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
        name = "低配",
        tag = "最流畅",
        summary = "粒子更少，画面更流畅",
        guide = "适合旧手机或大型模组包，减少多余火花与特效，让 Boss 战保持流畅。",
        pairChips = listOf("60 FPS", "75% 分辨率", "节省纹理内存：开"),
    ),
    EffectTierOption(
        id = "mid",
        name = "中配",
        tag = "均衡",
        summary = "画面与流畅度兼顾",
        guide = "最适合日常游玩，画面接近原版，同时明显减少大型模组战斗卡顿。",
        pairChips = listOf("60 FPS", "均衡 / 高性能", "自动内存"),
    ),
    EffectTierOption(
        id = "high",
        name = "高配",
        tag = "好看",
        summary = "粒子更多，发热轻度保护",
        guide = "适合性能较强的手机，保留丰富特效，仅在手机发烫时轻度削减。",
        pairChips = listOf("60 FPS", "高性能模式", "100% 分辨率"),
    ),
    EffectTierOption(
        id = "flagship",
        name = "旗舰",
        tag = "最高画质",
        summary = "粒子与特效拉满",
        guide = "适合旗舰游戏手机，保留完整原版粒子，同时享有世界图层缓存提速。",
        pairChips = listOf("60–120 FPS", "高 / 极限性能", "100% 分辨率"),
    ),
    EffectTierOption(
        id = "ultra",
        name = "超极限",
        tag = "极限",
        summary = "粒子 250 · 4x 极限缓存 · 温控关 · 全开提速",
        guide = "面向极限帧率与大型模组压测：粒子降至 250、光照更快、4x 极限图层缓存、关闭温控降负载并启用全部 24 项提速开关。",
        pairChips = listOf("无限制 FPS", "超极限性能", "全开提速"),
    ),
)

private fun tierTitle(id: String): String =
    effectTierOptions.find { it.id == id }?.name ?: "中配"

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
                    .clickable(role = Role.Button, onClickLabel = ui.t(if (expanded) "收起详情" else "展开详情")) { expanded = !expanded }
                    .heightIn(min = 48.dp).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.launcher_chevron), null,
                    Modifier.size(16.dp).rotate(if (expanded) 90f else 0f), tint = colors.onSurfaceVariant)
                Text(ui.t("游戏特效与流畅度"), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    ui.t(if (mobilePerfEnabled) "开启" else "关"),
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
                            ui.t("最适合本机：{tier}").replace("{tier}", ui.t(tierTitle(recommendedTier))),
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
                                ui.t("自定义配置"),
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
                        Text(ui.t("一键应用本机推荐配置"), fontSize = 11.sp)
                    }
                    if (mobilePerfEnabled && activeTier != recommendedTier) {
                        LauncherButton(onClick = { saveTier(recommendedTier) }) {
                            Text(ui.t("恢复推荐"), fontSize = 11.sp)
                        }
                    }
                }
            }

            if (!mobilePerfEnabled) {
                Text(
                    ui.t("当前已关闭（使用原版游戏特效）。打开右上角开关或点击下方任意档位即可启用。"),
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
                        ui.t("⚠ 检测到已启用「{mods}」模组，会与启动器内置的本地性能优化冲突。")
                            .replace("{mods}", perfFixesConflict.modNames.joinToString("、")),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = warnColor,
                        fontWeight = FontWeight.Medium,
                    )
                    LauncherButton(
                        onClick = { ui.disablePerfFixesMod(perfFixesConflict.modIds, perfFixesConflict.modNames) },
                        highlighted = true,
                    ) {
                        Text(ui.t("禁用模组"), fontSize = 11.sp)
                    }
                }
            }

            if (detectedOptMods.isNotEmpty()) {
                val modNames = detectedOptMods.joinToString(", ")
                if (mobilePerfEnabled) {
                    Text(
                        ui.t("⚠ 检测到已启用性能优化模组（{mods}）。同时开启本项可能导致重复挂钩并降低帧率，建议关闭本项或停用冲突模组。")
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
                        ui.t("已检测到性能优化模组（{mods}），保持关闭可避免重复优化冲突。").replace("{mods}", modNames),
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
                                    val badgeLabel = if (isRecommended) ui.t("最适合") else ui.t(option.tag)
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
                        ui.t("⚠ 本机最适合「低配」。选择「{selected}」可能导致游戏卡顿、掉帧或手机发烫。")
                            .replace("{selected}", ui.t(tierTitle(activeTier)))
                    isAboveRecommendedTier ->
                        ui.t("⚠ 本机推荐「{rec}」。选择「{selected}」会增加手机负担，可能降低帧率或更容易发烫。")
                            .replace("{rec}", ui.t(tierTitle(recommendedTier)))
                            .replace("{selected}", ui.t(tierTitle(activeTier)))
                    else ->
                        ui.t("⚠ 当前自定义特效高于本机建议范围，战斗特效多时可能导致掉帧或发烫。")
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
                    ui.t("当前为自定义设置。点击上方「{tier}」可随时一键恢复最稳妥的推荐配置。")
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
                            ui.t("建议搭配："),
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
                1 -> "最顺滑"
                2 -> "较快"
                3 -> "更快"
                else -> "最快"
            }
            val rtLabel = when (rtCadence) {
                0 -> "关"
                1 -> "仅空图层"
                2 -> "2x 均衡"
                3 -> "3x 更快"
                else -> "4x 极限"
            }
            val thermalLabel = when (thermalMode) {
                "on" -> "开启"
                "light" -> "轻度"
                else -> "关"
            }

            FlowRow(
                boxStyle,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "${ui.t("粒子")} $effectiveDust · ${ui.t("光照")} ${ui.t(lightingLabel)} · ${ui.t("图层缓存")} ${ui.t(rtLabel)} · ${ui.t("温控")} ${ui.t(thermalLabel)}",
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
                        ui.t(if (customizeOpen) "收起自定义" else "自定义细节"),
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
                                Text(ui.t("粒子数量上限"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    ui.t("屏幕上同时能显示的火花、尘土与爆炸特效数量。"),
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
                                600 to "${ui.t("低")} · 600",
                                1500 to "1500",
                                2000 to "${ui.t("中")} · 2000",
                                3500 to "${ui.t("高")} · 3500",
                                6000 to "${ui.t("最高")} · 6000",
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
                                ui.t("⚠ 粒子上限超过本机建议范围，战斗特效多时可能导致掉帧。"),
                                fontSize = 10.5.sp,
                                lineHeight = 15.sp,
                                color = warnColor,
                            )
                        }
                    }

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 2. Cool Down When Hot (On / Light / Off)
                    EffectChoiceGroup(
                        title = ui.t("发烫自动降负载"),
                        subtitle = ui.t("手机变热时自动减少部分特效，防止掉帧卡顿。"),
                        options = listOf(
                            "on" to ui.t("开启"),
                            "light" to ui.t("轻度"),
                            "off" to ui.t("关"),
                        ),
                        selectedId = thermalMode,
                        warning = when {
                            thermalMode == "off" && recommendedTier != "flagship" ->
                                ui.t("⚠ 关闭温控保护可能导致手机发烫后严重掉帧。")
                            thermalMode == "light" && recommendedTier == "low" ->
                                ui.t("⚠ 低配手机建议使用「开启」，避免长时间游玩发烫卡顿。")
                            else -> null
                        },
                        warnColor = warnColor,
                        onSelect = { mode -> savePatch("ThermalStepDownMode" to mode) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 3. Lighting Smoothness (1..4)
                    EffectChoiceGroup(
                        title = ui.t("光照更新速度"),
                        subtitle = ui.t("灯光和火把的刷新频率；更新越慢越省性能。"),
                        options = listOf(
                            "1" to ui.t("最顺滑"),
                            "2" to ui.t("较快"),
                            "3" to ui.t("更快"),
                            "4" to ui.t("最快"),
                        ),
                        selectedId = lightingBudget.toString(),
                        warning = if (lightingBudget == 1 && recommendedTier == "low") {
                            ui.t("⚠ 低配手机使用「最顺滑」光照可能导致帧率下降。")
                        } else null,
                        warnColor = warnColor,
                        onSelect = { id ->
                            id.toIntOrNull()?.let { savePatch("LightingUpdateBudget" to it) }
                        },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 4. Smart World Layer Cache (RenderTargetCadence 0..4)
                    EffectChoiceGroup(
                        title = ui.t("智能世界图层缓存"),
                        subtitle = ui.t("跳过重绘空白或未变化的方块、背景墙与水面图层；所有手机大幅提速且无画面损失。"),
                        options = listOf(
                            "0" to ui.t("关"),
                            "1" to ui.t("仅空图层"),
                            "2" to ui.t("2x 均衡"),
                            "3" to ui.t("3x 更快"),
                            "4" to ui.t("4x 极限"),
                        ),
                        selectedId = rtCadence.toString(),
                        warning = if (rtCadence == 0) {
                            ui.t("⚠ 关闭图层缓存会显著降低大型模组中的帧率。")
                        } else null,
                        warnColor = warnColor,
                        onSelect = { id ->
                            id.toIntOrNull()?.let { savePatch("RenderTargetCadence" to it) }
                        },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 4. Off-Screen Effect Range
                    EffectChoiceGroup(
                        title = ui.t("屏幕外特效范围"),
                        subtitle = ui.t("离屏幕边缘多远的粒子继续计算。"),
                        options = listOf(
                            "tight" to ui.t("较近（更省性能）"),
                            "normal" to ui.t("正常"),
                        ),
                        selectedId = if (lowEndMargins) "tight" else "normal",
                        warning = if (!lowEndMargins && recommendedTier == "low") {
                            ui.t("⚠ 低配手机使用「正常」范围会计算更多屏幕外特效，可能降低帧率。")
                        } else null,
                        warnColor = warnColor,
                        onSelect = { id -> savePatch("LowEndCullMargins" to (id == "tight")) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 5. Speed-boost switches
                    EffectToggleRow(
                        title = ui.t("跳过屏幕外粒子"),
                        subtitle = ui.t("不计算看不见的火花与碎片，大幅减少卡顿。"),
                        checked = skipOffscreenParticles,
                        warning = if (!skipOffscreenParticles && recommendedTier != "flagship") {
                            ui.t("⚠ 关闭此项可能导致帧率下降或画面卡顿。")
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
                        title = ui.t("跳过屏幕外视觉效果"),
                        subtitle = ui.t("不绘制屏幕外的纯视觉元素（无画面变化）。"),
                        checked = skipOffscreenVisuals,
                        warning = if (!skipOffscreenVisuals) ui.t("⚠ 关闭此项可能导致帧率下降或画面卡顿。") else null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("OffscreenVisualDrawCulling" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("更快的方块绘制"),
                        subtitle = ui.t("用更快的方式绘制方块和墙壁（无画面变化）。"),
                        checked = tileBatching,
                        warning = if (!tileBatching) ui.t("⚠ 关闭此项可能导致帧率下降或画面卡顿。") else null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("TileBatching" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("减少突然卡顿"),
                        subtitle = ui.t("优化内存回收与复用，减少探索时的瞬间卡顿（无画面变化）。"),
                        checked = reduceMiniFreezes,
                        warning = if (!reduceMiniFreezes) ui.t("⚠ 关闭此项可能导致帧率下降或画面卡顿。") else null,
                        warnColor = warnColor,
                        onCheckedChange = { checked ->
                            savePatch(
                                "GcSustainedLowLatency" to checked,
                                "HotLoopPooling" to checked,
                            )
                        },
                    )
                    EffectToggleRow(
                        title = ui.t("更快的发光与光照"),
                        subtitle = ui.t("加速火把发光与资源读取（无画面变化）。"),
                        checked = fasterGlow,
                        warning = if (!fasterGlow) ui.t("⚠ 关闭此项可能导致帧率下降或画面卡顿。") else null,
                        warnColor = warnColor,
                        onCheckedChange = { checked ->
                            savePatch(
                                "SimdLightBlur" to checked,
                                "AssetLookupCache" to checked,
                            )
                        },
                    )
                    EffectToggleRow(
                        title = ui.t("多核处理器加速"),
                        subtitle = ui.t("让手机的大核心更高效地分担游戏计算（无画面变化）。"),
                        checked = multiCoreBoost,
                        warning = if (!multiCoreBoost && recommendedTier != "flagship") ui.t("⚠ 关闭此项可能导致帧率下降或画面卡顿。") else null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BigLittleParallelTuning" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 6. Memory & Asset Loading optimizations
                    Text(
                        ui.t("内存与资源加载优化"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("内存精简与对象池回收"),
                        subtitle = ui.t("去重图鉴数据、自动修剪共享数组池并清理已卸载模组残留，降低大型模组包内存占用。"),
                        checked = compactMemory,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("CompactMemory" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("资源解压缓冲区复用"),
                        subtitle = ui.t("复用原图与 XNB 解压大缓冲区，减少加载与切图时的内存峰值与卡顿。"),
                        checked = poolAssetBuffers,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("PoolAssetBuffers" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("音乐按需解码"),
                        subtitle = ui.t("仅在播放时打开模组音乐流，静默一段时间后自动释放，大幅节省音乐包内存。"),
                        checked = lazyMusic,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("LazyMusic" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("精简挂钩 IL 缓存"),
                        subtitle = ui.t("加载完成后释放 MonoMod 中间代码副本，节省数十 MB 托管内存（卸载前自动恢复）。"),
                        checked = trimHookMemory,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("TrimHookMemory" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("纹理按需加载（实验）"),
                        subtitle = ui.t("推迟加载模组纹理直到首次绘制，可显著降低显存与内存占用；首次绘制个别模组贴图时可能有短暂微卡顿。"),
                        checked = lazyTextures,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("LazyTextures" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("后台预解压附近原版纹理（实验）"),
                        subtitle = ui.t("探索时在后台提前解压附近原版 XNB 纹理（上限 24 MB），减少进入新区域时的首帧卡顿。"),
                        checked = backgroundXnbPreload,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BackgroundXnbPreload" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 7. Rendering, UI & Modpack Fixes
                    Text(
                        ui.t("渲染、界面与大型模组专项优化"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("大型模组包专项优化"),
                        subtitle = ui.t("内置灾厄、Luminance、灾厄熵、灾厄大修、InnoVault、法狗、魔法存储、合成表浏览、真实天空等模组的高开销修复。"),
                        checked = modPackFixes,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("ModPackFixes" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("界面层列表复用与缓存"),
                        subtitle = ui.t("复用每帧界面图层列表并按逻辑帧缓存模组界面修改，保持触控按钮实时响应。"),
                        checked = interfaceListPerTick,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("InterfaceListPerTick" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("探索时区块预构建"),
                        subtitle = ui.t("按镜头移动方向每帧小预算提前构建附近未完成区块，消除高速跑图掉帧。"),
                        checked = preframeSections,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("PreframeSections" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 8. High-FPS Advanced Optimizations
                    Text(
                        ui.t("高帧率进阶优化（>60 FPS）"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("分散单人世界更新（实验）"),
                        subtitle = ui.t("在高于 60 FPS 的单人游戏中将世界更新分散到渲染间隔执行，使帧时间更平稳。"),
                        checked = spreadWorldUpdate,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("SpreadWorldUpdate" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("后台线程光照模糊（实验）"),
                        subtitle = ui.t("在后台线程并行执行光照模糊，减轻主线程压力。"),
                        checked = blurLightInBackground,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BlurLightInBackground" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("实体绘制帧间复用（实验）"),
                        subtitle = ui.t("高帧率模式下在相邻渲染帧间复用未变化实体、玩家与粒子的绘制顶点，降低重复开销。"),
                        checked = replayEntityDraws,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("ReplayEntityDraws" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("拆分游戏刻更新（需 HighFPSSupport）"),
                        subtitle = ui.t("启用 HighFPSSupport 运动插值时将单人世界更新拆分为 4 个子阶段以平滑帧间隔。"),
                        checked = splitTicks,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("SplitTicks" to it) },
                    )

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

                    // 9. Multiplayer Optimizations
                    Text(
                        ui.t("多人联机优化"),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    )
                    EffectToggleRow(
                        title = ui.t("拦截客户端幽灵刷怪"),
                        subtitle = ui.t("联机破坏方块时拦截仅在客户端错误触发的 NPC 生成，避免出现幽灵怪。"),
                        checked = blockClientTileSpawns,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("BlockClientTileSpawns" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("联机区块流式预加载"),
                        subtitle = ui.t("移动遇到未加载区块时平滑暂留速度防穿模，主机端按玩家速度提前发送前方区块。"),
                        checked = tileStreaming,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("TileStreaming" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("平滑远程玩家位移"),
                        subtitle = ui.t("平滑吸收联机其他玩家的服务器位置纠偏瞬移，让多人移动更自然。"),
                        checked = smoothOtherPlayers,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("SmoothOtherPlayers" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("联机弱机降频模式"),
                        subtitle = ui.t("联机时将远离屏幕的非 Boss 实体降至 1/6 更新频率，显著降低低配机联机卡顿。"),
                        checked = weakPcMode,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("WeakPcMode" to it) },
                    )
                    EffectToggleRow(
                        title = ui.t("隐藏其他玩家攻击弹幕"),
                        subtitle = ui.t("联机时不更新也不绘制其他玩家的友方攻击弹幕（保留治疗、敌方攻击与 PvP 弹幕）。"),
                        checked = hideOtherPlayersAttacks,
                        warning = null,
                        warnColor = warnColor,
                        onCheckedChange = { savePatch("HideOtherPlayersAttacks" to it) },
                    )
                }
            }

            Text(
                ui.t("仅调整游戏内的粒子、光照与提速项，不会改动分辨率、内存或性能模式。按实例保存到 userdata/PerfConfig.json，下次启动生效。"),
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
