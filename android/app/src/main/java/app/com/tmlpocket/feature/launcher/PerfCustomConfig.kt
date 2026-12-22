package app.com.tmlpocket.feature.launcher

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
        PROFILE_ULTRA -> "全大核+极限提权"
        PROFILE_MAX -> "大核+提权"
        PROFILE_HIGH -> "大核绑定"
        else -> "系统默认"
    }

    fun adpfShort(value: String): String = when (value) {
        "off" -> "关"
        PROFILE_POWER_SAVING -> "115%"
        PROFILE_HIGH -> "92%"
        PROFILE_MAX -> "85%"
        PROFILE_ULTRA -> "78%"
        else -> "100%"
    }

    fun thermalShort(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "较早"
        PROFILE_HIGH -> "延后"
        PROFILE_MAX -> "仅系统"
        PROFILE_ULTRA -> "极限保护"
        else -> "常规"
    }

    fun gcShort(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "温和压缩"
        PROFILE_HIGH -> "大 Gen0"
        PROFILE_MAX -> "最大 Gen0"
        PROFILE_ULTRA -> "极限 Gen0"
        else -> "低延迟"
    }

    fun cpuDesc(value: String, powerSaving: Boolean): String = when (value) {
        PROFILE_ULTRA -> "性能核绑定 + 主线程极限提权（nice=-6）"
        PROFILE_MAX -> "性能核绑定 + 主线程优先级提升（nice=-4）"
        PROFILE_HIGH -> "主线程绑定大核与超大核（nice=-2）"
        else -> if (powerSaving) "系统默认调度（优先能效）" else "系统默认调度"
    }

    fun adpfDesc(value: String): String = when (value) {
        "off" -> "已关闭（恢复系统默认调度）"
        PROFILE_POWER_SAVING -> "宽松目标（115% 帧预算）"
        PROFILE_HIGH -> "主动目标（92% 帧预算）"
        PROFILE_MAX -> "激进目标（85% 帧预算）"
        PROFILE_ULTRA -> "超极限目标（78% 帧预算）"
        else -> "标准目标（100% 帧预算）"
    }

    fun thermalDesc(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "较早降负载（轻度升温即触发）"
        PROFILE_HIGH -> "延后降负载（重度升温时触发）"
        PROFILE_MAX -> "关闭启动器侧降负载（仅保留系统紧急保护）"
        PROFILE_ULTRA -> "极限温控（仅系统硬件紧急保护）"
        else -> "常规温控步进（过热时降负载）"
    }

    fun gcDesc(value: String): String = when (value) {
        PROFILE_POWER_SAVING -> "温和压缩托管堆，降低功耗"
        PROFILE_HIGH -> "低延迟 GC + 更大 Gen0 预算"
        PROFILE_MAX -> "最大 Gen0 裕量，减少 GC 停顿"
        PROFILE_ULTRA -> "超极限 Gen0 裕量 + 99% 高内存阈值"
        else -> "持续低延迟 GC"
    }
}
