package app.com.tmlpocket.feature.game

import android.content.res.Resources
import app.com.tmlpocket.R
import java.io.File

internal object RenderDiagnosticReport {
    fun describe(folder: File, strings: Resources): String {
        val unknown = strings.getString(R.string.render_report_unknown)
        val session = GameCrashReports.readSession(folder)
        val evidence = buildList {
            CrashDiagnostics.readLog(File(folder, "render-device.log")) { addAll(it) }
        }
        fun values(marker: String) = evidence.filter { marker in it }
            .map { it.substringAfter(marker).trim() }.distinct()
        val backend = evidence.lastOrNull { "FNA3D Driver:" in it || "SDL_GPU selected driver:" in it }
            ?.let { if ("FNA3D Driver:" in it) it.substringAfter("FNA3D Driver:").trim()
                else "SDL_GPU " + it.substringAfter("SDL_GPU selected driver:").trim() } ?: unknown
        val cacheEvents = evidence.mapNotNull {
            when {
                "Loaded Vulkan pipeline cache" in it -> R.string.render_report_cache_hit
                "Vulkan pipeline cache miss" in it -> R.string.render_report_cache_miss
                "Driver rejected Vulkan pipeline cache" in it -> R.string.render_report_cache_rejected
                "Discarding incompatible or corrupt Vulkan pipeline cache" in it -> R.string.render_report_cache_corrupt
                else -> null
            }
        }.distinct()
        val frames = linkedSetOf<String>()
        var effectiveDriver: String? = null
        fun inspectLine(line: String) {
            if ("[MobilePerfStats] state=" in line) frames.add(line.substringAfter("[MobilePerfStats] "))
            if ("Effective Vulkan driver:" in line) {
                effectiveDriver = line.substringAfter("Effective Vulkan driver:")
                    .substringBefore(" (")
                    .trim()
                    .takeIf { it.isNotEmpty() }
            }
        }
        evidence.forEach(::inspectLine)
        for (name in listOf("game-process.log.1", "game-process.log")) {
            CrashDiagnostics.readLog(File(folder, name)) { it.forEach(::inspectLine) }
        }
        val exit = when {
            File(folder, "user-exit").isFile -> R.string.render_report_user_exit
            File(folder, "exception.log").isFile || File(folder, "report.log").isFile -> R.string.render_report_failure
            File(folder, "normal-exit").isFile -> R.string.render_report_normal_exit
            else -> R.string.render_report_no_exit
        }
        return buildString {
            appendLine(strings.getString(R.string.render_report_title, folder.name))
            appendLine(strings.getString(R.string.render_report_game, session.optString("version", unknown), session.optString("instance", unknown)))
            appendLine(strings.getString(R.string.render_report_exit, strings.getString(exit)))
            val firstFrame = if (File(folder, "first-frame").isFile) strings.getString(R.string.render_report_presented) else unknown
            appendLine(strings.getString(R.string.render_report_first_frame, firstFrame))
            appendLine(strings.getString(R.string.render_report_renderer, session.optString("renderer", unknown)))
            val requestedDriver = session.optJSONObject("settings")?.optString("vulkanDriver", unknown) ?: unknown
            val reportedDriver = when {
                effectiveDriver == null -> requestedDriver
                effectiveDriver == requestedDriver || requestedDriver == unknown -> effectiveDriver!!
                else -> "$effectiveDriver (requested: $requestedDriver)"
            }
            appendLine(strings.getString(R.string.render_report_driver, reportedDriver))
            appendLine(strings.getString(R.string.render_report_backend, backend))
            for ((marker, label) in listOf(
                "OpenGL Renderer:" to R.string.render_report_gl_renderer,
                "OpenGL Driver:" to R.string.render_report_gl_driver,
                "Vulkan Device:" to R.string.render_report_vk_device,
                "Vulkan Driver:" to R.string.render_report_vk_driver,
                "Vulkan driverVersion:" to R.string.render_report_vk_version,
                "D3D11 Adapter:" to R.string.render_report_d3d_adapter,
                "Driver   :" to R.string.render_report_graphics_driver
            )) {
                values(marker).lastOrNull()?.let { appendLine(strings.getString(label, it)) }
            }
            appendLine(strings.getString(R.string.render_report_cache, cacheEvents.joinToString(" -> ") { strings.getString(it) }.ifEmpty { unknown }))
            appendLine(strings.getString(R.string.render_report_mods_enabled, session.optJSONArray("enabledMods") ?: unknown))
            appendLine(strings.getString(R.string.render_report_mods_observed, values("Adding Content:").joinToString().ifEmpty { unknown }))
            appendLine()
            appendLine(strings.getString(R.string.render_report_frames))
            appendLine(frames.toList().takeLast(120).joinToString("\n").ifEmpty { unknown })
        }
    }
}
