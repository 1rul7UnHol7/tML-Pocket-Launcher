package app.com.tmlpocket.feature.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfCustomConfigTest {
    @Test
    fun customDimensionsResolveIndependently() {
        val preferences = JSONObject()
            .put("performanceProfile", PerfCustomConfig.PROFILE_CUSTOM)
            .put(PerfCustomConfig.KEY_CPU, PerfCustomConfig.PROFILE_HIGH)
            .put(PerfCustomConfig.KEY_ADPF, PerfCustomConfig.PROFILE_BALANCED)
            .put(PerfCustomConfig.KEY_THERMAL, PerfCustomConfig.PROFILE_MAX)
            .put(PerfCustomConfig.KEY_GC, PerfCustomConfig.PROFILE_ULTRA)

        assertEquals(PerfCustomConfig.PROFILE_HIGH, PerfCustomConfig.effectiveCpu(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertEquals(PerfCustomConfig.PROFILE_BALANCED, PerfCustomConfig.effectiveAdpf(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertEquals(PerfCustomConfig.PROFILE_MAX, PerfCustomConfig.effectiveThermal(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertEquals(PerfCustomConfig.PROFILE_ULTRA, PerfCustomConfig.effectiveGc(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertEquals("performance", PerfCustomConfig.resolveEffectiveCpuScheduling(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertFalse(PerfCustomConfig.isExtremePerformance(preferences, PerfCustomConfig.PROFILE_CUSTOM))
    }

    @Test
    fun disabledAdpfOverridesCustomAdpfProfile() {
        val preferences = JSONObject()
            .put(PerfCustomConfig.KEY_ADPF, PerfCustomConfig.PROFILE_ULTRA)
            .put("adpfEnabled", false)

        assertEquals("off", PerfCustomConfig.effectiveAdpf(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertFalse(PerfCustomConfig.resolveEffectiveAdpfEnabled(preferences, PerfCustomConfig.PROFILE_CUSTOM, true))
        assertFalse(PerfCustomConfig.isExtremePerformance(preferences, PerfCustomConfig.PROFILE_CUSTOM))
    }

    @Test
    fun invalidCustomValuesFallBackToSafeProfiles() {
        val preferences = JSONObject()
            .put(PerfCustomConfig.KEY_CPU, "invalid")
            .put(PerfCustomConfig.KEY_ADPF, "invalid")
            .put(PerfCustomConfig.KEY_THERMAL, "invalid")
            .put(PerfCustomConfig.KEY_GC, "invalid")

        assertEquals(PerfCustomConfig.PROFILE_BALANCED, PerfCustomConfig.effectiveCpu(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertEquals(PerfCustomConfig.PROFILE_BALANCED, PerfCustomConfig.effectiveAdpf(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertEquals(PerfCustomConfig.PROFILE_BALANCED, PerfCustomConfig.effectiveThermal(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertEquals(PerfCustomConfig.PROFILE_BALANCED, PerfCustomConfig.effectiveGc(preferences, PerfCustomConfig.PROFILE_CUSTOM))
        assertTrue(PerfCustomConfig.isValidPref(PerfCustomConfig.KEY_CPU, PerfCustomConfig.PROFILE_HIGH))
        assertTrue(PerfCustomConfig.isHighPerformance(PerfCustomConfig.PROFILE_ULTRA))
        assertFalse(PerfCustomConfig.isValidPref(PerfCustomConfig.KEY_CPU, "invalid"))
    }
}
