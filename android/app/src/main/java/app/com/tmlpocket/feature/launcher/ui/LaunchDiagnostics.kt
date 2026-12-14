package app.com.tmlpocket.feature.launcher.ui

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.feature.game.GameCrashReports
import org.json.JSONObject
import java.util.Locale

internal val heavyMods = setOf("calamitymod", "calamitymodmusic", "thoriummod", "fargowiltassouls",
    "starsabove", "noxusboss", "catalystmod", "spiritmod", "redemption", "sots", "infernummode")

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

@Composable
internal fun PerfFixesConflictDialog(ui: LauncherUi, warning: PerfFixesConflictWarning) {
    val close = { ui.perfFixesConflict = null }
    val modsLabel = warning.modNames.joinToString("、")
    LauncherAlertDialog(
        onDismissRequest = close,
        title = { Text(ui.t("性能优化模组冲突")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    ui.t("检测到已启用「{mods}」模组，该模组与启动器内置的本地性能优化功能冲突。")
                        .replace("{mods}", modsLabel),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    ui.t("启动器已内置完整的 PerformanceFixes 优化项。同时启用该模组可能导致重复挂钩、崩溃或性能下降。建议禁用该模组后再启动，也可以选择仍然继续。"),
                    fontSize = 13.sp,
                )
            }
        },
        dismissButton = {
            LibraryButton(ui.t("取消"), onClick = close)
            LibraryButton(ui.t("仍然继续")) { ui.proceedAfterPerfFixesConflict(disableMod = false) }
        },
        confirmButton = {
            LauncherButton({ ui.proceedAfterPerfFixesConflict(disableMod = true) }, highlighted = true) {
                Text(ui.t("禁用模组并启动"))
            }
        },
    )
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
    return LowRamWarning(String.format(Locale.ROOT, "%.1f", (mib / 1024.0).coerceAtLeast(1.0)), enabled.size,
        heavy.take(3).map { it.optString("title").ifBlank { it.optString("id") } }, args)
}

@Composable
internal fun LowRamDialog(ui: LauncherUi, warning: LowRamWarning) {
    val message = if (warning.names.isNotEmpty())
        "当前设备内存约 {ramGb} GB，且已启用 {mods} 等大型模组，但尚未开启 ASTC 纹理压缩，加载过程容易被系统因内存不足终止。"
    else "当前设备内存约 {ramGb} GB，且已启用 {count} 个模组，但尚未开启 ASTC 纹理压缩，加载过程容易被系统因内存不足终止。"
    val close = { ui.lowRamWarning = null }
    LauncherAlertDialog(onDismissRequest = close, title = { Text(ui.t("低内存设备启动提醒")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ui.t("检测到约 {ramGb} GB 内存并启用了大型模组").replace("{ramGb}", warning.gb))
            Text(ui.t(message).replace("{ramGb}", warning.gb).replace("{count}", warning.count.toString())
                .replace("{mods}", warning.names.joinToString("、")), fontSize = 13.sp)
        } }, dismissButton = {
            LibraryButton(ui.t("取消"), onClick = close)
            LibraryButton(ui.t("仍然直接启动")) { ui.proceedAfterWarning(false) }
        }, confirmButton = { LauncherButton({ ui.proceedAfterWarning(true) }, highlighted = true) { Text(ui.t("一键优化并启动")) } })
}

private enum class Remedy(val label: String, val toast: String) {
    Memory("一键开启低内存优化（ASTC + 激进回收）", "已开启 ASTC 纹理压缩与激进内存回收"),
    Renderer("一键切换为 OpenGL ES 3", "已切换渲染器为 OpenGL ES 3"),
    Mods("打开模组列表", "已跳转到模组列表"),
    ModLoadFastPath("一键关闭模组加速加载", "已关闭模组加速加载，重新启动游戏生效")
}
private data class Advice(val title: String, val message: String, val remedy: Remedy? = null)

private fun diagnose(ui: LauncherUi, report: String): Advice? {
    fun match(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).find(report)
    val prefs = ui.preferences
    val fastModLoadEnabled = prefs.optBoolean("modLoadFastPath", true)
    val directModLoadFastPathCrash =
        match("""ModLoadFastPathPatch|ForceJitMethodFast|JitAllModsWorkStealingAsync|JitAssembliesWorkStealingAsync|ExecuteWorkStealingJitAsync|\[MobilePerfLoad\][^\r\n]*(?:Exception|failed|error)""") != null
    if (directModLoadFastPathCrash && fastModLoadEnabled) {
        return Advice(
            "检测到模组加速加载异常",
            ui.t("游戏在使用「模组加速加载」功能时发生崩溃。建议关闭「模组加速加载」后重新启动游戏（也可在 设置 → 性能与运行 中关闭）。"),
            Remedy.ModLoadFastPath,
        )
    }
    val renderer = match("""渲染器:\s*([^\s；;]+)""")?.groupValues?.get(1) ?: prefs.optString("rendererPlugin", "native")
    fun memory(type: String) = match("""进程 $type:\s*(\d+)\s*MiB""")?.groupValues?.get(1)?.toLongOrNull() ?: 0
    val peak = maxOf(memory("RSS"), memory("PSS"))
    val systemLowMemory = Regex("""^(?:系统内存不足|REASON_LOW_MEMORY)(?=[；;\s]|$)""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)).containsMatchIn(report)
    val allocationFailure = Regex("""\b(?:OutOfMemoryException|OutOfMemoryError)\b""", RegexOption.IGNORE_CASE).containsMatchIn(report)
    if (systemLowMemory || allocationFailure) {
        val activeRenderer = prefs.optString("rendererPlugin", "native").ifBlank { "native" }
        val astcSupported = activeRenderer in setOf("native", "vulkan")
        val optimized = astcSupported && prefs.optBoolean("textureMemorySaving") && prefs.optString("managedMemoryMode") == "aggressive"
        val summary = when {
            !systemLowMemory -> ui.t("游戏进程报告了内存分配失败，但这不代表它被 Android 回收。建议减少已启用的模组后重试。")
            peak > 0 -> ui.t("Android 报告游戏进程因系统内存不足退出。最近记录的进程内存采样约为 {sampleMib} MiB，不是退出时的峰值。")
                .replace("{sampleMib}", peak.toString())
            optimized -> ui.t("游戏进程因系统内存不足退出。已开启低内存优化，建议关闭部分大型模组或后台应用。")
            astcSupported -> ui.t("游戏进程因系统内存不足退出。开启纹理压缩（ASTC）和激进内存回收可大幅降低闪退。")
            else -> ui.t("游戏进程因系统内存不足退出。当前渲染器不支持 ASTC，切回 OpenGL ES 3 并开启纹理压缩与激进内存回收可大幅降低闪退。")
        }
        return Advice("检测到内存不足（OOM）", summary, if (optimized) Remedy.Mods else Remedy.Memory)
    }
    if (match("无法创建运行时暂存目录|无法创建启动器暂存目录|ENOSPC|No space left on device") != null)
        return Advice("检测到存储空间或运行时解压异常", ui.t("请确保手机内部存储至少有 2 GB 可用空间，然后重启启动器重试。"))
    if (match("""Native 崩溃|REASON_CRASH_NATIVE|信号:\s*(?:SIGSEGV|SIGABRT|SIGBUS|SIGILL)""") != null) {
        val remedy = Remedy.Renderer.takeUnless { prefs.optString("rendererPlugin") == "native" }
        if (renderer == "vulkan" || match("vkCreate|libvk|SDL_gpu_vulkan|Vulkan") != null)
            return Advice("检测到 Vulkan 图形驱动崩溃", ui.t("当前设备的 Vulkan 驱动可能不兼容，建议切回更稳定的 OpenGL ES 3 渲染器。"), remedy)
        if (renderer != "native") return Advice("检测到外部渲染器插件崩溃",
            ui.t("所选渲染器插件（{renderer}）在当前设备发生原生崩溃，建议切回系统 OpenGL ES 3。").replace("{renderer}", renderer), remedy)
    }
    val missing = match("""(?:MissingModException|depends on|requires mod)[^\r\n:]*[:\s]+([A-Za-z][A-Za-z0-9_]{1,40})""")?.groupValues?.get(1)
    if (missing != null || match("MissingModException") != null)
        return Advice("检测到缺少模组前置依赖", if (missing == null) ui.t("某个已启用模组缺少前置依赖，请前往模组页检查依赖或关闭最近启用的模组。")
            else ui.t("缺少前置模组 {modName}，请前往模组页下载依赖或关闭相关模组。").replace("{modName}", missing), Remedy.Mods)
    if (match("此 tModLoader 版本未经适配|tModLoader.*not supported") != null)
        return Advice("检测到不受支持的 tModLoader 版本",
            ui.t("请在「游戏」页切换到稳定版（Stable）已适配的 tModLoader 版本后重试。"))
    val crashedDuringModLoad =
        match("""最后阶段:\s*Loading mods\.\.\.""") != null ||
            (match("""\[MobilePerfLoad\]\s*(?:ModLoader\.Load|ModContent\.Load|Phase Load)""") != null &&
                match("""\[MobilePerfLoad\]\s*ModLoader\.Load #\d+ finished""") == null)
    if (fastModLoadEnabled && crashedDuringModLoad) {
        return Advice(
            "检测到模组加载阶段异常退出",
            ui.t("游戏在模组加载阶段异常退出，可能与「模组加速加载」有关。建议先关闭「模组加速加载」后重试（也可在 设置 → 性能与运行 中关闭）。"),
            Remedy.ModLoadFastPath,
        )
    }
    return null
}

@Composable
internal fun CrashReportDialog(ui: LauncherUi, crash: GameCrashReports.Report) {
    val session = remember(crash.session) { params("session" to crash.session) }
    val advice = remember(crash.text, ui.language) { diagnose(ui, crash.text) }
    var busy by remember { mutableStateOf(false) }
    var applied by remember { mutableStateOf(false) }
    val close = { ui.action("crashReport.dismiss", session) }
    LauncherAlertDialog(onDismissRequest = close, title = { Text(ui.t("游戏异常退出")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ui.t("游戏崩溃报告"))
            if (advice != null) {
                val accent = MaterialTheme.colorScheme.primary
                val shape = RoundedCornerShape(10.dp)
                Column(Modifier.fillMaxWidth().background(accent.copy(alpha = .14f), shape)
                    .border(1.dp, accent.copy(alpha = .38f), shape).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(ui.t(advice.title), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(advice.message, fontSize = 12.sp, lineHeight = 17.sp)
                    advice.remedy?.let { remedy ->
                        LibraryButton(ui.t(if (applied) "已应用建议修复" else remedy.label), !busy && !applied) {
                            busy = true
                            ui.run {
                                try {
                                    when (remedy) {
                                        Remedy.Memory -> ui.enableLowMemory()
                                        Remedy.Renderer -> ui.request("settings.save", params("preferences" to params("rendererPlugin" to "native")))
                                        Remedy.Mods -> { ui.request("crashReport.dismiss", session); ui.navigate("manage") }
                                        Remedy.ModLoadFastPath -> ui.request("settings.save", params("preferences" to params("modLoadFastPath" to false, "fastModLoad" to false)))
                                    }
                                    applied = true
                                    ui.notify(remedy.toast)
                                } finally { busy = false }
                            }
                        }
                    }
                }
            }
            LogConsole(crash.text, Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .42f).dp))
        }
    }, dismissButton = {
        LibraryButton(ui.t("复制报告")) { ui.run { ui.request("crashReport.copy", session); close() } }
        LibraryButton(ui.t("分享诊断包")) { ui.action("crashReport.share", session) }
    }, confirmButton = { LauncherButton(close, highlighted = true) { Text(ui.t("关闭")) } })
}
