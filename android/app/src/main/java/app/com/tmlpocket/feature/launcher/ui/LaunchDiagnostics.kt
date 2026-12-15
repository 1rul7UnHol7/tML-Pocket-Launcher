package app.com.tmlpocket.feature.launcher.ui

import android.app.ActivityManager
import android.content.Context
import org.json.JSONObject
import java.util.Locale

internal val heavyMods = setOf(
    "calamitymod", "calamitymodmusic", "thoriummod", "fargowiltassouls",
    "starsabove", "noxusboss", "catalystmod", "spiritmod", "redemption", "sots", "infernummode",
)

internal data class LowRamWarning(val gb: String, val count: Int, val names: List<String>, val args: JSONObject)

internal data class PerfFixesConflictWarning(
    val modIds: List<String>,
    val modNames: List<String>,
    val args: JSONObject,
)

internal fun isPerformanceFixesMod(modId: String, modTitle: String): Boolean {
    val normId = modId.trim().lowercase(Locale.ROOT)
    val normTitle = modTitle.trim().lowercase(Locale.ROOT).replace(" ", "")
    return normId == "performancefixes" || normTitle == "performancefixes"
}

internal fun evaluatePerfFixesConflict(snapshot: JSONObject, args: JSONObject = JSONObject()): PerfFixesConflictWarning? {
    val mobilePerfEnabled = snapshot.optJSONArray("patches").objects()
        .any { it.optString("id") == "mobile-perf" && it.optBoolean("enabled") }
    if (!mobilePerfEnabled) return null
    val conflicting = snapshot.optJSONArray("mods").objects()
        .filter { it.optBoolean("enabled") && !it.optBoolean("builtin") }
        .filter { isPerformanceFixesMod(it.optString("id"), it.optString("title")) }
    if (conflicting.isEmpty()) return null
    val ids = conflicting.map { it.optString("id") }.filter { it.isNotBlank() }.distinct()
    if (ids.isEmpty()) return null
    val names = conflicting.map { it.optString("title").ifBlank { it.optString("id") } }.distinct()
    return PerfFixesConflictWarning(ids, names, args)
}

internal fun evaluateLowRam(context: Context, snapshot: JSONObject, args: JSONObject): LowRamWarning? {
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    val mib = memory.totalMem / (1024 * 1024)
    if (mib !in 1L..4608L) return null
    val prefs = snapshot.optJSONObject("preferences") ?: JSONObject()
    if (prefs.optString("rendererPlugin", "native") !in setOf("native", "vulkan") || prefs.optBoolean("textureMemorySaving")) return null
    val enabled = snapshot.optJSONArray("mods").objects().filter { it.optBoolean("enabled") && !it.optBoolean("builtin") }
    val heavy = enabled.filter { it.optString("id").lowercase() in heavyMods }
    if (heavy.isEmpty() && enabled.size < 8) return null
    return LowRamWarning(
        String.format(Locale.ROOT, "%.1f", (mib / 1024.0).coerceAtLeast(1.0)),
        enabled.size,
        heavy.take(3).map { it.optString("title").ifBlank { it.optString("id") } },
        args,
    )
}
