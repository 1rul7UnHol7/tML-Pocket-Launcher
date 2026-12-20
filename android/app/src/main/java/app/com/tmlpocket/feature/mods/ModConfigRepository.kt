package app.com.tmlpocket.feature.mods

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

internal object ModConfigRepository {
    private const val MAX_CONFIG_BYTES = 2 * 1024 * 1024L

    private fun configDir(userData: File): File = File(userData, "ModConfigs")

    internal fun safeConfigFile(userData: File, fileName: String): File {
        require(fileName.isNotBlank() && !fileName.contains('/') && !fileName.contains('\\') && !fileName.contains("..")) {
            "无效的配置文件名称"
        }
        require(fileName.endsWith(".json", ignoreCase = true)) { "仅支持 .json 配置文件" }
        val dir = configDir(userData)
        val file = File(dir, fileName)
        require(file.parentFile?.canonicalPath == dir.canonicalPath) { "配置文件路径超出允许范围" }
        return file
    }

    fun list(userData: File, modId: String? = null): JSONArray {
        val dir = configDir(userData)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
        val filterPrefix = modId?.trim().orEmpty()
        val result = JSONArray()
        for (file in files) {
            val base = file.name.removeSuffix(".json")
            val modName = base.substringBefore('_')
            if (filterPrefix.isNotEmpty() &&
                !modName.equals(filterPrefix, ignoreCase = true) &&
                !base.equals(filterPrefix, ignoreCase = true)
            ) continue
            result.put(
                JSONObject()
                    .put("name", file.name)
                    .put("modName", modName)
                    .put("configName", base.substringAfter('_', base))
                    .put("size", file.length())
                    .put("modified", file.lastModified()),
            )
        }
        return result
    }

    fun read(userData: File, fileName: String): JSONObject {
        val file = safeConfigFile(userData, fileName)
        require(file.isFile) { "找不到配置文件：$fileName" }
        require(file.length() <= MAX_CONFIG_BYTES) { "配置文件超过 2 MB 限制" }
        val text = file.readText(Charsets.UTF_8)
        val parsedOk = runCatching { JSONObject(text) }.isSuccess
        return JSONObject()
            .put("name", file.name)
            .put("path", "ModConfigs/${file.name}")
            .put("content", text)
            .put("valid", parsedOk)
    }

    fun save(userData: File, fileName: String, content: String): JSONObject {
        val formatted = try {
            JSONObject(content).toString(2)
        } catch (err: Exception) {
            throw IllegalArgumentException("JSON 格式无效：${err.message ?: "语法错误"}")
        }
        val output = formatted + "\n"
        require(output.toByteArray(Charsets.UTF_8).size <= MAX_CONFIG_BYTES) { "配置文件超过 2 MB 限制" }
        val dir = configDir(userData)
        check(dir.isDirectory || dir.mkdirs()) { "无法创建 ModConfigs 目录" }
        val target = safeConfigFile(userData, fileName)
        val tmp = File(dir, ".${target.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeText(output, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
        return JSONObject()
            .put("name", target.name)
            .put("path", "ModConfigs/${target.name}")
            .put("content", formatted)
            .put("saved", true)
    }

    fun reset(userData: File, fileName: String): Boolean {
        val target = safeConfigFile(userData, fileName)
        return !target.exists() || target.delete()
    }
}
