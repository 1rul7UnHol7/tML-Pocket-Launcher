package app.com.tmlpocket.feature.installation

import app.com.tmlpocket.feature.mods.ModRepository
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal class GameInstances(private val root: File) {
    private val catalog = File(root, "instances.json")

    private fun read(): JSONObject {
        if (!catalog.exists()) return JSONObject().put("active", DEFAULT).put("entries", JSONArray()
            .put(JSONObject().put("id", DEFAULT).put("name", "默认实例")))
        require(!Files.isSymbolicLink(catalog.toPath()) && catalog.length() <= 1024 * 1024) { "实例目录记录无效" }
        return JSONObject(catalog.readText()).also { state ->
            val entries = state.getJSONArray("entries")
            require(entries.length() in 1..100) { "实例数量无效" }
            val ids = mutableSetOf<String>()
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                checkId(entry.getString("id"))
                require(ids.add(entry.getString("id"))) { "实例标识重复" }
            }
            require(DEFAULT in ids && state.getString("active") in ids) { "当前实例不存在" }
        }
    }

    fun activeId(): String = read().getString("active")

    private fun entry(state: JSONObject, id: String): JSONObject {
        checkId(id)
        val entries = state.getJSONArray("entries")
        return (0 until entries.length()).map { entries.getJSONObject(it) }
            .firstOrNull { it.getString("id") == id } ?: error("实例不存在")
    }

    fun userData(): File = directory(activeId())

    /** Move only tML's own preferences. The launcher layout and mod configs are independent. */
    fun resetGameConfig(id: String, includeSettings: Boolean): Boolean {
        check(activeId() == id) { "当前实例已更改，请刷新后重试。" }
        val root = directory(id).toPath()
        val names = if (includeSettings) listOf("input profiles.json", "config.json") else listOf("input profiles.json")
        val files = names.map { root.resolve(it) }.filterNot { Files.notExists(it, NOFOLLOW_LINKS) }
        if (files.isEmpty()) return false
        check(files.all { Files.isRegularFile(it, NOFOLLOW_LINKS) }) { "游戏配置文件异常，已取消重置。" }

        val backups = root.resolve("ConfigBackups")
        if (Files.notExists(backups, NOFOLLOW_LINKS)) Files.createDirectory(backups)
        check(Files.isDirectory(backups, NOFOLLOW_LINKS)) { "配置备份目录无效，已取消重置。" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        val backup = Files.createTempDirectory(backups, "$stamp-")
        val moved = mutableListOf<Path>()
        try {
            for (file in files) {
                Files.move(file, backup.resolve(file.fileName))
                moved.add(file)
            }
        } catch (failure: Exception) {
            for (file in moved.asReversed()) {
                runCatching { Files.move(backup.resolve(file.fileName), file) }.onFailure(failure::addSuppressed)
            }
            runCatching { Files.delete(backup) }.onFailure(failure::addSuppressed)
            throw IllegalStateException("重置失败，请检查文件权限和配置备份目录。", failure)
        }
        return true
    }

    fun ensureModsDirectory(id: String) {
        val mods = File(directory(id), "Mods").toPath()
        require(!Files.isSymbolicLink(mods)) { "模组目录不能使用符号链接" }
        Files.createDirectories(mods)
    }

    private fun directory(id: String): File {
        checkId(id)
        val instances = File(root, "instances")
        val instance = File(instances, id)
        val result = if (id == DEFAULT) File(root, "userdata") else File(instance, "userdata")
        require(listOf(instances, instance, result).none { Files.isSymbolicLink(it.toPath()) }) { "实例目录不能使用符号链接" }
        return result
    }

    private fun activeEntry(): JSONObject {
        val state = read()
        return entry(state, state.getString("active"))
    }

    fun versionId(): String? = activeEntry().optString("versionId").takeIf { it.isNotBlank() }

    fun list(): JSONArray {
        val state = read()
        val entries = state.getJSONArray("entries")
        return JSONArray((0 until entries.length()).map { index ->
            val value = JSONObject(entries.getJSONObject(index).toString())
            value.put("active", value.getString("id") == state.getString("active"))
                .put("directory", directory(value.getString("id")).absolutePath)
        })
    }

    fun create(name: String, versionId: String?, preferences: JSONObject): JSONObject {
        val state = read()
        require(state.getJSONArray("entries").length() < 100) { "最多创建 100 个实例" }
        val value = JSONObject().put("id", UUID.randomUUID().toString()).put("name", validName(name))
            .put("preferences", preferences)
        versionId?.let { TmlVersionCatalog.checkId(it); value.put("versionId", it) }
        ensureModsDirectory(value.getString("id"))
        state.getJSONArray("entries").put(value)
        ModRepository.write(catalog, state.toString(2))
        return value
    }

    fun select(id: String) {
        val state = read()
        require(!entry(state, id).optBoolean("archived")) { "请先恢复归档实例" }
        state.put("active", id)
        ModRepository.write(catalog, state.toString(2))
    }

    fun rename(id: String, name: String) {
        val state = read()
        entry(state, id).put("name", validName(name))
        ModRepository.write(catalog, state.toString(2))
    }

    fun archive(id: String, archived: Boolean) {
        require(id != DEFAULT) { "默认实例不能归档" }
        val state = read()
        val item = entry(state, id)
        require(!item.optBoolean("deleting")) { "请继续删除此实例" }
        item.put("archived", archived)
        if (archived && state.getString("active") == id) state.put("active", DEFAULT)
        ModRepository.write(catalog, state.toString(2))
    }

    fun delete(id: String) {
        require(id != DEFAULT) { "默认实例不能删除" }
        val state = read()
        val item = entry(state, id)
        val instance = directory(id).parentFile!!
        val backups = File(root, "backups")
        require(!Files.isSymbolicLink(backups.toPath())) { "备份目录不能使用符号链接" }

        // Persist the fallback first. A failed or interrupted cleanup can be retried from the list.
        item.put("deleting", true).put("archived", true)
        if (state.getString("active") == id) state.put("active", DEFAULT)
        ModRepository.write(catalog, state.toString(2))
        deleteTree(instance)
        deleteTree(File(backups, id))
        val latest = read()
        val entries = latest.getJSONArray("entries")
        entries.remove((0 until entries.length()).first { entries.getJSONObject(it).getString("id") == id })
        ModRepository.write(catalog, latest.toString(2))
    }

    fun setVersion(id: String?) {
        id?.let(TmlVersionCatalog::checkId)
        val state = read()
        entry(state, state.getString("active")).put("versionId", id)
        ModRepository.write(catalog, state.toString(2))
    }

    fun preferences(withControlTextureSource: Boolean = false): JSONObject {
        val item = activeEntry()
        val preferences = item.optJSONObject("preferences") ?: JSONObject()
        if (withControlTextureSource) {
            val file = controlTextureSourceFile(directory(item.getString("id")))
            val saved = runCatching {
                if (Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) && file.length() <= 64)
                    file.readText().trim() else null
            }.getOrNull()
            val source = saved?.takeIf { it in CONTROL_TEXTURE_SOURCES }
                ?: preferences.optString("controlTextureSource").takeIf { it in CONTROL_TEXTURE_SOURCES } ?: "drawn"
            preferences.put("controlTextureSource", source)
        }
        return preferences
    }

    fun saveControlTextureSource(source: String) {
        require(source in CONTROL_TEXTURE_SOURCES)
        ModRepository.write(controlTextureSourceFile(userData()), source)
    }

    fun initializeControlTextureSource(defaultSource: String): String {
        require(defaultSource in CONTROL_TEXTURE_SOURCES)
        val item = activeEntry()
        val file = controlTextureSourceFile(directory(item.getString("id")))
        val saved = runCatching {
            if (Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) && file.length() <= 64)
                file.readText().trim() else null
        }.getOrNull()?.takeIf { it in CONTROL_TEXTURE_SOURCES }
        if (saved != null) return saved

        val legacy = item.optJSONObject("preferences")?.optString("controlTextureSource")
            ?.takeIf { it in CONTROL_TEXTURE_SOURCES }
        val source = legacy ?: defaultSource
        ModRepository.write(file, source)
        return source
    }

    fun savePreferences(value: JSONObject) {
        val state = read()
        entry(state, state.getString("active")).put("preferences", value)
        ModRepository.write(catalog, state.toString(2))
    }

    private fun validName(name: String): String = name.trim().also {
        require(it.length in 1..80 && it.none { c -> c.code < 32 }) { "请输入 1–80 个字符的实例名称" }
    }

    private fun checkId(id: String) {
        require(id == DEFAULT || runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) { "无效实例标识" }
    }

    companion object {
        const val DEFAULT = "default"

        val CONTROL_TEXTURE_SOURCES = setOf("drawn", "pe", "calamity")
        fun controlTextureSourceFile(userData: File) = File(userData, "mobile-control-texture-source.txt")
        fun renderResolutionFile(userData: File) = File(userData, "mobile-render-resolution.txt")
    }
}
