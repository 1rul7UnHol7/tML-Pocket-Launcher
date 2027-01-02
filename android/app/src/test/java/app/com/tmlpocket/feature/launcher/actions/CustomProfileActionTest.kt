package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.core.config.PerfCustomConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomProfileActionTest {
    @Test fun changingOneDimensionPreservesTheOtherEffectiveValues() {
        val old = JSONObject().put("performanceProfile", "ultra").put("adpfEnabled", false)
        val patch = customProfilePatch(old, "gc", "balanced")
        assertEquals("custom", patch.getString("performanceProfile"))
        assertEquals("ultra", patch.getString(PerfCustomConfig.KEY_CPU))
        assertEquals("ultra", patch.getString(PerfCustomConfig.KEY_THERMAL))
        assertEquals("balanced", patch.getString(PerfCustomConfig.KEY_GC))
        assertEquals("off", patch.getString(PerfCustomConfig.KEY_ADPF))
        assertFalse(patch.getBoolean("adpfEnabled"))
        assertEquals("ultra", old.getString("performanceProfile"))
    }

    @Test fun explicitAdpfSelectionReEnablesItWithoutOverwritingCpu() {
        val old = JSONObject().put("performanceProfile", "custom").put("adpfEnabled", false)
            .put(PerfCustomConfig.KEY_CPU, "high")
        val patch = customProfilePatch(old, "adpf", "balanced")
        assertTrue(patch.getBoolean("adpfEnabled"))
        assertEquals("balanced", patch.getString(PerfCustomConfig.KEY_ADPF))
        assertEquals("high", patch.getString(PerfCustomConfig.KEY_CPU))
    }
}
