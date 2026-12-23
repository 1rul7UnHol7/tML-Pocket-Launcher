package app.com.tmlpocket.feature.launcher

import app.com.tmlpocket.feature.launcher.ui.isPerformanceFixesMod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineEffectsConfigTest {
    @Test
    fun extendedFeatureDefaultsEnableAllPerformanceFixesByDefault() {
        val map = EngineEffectsConfig.EXTENDED_BOOL_DEFAULTS.toMap()
        assertEquals(18, map.size)

        val expectedDefaultOn = listOf(
            "CompactMemory",
            "PoolAssetBuffers",
            "LazyMusic",
            "TrimHookMemory",
            "LazyTextures",
            "BackgroundXnbPreload",
            "InterfaceListPerTick",
            "PreframeSections",
            "ModPackFixes",
            "SpreadWorldUpdate",
            "BlurLightInBackground",
            "ReplayEntityDraws",
            "SplitTicks",
            "BlockClientTileSpawns",
            "TileStreaming",
            "SmoothOtherPlayers",
        )
        for (key in expectedDefaultOn) {
            assertTrue("Expected $key to default to true", map[key] == true)
        }

        val expectedOptInMultiplayer = listOf(
            "WeakPcMode",
            "HideOtherPlayersAttacks",
        )
        for (key in expectedOptInMultiplayer) {
            assertFalse("Expected $key to default to false", map[key] != false)
        }
    }

    @Test
    fun detectsPerformanceFixesModConflictMatchesByIdOrTitle() {
        assertTrue(isPerformanceFixesMod("PerformanceFixes", "Performance Fixes"))
        assertTrue(isPerformanceFixesMod("performancefixes", ""))
        assertTrue(isPerformanceFixesMod("custom_id", "Performance Fixes"))
        assertFalse(isPerformanceFixesMod("CalamityMod", "Calamity Mod"))
        assertFalse(isPerformanceFixesMod("HighFPSSupport", "High FPS Support"))
    }

    @Test
    fun thermalModeAndTierRankingNormalizeCleanly() {
        assertEquals("on", EngineEffectsConfig.normalizeThermalMode(true))
        assertEquals("off", EngineEffectsConfig.normalizeThermalMode(false))
        assertEquals("light", EngineEffectsConfig.normalizeThermalMode("LIGHT"))
        assertEquals("on", EngineEffectsConfig.normalizeThermalMode("invalid", "on"))

        assertEquals(0, EngineEffectsConfig.tierRank("low"))
        assertEquals(1, EngineEffectsConfig.tierRank("mid"))
        assertEquals(2, EngineEffectsConfig.tierRank("high"))
        assertEquals(3, EngineEffectsConfig.tierRank("flagship"))
        assertEquals(4, EngineEffectsConfig.tierRank("ultra"))
        assertEquals(-1, EngineEffectsConfig.tierRank("custom"))
    }

    @Test
    fun recommendTierClassifiesRepresentativeMobileDevices() {
        assertEquals("low", EngineEffectsConfig.recommendTier("MT6765", "PowerVR GE8320", 8, 4096, is64Bit = true))
        assertEquals("low", EngineEffectsConfig.recommendTier("SM8550", "Adreno 740", 8, 8192, is64Bit = false))
        assertEquals("high", EngineEffectsConfig.recommendTier("SM8475", "Adreno 730", 8, 8192, is64Bit = true))
        assertEquals("flagship", EngineEffectsConfig.recommendTier("SM8650", "Adreno 750", 8, 12288, is64Bit = true))
    }

    @Test
    fun ultraIsAnExplicitPresetAndKeepsItsSettingsAfterReload() {
        val dir = java.nio.file.Files.createTempDirectory("ultra-effects").toFile()
        try {
            val requested = org.json.JSONObject().put("tier", "ultra")
            EngineEffectsConfig.save(dir, requested, "mid")
            val saved = EngineEffectsConfig.read(dir, "mid")
            assertEquals("ultra", saved.getString("tier"))
            assertEquals(250, saved.getInt("MaxActiveDustBudget"))
            assertEquals(3, saved.getInt("LightingUpdateBudget"))
            assertEquals(4, saved.getInt("RenderTargetCadence"))
            assertEquals("off", saved.getString("ThermalStepDownMode"))
            assertFalse(saved.getBoolean("ThermalAutoStepDown"))
            assertTrue(saved.getBoolean("HideOtherPlayersAttacks"))
            assertTrue(saved.getBoolean("WeakPcMode"))
            assertTrue(saved.getBoolean("LowEndCullMargins"))
            assertEquals("custom", EngineEffectsConfig.detectTier(saved.put("MaxActiveDustBudget", 251)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun flagshipPresetEnablesBigLittleParallelTuning() {
        assertTrue(EngineEffectsConfig.presetBigLittleParallelTuning("flagship"))
        assertTrue(EngineEffectsConfig.presetBigLittleParallelTuning("high"))
        assertTrue(EngineEffectsConfig.presetBigLittleParallelTuning("mid"))
        assertTrue(EngineEffectsConfig.presetBigLittleParallelTuning("low"))
    }

    @Test
    fun deviceTierPresetsMatchRebalancedWaveDDefaults() {
        val low = EngineEffectsConfig.presetValues("low")
        assertEquals(false, low["BackgroundXnbPreload"])
        assertEquals(false, low["ReplayEntityDraws"])
        assertEquals(false, low["SplitTicks"])
        assertEquals(false, low["BlurLightInBackground"])
        assertEquals(true, low["WeakPcMode"])
        assertEquals(3, low["RenderTargetCadence"])
        assertEquals(2, low["LightingUpdateBudget"])

        val mid = EngineEffectsConfig.presetValues("mid")
        assertEquals(2, mid["RenderTargetCadence"])
        assertEquals(true, mid["BigLittleParallelTuning"])

        val flagship = EngineEffectsConfig.presetValues("flagship")
        assertEquals(true, flagship["BigLittleParallelTuning"])
        assertEquals(true, flagship["OffscreenDustCulling"])
        assertEquals(true, flagship["OffscreenGoreCulling"])
        assertEquals(true, flagship["ThermalAutoStepDown"])
        assertEquals("light", flagship["ThermalStepDownMode"])
    }

    @Test
    fun formatVulkanVersionDecodesPackedAndroidFeatureVersion() {
        assertEquals("Vulkan 1.3", EngineEffectsConfig.formatVulkanVersion(0x00403000))
        assertEquals("Vulkan 1.1", EngineEffectsConfig.formatVulkanVersion(0x00401000))
        assertEquals("Vulkan 1.4", EngineEffectsConfig.formatVulkanVersion(0x00404000))
        assertEquals("", EngineEffectsConfig.formatVulkanVersion(0))
    }

    @Test
    fun recommendRendererSelectsVulkanTurnipFor64BitAdreno6xx7xx8xxAndGles3Otherwise() {
        assertEquals("vulkan_turnip", EngineEffectsConfig.recommendRenderer("Adreno (TM) 650", is64Bit = true))
        assertEquals("vulkan_turnip", EngineEffectsConfig.recommendRenderer("Adreno (TM) 740", is64Bit = true))
        assertEquals("vulkan_turnip", EngineEffectsConfig.recommendRenderer("Adreno (TM) 830", is64Bit = true))
        assertEquals("native_gles3", EngineEffectsConfig.recommendRenderer("Adreno (TM) 740", is64Bit = false))
        assertEquals("native_gles3", EngineEffectsConfig.recommendRenderer("Adreno (TM) 530", is64Bit = true))
        assertEquals("native_gles3", EngineEffectsConfig.recommendRenderer("Mali-G715-Immortalis MC11", is64Bit = true))
        assertEquals("native_gles3", EngineEffectsConfig.recommendRenderer("PowerVR Rogue GE8320", is64Bit = true))
        assertEquals("native_gles3", EngineEffectsConfig.recommendRenderer("", is64Bit = true))
    }
}
