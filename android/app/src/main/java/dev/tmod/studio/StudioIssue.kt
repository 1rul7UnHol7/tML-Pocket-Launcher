package dev.tmod.studio

import app.com.tmlpocket.core.localization.LocalizedInputs
import java.io.File

internal data class StudioIssue(val path: String?, val line: Int, val column: Int, val code: String,
    val message: String, val warning: Boolean = false, val length: Int = 1, val fingerprint: Int? = null) {
    fun offset(text: String): Int {
        var start = 0
        repeat((line - 1).coerceAtLeast(0)) {
            val end = text.indexOf('\n', start)
            if (end < 0) return text.length
            start = end + 1
        }
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        return (start + (column - 1).coerceAtLeast(0)).coerceIn(start, end)
    }
}

internal data class BuildReport(val success: Boolean, val output: String, val issues: List<StudioIssue>)

private val diagnostic = Regex("""(?:(.+?\.cs)\s*\((\d+),\s*(\d+)(?:,\s*\d+,\s*\d+)?\)\s*:\s*)?(error|warning|${LocalizedInputs.compilerError}|${LocalizedInputs.compilerWarning})\s+(CS\d+)\s*[:：]\s*(.*)""", RegexOption.IGNORE_CASE)

internal fun readBuildReport(source: File): BuildReport {
    val job = requireNotNull(source.parentFile)
    val log = File(job, ".build.log")
    val success = File(job, ".success").isFile
    val sourcePaths = source.walkTopDown().filter { it.isFile && it.extension.equals("cs", true) }
        .map { it.relativeTo(source).invariantSeparatorsPath }.toSet()
    val fingerprints = mutableMapOf<String, Int>()
    val issues = linkedSetOf<StudioIssue>()
    val output = StringBuilder()
    if (log.isFile) log.useLines { lines ->
        for (raw in lines) {
            val line = raw.replace(source.absolutePath + "/", "")
            val match = diagnostic.find(line)
            if (match != null) {
                val (file, row, col, severity, code, message) = match.destructured
                val name = file.trim().replace('\\', '/')
                val path = name.takeIf { it in sourcePaths } ?: sourcePaths.singleOrNull { name.endsWith("/$it") }
                issues.add(StudioIssue(path, row.toIntOrNull() ?: 0, col.toIntOrNull() ?: 0, code, message,
                    severity.equals("warning", true) || severity == LocalizedInputs.compilerWarning, fingerprint = path?.let {
                        fingerprints.getOrPut(it) { val file = File(source, it)
                            if (file.length() <= 2 * 1024 * 1024) file.readText().removePrefix("\uFEFF").replace("\r\n", "\n").hashCode() else 0 }
                    }))
            }
            if (output.length < 256_000) output.appendLine(line)
        }
    }
    if (output.length >= 256_000) output.appendLine("… Output truncated")
    if (success) output.append("Mods/${source.name}.tmod")
    else output.append(File(job, ".failure").takeIf { it.isFile }?.readText() ?: "Build interrupted")
    return BuildReport(success, output.toString(), issues.toList())
}
