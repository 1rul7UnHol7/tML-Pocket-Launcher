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
}
