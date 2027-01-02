package app.com.tmlpocket.feature.launcher.actions

import app.com.tmlpocket.core.config.PerfCustomConfig
import org.json.JSONObject

/** Freeze the other effective dimensions when the user switches from a preset to custom. */
internal fun customProfilePatch(prefs: JSONObject, dimension: String, value: String): JSONObject {
    val profile = prefs.optString("performanceProfile", "balanced")
    with(PerfCustomConfig) {
        val cpu = if (dimension == "cpu") normalizeCpu(value) else effectiveCpu(prefs, profile)
        val adpf = if (dimension == "adpf") normalizeAdpf(value) else effectiveAdpf(prefs, profile)
        val thermal = if (dimension == "thermal") normalizeBase(value) else effectiveThermal(prefs, profile)
        val gc = if (dimension == "gc") normalizeBase(value) else effectiveGc(prefs, profile)
        return JSONObject()
            .put("performanceProfile", PROFILE_CUSTOM)
            .put(KEY_CPU, cpu)
            .put(KEY_ADPF, adpf)
            .put(KEY_THERMAL, thermal)
            .put(KEY_GC, gc)
            .put("adpfEnabled", adpf != "off")
    }
}
