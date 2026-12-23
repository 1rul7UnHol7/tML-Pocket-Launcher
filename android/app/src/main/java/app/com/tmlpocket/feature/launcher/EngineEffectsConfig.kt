package app.com.tmlpocket.feature.launcher

import android.content.Context
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.util.Locale
import org.json.JSONObject

/** Hardware tier recommendation and userdata/PerfConfig.json persistence for Game Effects & Speed. */
object EngineEffectsConfig {
    const val FILE_NAME = "PerfConfig.json"
    const val MIN_DUST_BUDGET = 100
    const val MAX_DUST_BUDGET = 6000
    const val MIN_LIGHTING_BUDGET = 1
    const val MAX_LIGHTING_BUDGET = 4
    const val MIN_RT_CADENCE = 0
    const val MAX_RT_CADENCE = 4
    private const val DEVICE_CACHE_PREFS = "launcher-device-cache"
    private const val GPU_RENDERER_KEY = "gpu_renderer"
    private const val GLES_VERSION_KEY = "gles_version"

    val TIERS = listOf("low", "mid", "high", "flagship", "ultra")
    val THERMAL_MODES = setOf("on", "light", "off")

    @Volatile
    var cachedGpuRenderer: String = ""
        private set

    @Volatile
    var cachedGlesVersion: String = ""
        private set

    @Volatile
    private var gpuProbed = false

    fun readCachedGpuRenderer(context: Context): String {
        val current = cachedGpuRenderer
        if (current.isNotEmpty()) return current
        val persisted = runCatching {
            context.getSharedPreferences(DEVICE_CACHE_PREFS, Context.MODE_PRIVATE)
                .getString(GPU_RENDERER_KEY, "")
                .orEmpty()
                .trim()
        }.getOrDefault("")
        if (persisted.isNotEmpty()) cachedGpuRenderer = persisted
        return persisted
    }

    fun readCachedGlesVersion(context: Context): String {
        val current = cachedGlesVersion
        if (current.isNotEmpty()) return current
        val persisted = runCatching {
            context.getSharedPreferences(DEVICE_CACHE_PREFS, Context.MODE_PRIVATE)
                .getString(GLES_VERSION_KEY, "")
                .orEmpty()
                .trim()
        }.getOrDefault("")
        if (persisted.isNotEmpty()) cachedGlesVersion = persisted
        return persisted
    }

    fun probeGpuRenderer(context: Context? = null): String {
        if (gpuProbed && cachedGpuRenderer.isNotEmpty()) return cachedGpuRenderer
        if (context != null) {
            readCachedGpuRenderer(context)
            readCachedGlesVersion(context)
        }
        val (detectedRenderer, detectedGles) = runCatching { queryEglStrings() }.getOrDefault("" to "")
        val renderer = detectedRenderer.trim()
        val gles = detectedGles.trim()
        if (renderer.isNotEmpty()) {
            cachedGpuRenderer = renderer
            gpuProbed = true
        }
        if (gles.isNotEmpty()) {
            cachedGlesVersion = gles
        }
        if ((renderer.isNotEmpty() || gles.isNotEmpty()) && context != null) {
            runCatching {
                val edit = context.getSharedPreferences(DEVICE_CACHE_PREFS, Context.MODE_PRIVATE).edit()
                if (renderer.isNotEmpty()) edit.putString(GPU_RENDERER_KEY, renderer)
                if (gles.isNotEmpty()) edit.putString(GLES_VERSION_KEY, gles)
                edit.apply()
            }
        }
        return cachedGpuRenderer
    }

    fun queryVulkanVersion(context: Context): String = runCatching {
        val feature = context.packageManager.systemAvailableFeatures
            .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            ?: return@runCatching ""
        formatVulkanVersion(feature.version)
    }.getOrDefault("")

    internal fun formatVulkanVersion(rawVersion: Int): String {
        if (rawVersion <= 0) return ""
        val major = (rawVersion ushr 22) and 0x3FF
        val minor = (rawVersion ushr 12) and 0x3FF
        return if (major > 0) "Vulkan $major.$minor" else ""
    }

    fun pageSizeKiB(): Int = runCatching {
        (Os.sysconf(OsConstants._SC_PAGESIZE) / 1024L).toInt().coerceAtLeast(4)
    }.getOrDefault(4)

    /** Returns `"vulkan_turnip"` for 64-bit Adreno 6xx/7xx/8xx, otherwise `"native_gles3"`. */
    fun recommendRenderer(gpuRenderer: String, is64Bit: Boolean): String {
        if (!is64Bit) return "native_gles3"
        val normalized = gpuRenderer.trim()
        if (Regex("adreno[^0-9]*([678]\\d\\d)", RegexOption.IGNORE_CASE).containsMatchIn(normalized)) {
            return "vulkan_turnip"
        }
        return "native_gles3"
    }

    private fun queryEglStrings(): Pair<String, String> {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return "" to ""
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return "" to ""
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        try {
            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                return "" to ""
            }
            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return "" to ""
            val surfaceAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttribs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return "" to ""
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return "" to ""
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
            val glVersion = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            return renderer to glVersion
        } finally {
            runCatching {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            if (surface != EGL14.EGL_NO_SURFACE) runCatching { EGL14.eglDestroySurface(display, surface) }
            if (context != EGL14.EGL_NO_CONTEXT) runCatching { EGL14.eglDestroyContext(display, context) }
            // Never call eglTerminate on EGL_DEFAULT_DISPLAY: it is process-wide shared with HWUI/Compose.
            runCatching { EGL14.eglReleaseThread() }
        }
    }

    fun currentSocName(): String =
        if (Build.VERSION.SDK_INT >= 31) {
            Build.SOC_MODEL.orEmpty().trim()
                .takeIf { it.isNotEmpty() && !it.equals(Build.UNKNOWN, ignoreCase = true) }
                ?: Build.HARDWARE.orEmpty().trim()
        } else {
            Build.HARDWARE.orEmpty().trim()
        }

    fun recommendTier(
        soc: String,
        gpu: String,
        cpuCores: Int,
        totalRamMiB: Long,
        is64Bit: Boolean,
    ): String {
        if (!is64Bit || cpuCores <= 4 || totalRamMiB in 1..4608L) return "low"

        val id = "$soc $gpu".lowercase(Locale.ROOT)
        val isFlagshipChip =
            Regex("adreno[^0-9]*(740|750|830|840)").containsMatchIn(id) ||
                Regex("immortalis[- ]*g(715|720|925)").containsMatchIn(id) ||
                Regex("mali[- ]*g925").containsMatchIn(id) ||
                Regex("xclipse[- ]*(940|950)").containsMatchIn(id) ||
                Regex("(sm8550|sm8650|sm8750|mt6985|mt6989|mt6991)").containsMatchIn(id) ||
                Regex("8\\s*(gen\\s*[234]|elite)|dimensity\\s*9[234]00").containsMatchIn(id)

        if (isFlagshipChip) {
            return when {
                totalRamMiB >= 9728L -> "flagship"
                totalRamMiB >= 6656L -> "high"
                else -> "mid"
            }
        }

        val isHighChip =
            Regex("adreno[^0-9]*(650|660|720|725|730|732|735|825)").containsMatchIn(id) ||
                Regex("mali[- ]*g(610|615|710|715|720|78)").containsMatchIn(id) ||
                Regex("xclipse[- ]*920").containsMatchIn(id) ||
                Regex("(sm8250|sm8350|sm8450|sm8475|sm7475|sm7550|sm7675|sm8635|mt6895|mt6897|mt6983)").containsMatchIn(id) ||
                Regex("(snapdragon\\s*(865|870|888|8\\s*gen\\s*1|8s\\s*gen|7\\+\\s*gen)|dimensity\\s*(8[1234]00|9000)|tensor\\s*g[34])").containsMatchIn(id)

        if (isHighChip) {
            return if (totalRamMiB >= 6656L) "high" else "mid"
        }

        val isLowChip =
            Regex("(powervr|rogue|img\\s*ge|mali[- ]*(g31|g52|g57|t[78]|400|450))").containsMatchIn(id) ||
                Regex("adreno[^0-9]*(5[0-4][0-9]|610|612|616|618)").containsMatchIn(id) ||
                Regex("(unisoc|sc98|ums9230|t606|t612|t616|t618|exynos\\s*850)").containsMatchIn(id) ||
                Regex("(helio\\s*(g25|g35|g36|g37|g70|g80|g85|g88|g91|p22|p35)|mt676[2589]|sm4250|sm4350|sm6115|sm6225)").containsMatchIn(id)

        if (isLowChip) return "low"

        return when {
            totalRamMiB >= 11264L -> "high"
            totalRamMiB >= 5632L -> "mid"
            else -> "low"
        }
    }

    fun tierRank(tier: String): Int = when (tier) {
        "low" -> 0
        "mid" -> 1
        "high" -> 2
        "flagship" -> 3
        "ultra" -> 4
        else -> -1
    }

    internal fun presetBigLittleParallelTuning(tier: String): Boolean =
        presetValues(tier)["BigLittleParallelTuning"] as? Boolean ?: true

    internal fun presetValues(tier: String): Map<String, Any> = when (tier) {
        "low" -> linkedMapOf(
            "GcSustainedLowLatency" to true,
            "OffscreenDustCulling" to true,
            "OffscreenGoreCulling" to true,
            "MaxActiveDustBudget" to 600,
            "LightingUpdateBudget" to 2,
            "RenderTargetCadence" to 3,
            "TileBatching" to true,
            "SpriteBatchFastPath" to false,
            "HotLoopPooling" to true,
            "SimdLightBlur" to true,
            "BigLittleParallelTuning" to true,
            "AssetLookupCache" to true,
            "OffscreenVisualDrawCulling" to true,
            "LowEndCullMargins" to true,
            "ThermalAutoStepDown" to true,
            "ThermalStepDownMode" to "on",
            "CompactMemory" to true,
            "PoolAssetBuffers" to true,
            "LazyMusic" to true,
            "TrimHookMemory" to true,
            "LazyTextures" to true,
            "BackgroundXnbPreload" to false,
            "InterfaceListPerTick" to true,
            "PreframeSections" to true,
            "ModPackFixes" to true,
            "SpreadWorldUpdate" to true,
            "BlurLightInBackground" to false,
            "ReplayEntityDraws" to false,
            "SplitTicks" to false,
            "BlockClientTileSpawns" to true,
            "TileStreaming" to true,
            "SmoothOtherPlayers" to true,
            "WeakPcMode" to true,
            "HideOtherPlayersAttacks" to false,
        )

        "high" -> linkedMapOf(
            "GcSustainedLowLatency" to true,
            "OffscreenDustCulling" to true,
            "OffscreenGoreCulling" to true,
            "MaxActiveDustBudget" to 3500,
            "LightingUpdateBudget" to 1,
            "RenderTargetCadence" to 2,
            "TileBatching" to true,
            "SpriteBatchFastPath" to false,
            "HotLoopPooling" to true,
            "SimdLightBlur" to true,
            "BigLittleParallelTuning" to true,
            "AssetLookupCache" to true,
            "OffscreenVisualDrawCulling" to true,
            "LowEndCullMargins" to false,
            "ThermalAutoStepDown" to true,
            "ThermalStepDownMode" to "light",
            "CompactMemory" to true,
            "PoolAssetBuffers" to true,
            "LazyMusic" to true,
            "TrimHookMemory" to true,
            "LazyTextures" to true,
            "BackgroundXnbPreload" to true,
            "InterfaceListPerTick" to true,
            "PreframeSections" to true,
            "ModPackFixes" to true,
            "SpreadWorldUpdate" to true,
            "BlurLightInBackground" to true,
            "ReplayEntityDraws" to true,
            "SplitTicks" to true,
            "BlockClientTileSpawns" to true,
            "TileStreaming" to true,
            "SmoothOtherPlayers" to true,
            "WeakPcMode" to false,
            "HideOtherPlayersAttacks" to false,
        )

        "flagship" -> linkedMapOf(
            "GcSustainedLowLatency" to true,
            "OffscreenDustCulling" to true,
            "OffscreenGoreCulling" to true,
            "MaxActiveDustBudget" to 6000,
            "LightingUpdateBudget" to 1,
            "RenderTargetCadence" to 2,
            "TileBatching" to true,
            "SpriteBatchFastPath" to false,
            "HotLoopPooling" to true,
            "SimdLightBlur" to true,
            "BigLittleParallelTuning" to true,
            "AssetLookupCache" to true,
            "OffscreenVisualDrawCulling" to true,
            "LowEndCullMargins" to false,
            "ThermalAutoStepDown" to true,
            "ThermalStepDownMode" to "light",
            "CompactMemory" to true,
            "PoolAssetBuffers" to true,
            "LazyMusic" to true,
            "TrimHookMemory" to true,
            "LazyTextures" to true,
            "BackgroundXnbPreload" to true,
            "InterfaceListPerTick" to true,
            "PreframeSections" to true,
            "ModPackFixes" to true,
            "SpreadWorldUpdate" to true,
            "BlurLightInBackground" to true,
            "ReplayEntityDraws" to true,
            "SplitTicks" to true,
            "BlockClientTileSpawns" to true,
            "TileStreaming" to true,
            "SmoothOtherPlayers" to true,
            "WeakPcMode" to false,
            "HideOtherPlayersAttacks" to false,
        )

        "ultra" -> presetValues("flagship") + mapOf(
            "MaxActiveDustBudget" to 250,
            "LightingUpdateBudget" to 3,
            "RenderTargetCadence" to 4,
            "LowEndCullMargins" to true,
            "ThermalAutoStepDown" to false,
            "ThermalStepDownMode" to "off",
            "WeakPcMode" to true,
            "HideOtherPlayersAttacks" to true,
        )

        else -> linkedMapOf( // "mid" (recommended)
            "GcSustainedLowLatency" to true,
            "OffscreenDustCulling" to true,
            "OffscreenGoreCulling" to true,
            "MaxActiveDustBudget" to 2000,
            "LightingUpdateBudget" to 1,
            "RenderTargetCadence" to 2,
            "TileBatching" to true,
            "SpriteBatchFastPath" to false,
            "HotLoopPooling" to true,
            "SimdLightBlur" to true,
            "BigLittleParallelTuning" to true,
            "AssetLookupCache" to true,
            "OffscreenVisualDrawCulling" to true,
            "LowEndCullMargins" to false,
            "ThermalAutoStepDown" to true,
            "ThermalStepDownMode" to "on",
            "CompactMemory" to true,
            "PoolAssetBuffers" to true,
            "LazyMusic" to true,
            "TrimHookMemory" to true,
            "LazyTextures" to true,
            "BackgroundXnbPreload" to true,
            "InterfaceListPerTick" to true,
            "PreframeSections" to true,
            "ModPackFixes" to true,
            "SpreadWorldUpdate" to true,
            "BlurLightInBackground" to true,
            "ReplayEntityDraws" to true,
            "SplitTicks" to true,
            "BlockClientTileSpawns" to true,
            "TileStreaming" to true,
            "SmoothOtherPlayers" to true,
            "WeakPcMode" to false,
            "HideOtherPlayersAttacks" to false,
        )
    }

    fun preset(tier: String): JSONObject = JSONObject().apply {
        for ((k, v) in presetValues(tier)) {
            put(k, v)
        }
    }

    fun normalizeThermalMode(raw: Any?, fallback: String = "on"): String = when (raw) {
        is Boolean -> if (raw) "on" else "off"
        is String -> when (raw.trim().lowercase(Locale.ROOT)) {
            "on", "true" -> "on"
            "light" -> "light"
            "off", "false" -> "off"
            else -> fallback
        }
        else -> fallback
    }

    fun detectTier(config: JSONObject): String {
        for (tier in TIERS) {
            val expected = preset(tier)
            if (matchesPreset(config, expected)) return tier
        }
        return "custom"
    }

    internal val EXTENDED_BOOL_DEFAULTS = listOf(
        "CompactMemory" to true,
        "PoolAssetBuffers" to true,
        "LazyMusic" to true,
        "TrimHookMemory" to true,
        "LazyTextures" to true,
        "BackgroundXnbPreload" to true,
        "InterfaceListPerTick" to true,
        "PreframeSections" to true,
        "ModPackFixes" to true,
        "SpreadWorldUpdate" to true,
        "BlurLightInBackground" to true,
        "ReplayEntityDraws" to true,
        "SplitTicks" to true,
        "BlockClientTileSpawns" to true,
        "TileStreaming" to true,
        "SmoothOtherPlayers" to true,
        "WeakPcMode" to false,
        "HideOtherPlayersAttacks" to false,
    )

    private fun matchesPreset(actual: JSONObject, expected: JSONObject): Boolean =
        actual.optInt("MaxActiveDustBudget") == expected.optInt("MaxActiveDustBudget") &&
            actual.optInt("LightingUpdateBudget") == expected.optInt("LightingUpdateBudget") &&
            actual.optInt("RenderTargetCadence", expected.optInt("RenderTargetCadence")) == expected.optInt("RenderTargetCadence") &&
            actual.optBoolean("LowEndCullMargins") == expected.optBoolean("LowEndCullMargins") &&
            normalizeThermalMode(actual.opt("ThermalStepDownMode"), "off") == expected.optString("ThermalStepDownMode") &&
            actual.optBoolean("OffscreenDustCulling") == expected.optBoolean("OffscreenDustCulling") &&
            actual.optBoolean("OffscreenGoreCulling") == expected.optBoolean("OffscreenGoreCulling") &&
            actual.optBoolean("OffscreenVisualDrawCulling") == expected.optBoolean("OffscreenVisualDrawCulling") &&
            actual.optBoolean("TileBatching") == expected.optBoolean("TileBatching") &&
            actual.optBoolean("GcSustainedLowLatency") == expected.optBoolean("GcSustainedLowLatency") &&
            actual.optBoolean("HotLoopPooling") == expected.optBoolean("HotLoopPooling") &&
            actual.optBoolean("SimdLightBlur") == expected.optBoolean("SimdLightBlur") &&
            actual.optBoolean("AssetLookupCache") == expected.optBoolean("AssetLookupCache") &&
            actual.optBoolean("BigLittleParallelTuning") == expected.optBoolean("BigLittleParallelTuning") &&
            EXTENDED_BOOL_DEFAULTS.all { (key, defaultVal) ->
                val expectedVal = expected.optBoolean(key, defaultVal)
                actual.optBoolean(key, expectedVal) == expectedVal
            }

    fun read(userDataDir: File, recommendedTier: String): JSONObject {
        val fallback = preset(recommendedTier)
        val file = File(userDataDir, FILE_NAME)
        val raw = if (file.isFile) {
            runCatching { JSONObject(file.readText()) }.getOrNull()
        } else null
        val merged = normalize(raw, fallback)
        return merged
            .put("tier", detectTier(merged))
            .put("recommendedTier", recommendedTier)
            .put("exists", raw != null)
    }

    fun save(userDataDir: File, patch: JSONObject, recommendedTier: String): JSONObject {
        val requestedTier = patch.optString("tier").trim().lowercase(Locale.ROOT)
        val base = if (requestedTier in TIERS) {
            preset(requestedTier)
        } else {
            val current = read(userDataDir, recommendedTier)
            normalize(patch, current)
        }
        writeAtomically(userDataDir, base)
        return base
            .put("tier", detectTier(base))
            .put("recommendedTier", recommendedTier)
            .put("exists", true)
    }

    fun ensureDefaultOnLaunch(userDataDir: File, recommendedTier: String) {
        val file = File(userDataDir, FILE_NAME)
        if (file.isFile && file.length() > 0L) return
        runCatching { writeAtomically(userDataDir, preset(recommendedTier)) }
    }

    private fun normalize(source: JSONObject?, fallback: JSONObject): JSONObject {
        if (source == null) return JSONObject(fallback.toString())
        fun boolVal(key: String): Boolean =
            if (source.has(key) && source.opt(key) is Boolean) source.optBoolean(key)
            else fallback.optBoolean(key)

        val dustRaw = if (source.has("MaxActiveDustBudget")) source.optInt("MaxActiveDustBudget", fallback.optInt("MaxActiveDustBudget"))
            else fallback.optInt("MaxActiveDustBudget")
        val dust = dustRaw.coerceIn(MIN_DUST_BUDGET, MAX_DUST_BUDGET)

        val lightRaw = if (source.has("LightingUpdateBudget")) source.optInt("LightingUpdateBudget", fallback.optInt("LightingUpdateBudget"))
            else fallback.optInt("LightingUpdateBudget")
        val light = lightRaw.coerceIn(MIN_LIGHTING_BUDGET, MAX_LIGHTING_BUDGET)

        val rtRaw = if (source.has("RenderTargetCadence")) source.optInt("RenderTargetCadence", fallback.optInt("RenderTargetCadence", 2))
            else fallback.optInt("RenderTargetCadence", 2)
        val rtCadence = rtRaw.coerceIn(MIN_RT_CADENCE, MAX_RT_CADENCE)

        val fallbackThermal = normalizeThermalMode(fallback.opt("ThermalStepDownMode"), "on")
        val thermalMode = when {
            source.has("ThermalStepDownMode") -> normalizeThermalMode(source.opt("ThermalStepDownMode"), fallbackThermal)
            source.has("ThermalAutoStepDown") -> normalizeThermalMode(source.opt("ThermalAutoStepDown"), fallbackThermal)
            else -> fallbackThermal
        }

        val normalized = JSONObject()
            .put("GcSustainedLowLatency", boolVal("GcSustainedLowLatency"))
            .put("OffscreenDustCulling", boolVal("OffscreenDustCulling"))
            .put("OffscreenGoreCulling", boolVal("OffscreenGoreCulling"))
            .put("MaxActiveDustBudget", dust)
            .put("LightingUpdateBudget", light)
            .put("RenderTargetCadence", rtCadence)
            .put("TileBatching", boolVal("TileBatching"))
            .put("SpriteBatchFastPath", false)
            .put("HotLoopPooling", boolVal("HotLoopPooling"))
            .put("SimdLightBlur", boolVal("SimdLightBlur"))
            .put("BigLittleParallelTuning", boolVal("BigLittleParallelTuning"))
            .put("AssetLookupCache", boolVal("AssetLookupCache"))
            .put("OffscreenVisualDrawCulling", boolVal("OffscreenVisualDrawCulling"))
            .put("LowEndCullMargins", boolVal("LowEndCullMargins"))
            .put("ThermalAutoStepDown", thermalMode != "off")
            .put("ThermalStepDownMode", thermalMode)
        for ((key, defaultVal) in EXTENDED_BOOL_DEFAULTS) {
            val value = if (source.has(key) && source.opt(key) is Boolean) source.optBoolean(key)
            else fallback.optBoolean(key, defaultVal)
            normalized.put(key, value)
        }
        return normalized
    }

    private fun writeAtomically(userDataDir: File, config: JSONObject) {
        userDataDir.mkdirs()
        val diskJson = JSONObject()
            .put("GcSustainedLowLatency", config.optBoolean("GcSustainedLowLatency", true))
            .put("OffscreenDustCulling", config.optBoolean("OffscreenDustCulling", true))
            .put("OffscreenGoreCulling", config.optBoolean("OffscreenGoreCulling", true))
            .put("MaxActiveDustBudget", config.optInt("MaxActiveDustBudget", 2000).coerceIn(MIN_DUST_BUDGET, MAX_DUST_BUDGET))
            .put("LightingUpdateBudget", config.optInt("LightingUpdateBudget", 1).coerceIn(MIN_LIGHTING_BUDGET, MAX_LIGHTING_BUDGET))
            .put("RenderTargetCadence", config.optInt("RenderTargetCadence", 2).coerceIn(MIN_RT_CADENCE, MAX_RT_CADENCE))
            .put("TileBatching", config.optBoolean("TileBatching", true))
            .put("SpriteBatchFastPath", false)
            .put("HotLoopPooling", config.optBoolean("HotLoopPooling", true))
            .put("SimdLightBlur", config.optBoolean("SimdLightBlur", true))
            .put("BigLittleParallelTuning", config.optBoolean("BigLittleParallelTuning", true))
            .put("AssetLookupCache", config.optBoolean("AssetLookupCache", true))
            .put("OffscreenVisualDrawCulling", config.optBoolean("OffscreenVisualDrawCulling", true))
            .put("LowEndCullMargins", config.optBoolean("LowEndCullMargins", false))
            .put("ThermalAutoStepDown", config.optString("ThermalStepDownMode", "on") != "off")
            .put("ThermalStepDownMode", normalizeThermalMode(config.opt("ThermalStepDownMode"), "on"))
        for ((key, defaultVal) in EXTENDED_BOOL_DEFAULTS) {
            diskJson.put(key, config.optBoolean(key, defaultVal))
        }
        val target = File(userDataDir, FILE_NAME)
        val tmp = File(userDataDir, "$FILE_NAME.tmp")
        tmp.writeText(diskJson.toString(2) + "\n")
        if (!tmp.renameTo(target)) {
            target.writeText(diskJson.toString(2) + "\n")
            tmp.delete()
        }
    }
}
