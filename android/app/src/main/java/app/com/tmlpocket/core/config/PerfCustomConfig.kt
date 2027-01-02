package app.com.tmlpocket.core.config

import org.json.JSONObject

/**
 * Independent custom performance dimension resolver (CPU / ADPF / Thermal / .NET GC)
 * supporting power-saving, balanced, high, max, ultra, and custom profiles.
 */
object PerfCustomConfig {
    const val PROFILE_POWER_SAVING = "power-saving"
    const val PROFILE_BALANCED = "balanced"
    const val PROFILE_HIGH = "high"
    const val PROFILE_MAX = "max"
    const val PROFILE_ULTRA = "ultra"
    const val PROFILE_CUSTOM = "custom"

    const val KEY_CPU = "perfCustomCpu"
    const val KEY_ADPF = "perfCustomAdpf"
    const val KEY_THERMAL = "perfCustomThermal"
    const val KEY_GC = "perfCustomGc"

    private val BASE_PROFILES = setOf(PROFILE_POWER_SAVING, PROFILE_BALANCED, PROFILE_HIGH, PROFILE_MAX, PROFILE_ULTRA)
    private val CPU_PROFILES = setOf(PROFILE_POWER_SAVING, PROFILE_BALANCED, PROFILE_HIGH, PROFILE_MAX, PROFILE_ULTRA)
    private val ADPF_PROFILES = BASE_PROFILES + "off"

    fun normalizeBase(value: String?): String = if (value in BASE_PROFILES) value!! else PROFILE_BALANCED

    fun normalizeCpu(value: String?): String = when (value) {
        PROFILE_HIGH, PROFILE_MAX, PROFILE_ULTRA -> value
        else -> PROFILE_BALANCED
    }

    fun normalizeAdpf(value: String?): String = if (value in ADPF_PROFILES) value!! else PROFILE_BALANCED

    fun isValidPref(key: String, value: Any?): Boolean {
        if (value !is String) return false
        return when (key) {
            KEY_CPU -> value in CPU_PROFILES
            KEY_ADPF -> value in ADPF_PROFILES
            KEY_THERMAL, KEY_GC -> value in BASE_PROFILES
            else -> false
        }
    }

    fun effectiveCpu(preferences: JSONObject, profile: String): String =
        if (profile == PROFILE_CUSTOM) normalizeCpu(preferences.optString(KEY_CPU, PROFILE_BALANCED))
        else normalizeCpu(profile)

    fun effectiveAdpf(preferences: JSONObject, profile: String): String = when {
        !preferences.optBoolean("adpfEnabled", true) -> "off"
        profile == PROFILE_CUSTOM -> normalizeAdpf(preferences.optString(KEY_ADPF, PROFILE_BALANCED))
        else -> normalizeBase(profile)
    }

    fun effectiveThermal(preferences: JSONObject, profile: String): String =
        if (profile == PROFILE_CUSTOM) normalizeBase(preferences.optString(KEY_THERMAL, PROFILE_BALANCED))
        else normalizeBase(profile)

    fun effectiveGc(preferences: JSONObject, profile: String): String =
        if (profile == PROFILE_CUSTOM) normalizeBase(preferences.optString(KEY_GC, PROFILE_BALANCED))
        else normalizeBase(profile)

    fun resolveEffectiveCpuScheduling(preferences: JSONObject, profile: String): String =
        when (effectiveCpu(preferences, profile)) {
            PROFILE_HIGH, PROFILE_MAX, PROFILE_ULTRA -> "performance"
            else -> "system"
        }

    fun resolveEffectiveAdpfEnabled(preferences: JSONObject, profile: String, defaultEnabled: Boolean): Boolean =
        if (profile == PROFILE_CUSTOM) effectiveAdpf(preferences, profile) != "off"
        else defaultEnabled

    fun resolveEffectiveNativeProfile(preferences: JSONObject, profile: String): String {
        if (profile != PROFILE_CUSTOM) return normalizeBase(profile)
        val adpf = effectiveAdpf(preferences, profile)
        val cpu = effectiveCpu(preferences, profile)
        return if (adpf == "off") cpu else adpf
    }

    fun isHighPerformance(profile: String): Boolean =
        profile == PROFILE_HIGH || profile == PROFILE_MAX || profile == PROFILE_ULTRA

    fun isExtremePerformance(preferences: JSONObject, profile: String): Boolean =
        profile == PROFILE_ULTRA ||
            effectiveCpu(preferences, profile) == PROFILE_ULTRA ||
            effectiveAdpf(preferences, profile) == PROFILE_ULTRA

    fun cpuShort(value: String): String = when (value) {
        PROFILE_ULTRA -> "All performance cores + extreme priority"
        PROFILE_MAX -> "Performance cores + priority boost"
        PROFILE_HIGH -> "Performance-core affinity"
        else -> "System default"
    }

    fun adpfShort(value: String): String = when (value) {
        "off" -> "Off"
        PROFILE_POWER_SAVING -> "115%"
        PROFILE_HIGH -> "92%"
        PROFILE_MAX -> "85%"
        PROFILE_ULTRA -> "78%"
        else -> "100%"
    }

    fun thermalShort(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "Earlier"
        PROFILE_HIGH -> "Delayed"
        PROFILE_MAX -> "System only"
        PROFILE_ULTRA -> "Extreme protection"
        else -> "General"
    }

    fun gcShort(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "Gentle compaction"
        PROFILE_HIGH -> "Large Gen0"
        PROFILE_MAX -> "Maximum Gen0"
        PROFILE_ULTRA -> "Extreme Gen0"
        else -> "Low latency"
    }

    fun cpuDesc(value: String, powerSaving: Boolean): String = when (value) {
        PROFILE_ULTRA -> "Performance-core affinity + extreme main-thread priority (nice=-6)"
        PROFILE_MAX -> "Performance-core affinity + main-thread priority boost (nice=-4)"
        PROFILE_HIGH -> "Main thread on performance cores (nice=-2)"
        else -> if (powerSaving) "OS default (efficiency friendly)" else "OS default scheduler"
    }

    fun adpfDesc(value: String): String = when (value) {
        "off" -> "Off (restore system scheduling)"
        PROFILE_POWER_SAVING -> "Relaxed (115% frame target)"
        PROFILE_HIGH -> "Proactive (92% frame target)"
        PROFILE_MAX -> "Aggressive (85% frame target)"
        PROFILE_ULTRA -> "Extreme target (78% frame budget)"
        else -> "Standard (100% frame target)"
    }

    fun thermalDesc(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "Early step-down (light warmth)"
        PROFILE_HIGH -> "Late step-down (severe warmth)"
        PROFILE_MAX -> "Disable launcher load reduction (system emergency protection only)"
        PROFILE_ULTRA -> "Extreme thermal policy (system hardware emergency protection only)"
        else -> "Standard step-down (throttling)"
    }

    fun gcDesc(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "Gentle heap compaction to save power"
        PROFILE_HIGH -> "Low-latency GC + larger Gen0 budget"
        PROFILE_MAX -> "Max Gen0 headroom, minimal GC pauses"
        PROFILE_ULTRA -> "Extreme Gen0 headroom + 99% high-memory threshold"
        else -> "Sustained low-latency GC"
    }
}
