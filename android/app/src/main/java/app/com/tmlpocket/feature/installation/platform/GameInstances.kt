package app.com.tmlpocket.feature.installation.platform

import app.com.tmlpocket.feature.installation.domain.TerrariaSource
import app.com.tmlpocket.feature.installation.domain.TmlVersionCatalog
import app.com.tmlpocket.feature.installation.domain.deleteTree
import app.com.tmlpocket.feature.mods.ModRepository
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal class GameInstances(private val root: File) {
    private val catalog = File(root, "instances.json")

    private fun read(): JSONObject {
        if (Files.notExists(catalog.toPath(), NOFOLLOW_LINKS)) return JSONObject().put("active", DEFAULT).put("entries", JSONArray()
            .put(JSONObject().put("id", DEFAULT).put("name", "Default instance")))
        require(Files.isRegularFile(catalog.toPath(), NOFOLLOW_LINKS) && catalog.length() <= 1024 * 1024) { "Invalid instance directory record." }
        return JSONObject(catalog.readText()).also { state ->
            val entries = state.getJSONArray("entries")
            require(entries.length() in 1..100) { "Invalid instance count." }
            val ids = mutableSetOf<String>()
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                checkId(entry.getString("id"))
                require(ids.add(entry.getString("id"))) { "Duplicate instance ID." }
            }
            require(DEFAULT in ids && state.getString("active") in ids) { "The active instance does not exist." }
        }
    }

    fun activeId(): String = read().getString("active")

    private fun entry(state: JSONObject, id: String): JSONObject {
        checkId(id)
        val entries = state.getJSONArray("entries")
        return (0 until entries.length()).map { entries.getJSONObject(it) }
            .firstOrNull { it.getString("id") == id } ?: error("This instance does not exist.")
    }

    fun userData(): File = directory(activeId())

    /** The private shared-storage flag is committed only after all instances have been cleaned. */
    internal fun resetForFreshInstall(cancelled: () -> Boolean) {
        check(SharedGameMigration.isManaged(root.toPath())) { "Invalid instance directory record." }
        val backups = File(root, "backups")
        require(!Files.isSymbolicLink(backups.toPath())) { "The backup directory cannot be a symbolic link." }
        val entries = read().getJSONArray("entries")
        val retained = JSONArray()
        val data = (0 until entries.length()).map { index ->
            val entry = entries.getJSONObject(index)
            val id = entry.getString("id")
            retained.put(JSONObject().put("id", id).put("name", entry.getString("name")))
            val folder = directory(id)
            for (name in listOf("Players", "Worlds", "Mods", "ModConfigs", "ModPacks")) {
                val path = folder.toPath().resolve(name)
                require(Files.notExists(path, NOFOLLOW_LINKS) || Files.isDirectory(path, NOFOLLOW_LINKS)) {
                    "Invalid game settings file. Reset canceled."
                }
            }
            val backup = File(backups, id)
            require(!Files.isSymbolicLink(backup.toPath())) { "The backup directory cannot be a symbolic link." }
            androidSaveBackups(folder, backup)
        }
        // Check recovery for every instance before removing any settings or backups.
        for (saves in data) {
            if (cancelled()) throw CancellationException("Operation canceled.")
            saves.recover()
        }
        for (saves in data) {
            if (cancelled()) throw CancellationException("Operation canceled.")
            saves.withSaveAccess { path -> clearInstanceSettings(path) }
        }
        if (cancelled()) throw CancellationException("Operation canceled.")
        deleteTree(backups)
        ModRepository.write(catalog, JSONObject().put("active", DEFAULT).put("entries", retained).toString(2))
    }

    private fun clearInstanceSettings(data: Path) {
        Files.newDirectoryStream(data).use { entries ->
            for (path in entries) {
                when (path.fileName.toString().lowercase(Locale.ROOT)) {
                    "players", "worlds", ".save-backup.lock",
                    "mods", "modconfigs", "modpacks", "launcher-mod-packs.json" -> continue
                    else -> deleteTree(path.toFile())
                }
            }
        }
    }

    enum class ResetTarget { INPUT, GAME_AND_INPUT, MOD_CONFIGS }

    fun resetGameConfig(id: String, target: ResetTarget, cancelled: () -> Boolean): Boolean {
        check(activeId() == id) { "The active instance changed. Refresh and try again." }
        val root = directory(id).toPath()
        val files = when (target) {
            ResetTarget.INPUT -> listOf(root.resolve("input profiles.json"))
            ResetTarget.GAME_AND_INPUT -> listOf(root.resolve("input profiles.json"), root.resolve("config.json"))
            ResetTarget.MOD_CONFIGS -> modConfigFiles(root.resolve("ModConfigs"))
        }.filterNot { Files.notExists(it, NOFOLLOW_LINKS) }
        if (files.isEmpty()) return false
        check(files.all { Files.isRegularFile(it, NOFOLLOW_LINKS) }) { "Invalid game settings file. Reset canceled." }
        if (cancelled()) throw CancellationException("Operation canceled.")

        val backups = root.resolve("ConfigBackups")
        if (Files.notExists(backups, NOFOLLOW_LINKS)) Files.createDirectory(backups)
        check(Files.isDirectory(backups, NOFOLLOW_LINKS)) { "Invalid settings backup folder. Reset canceled." }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        val backup = Files.createTempDirectory(backups, "$stamp-")
        val moved = mutableListOf<Path>()
        try {
            for (file in files) {
                if (cancelled()) throw CancellationException("Operation canceled.")
                Files.move(file, backup.resolve(file.fileName))
                moved.add(file)
            }
        } catch (failure: Exception) {
            for (file in moved.asReversed()) {
                runCatching { Files.move(backup.resolve(file.fileName), file) }.onFailure(failure::addSuppressed)
            }
            runCatching { Files.delete(backup) }.onFailure(failure::addSuppressed)
            if (failure is CancellationException && failure.suppressed.isEmpty()) throw failure
            throw IllegalStateException("Reset failed. Check file permissions and the settings backup folder.", failure)
        }
        return true
    }

    private fun modConfigFiles(directory: Path): List<Path> {
        if (Files.notExists(directory, NOFOLLOW_LINKS)) return emptyList()
        check(Files.isDirectory(directory, NOFOLLOW_LINKS)) { "Invalid game settings file. Reset canceled." }
        return Files.newDirectoryStream(directory).use { entries ->
            entries.filter { path ->
                val name = path.fileName.toString()
                // MobileJoystick stores legacy touch controls and saved servers here.
                name.endsWith(".json", true) && !name.startsWith("MobileJoystick_", true)
            }
        }
    }

    fun ensureModsDirectory(id: String) {
        val mods = File(directory(id), "Mods").toPath()
        require(!Files.isSymbolicLink(mods)) { "Symbolic links are not allowed for mod directories." }
        Files.createDirectories(mods)
    }

    private fun directory(id: String): File {
        checkId(id)
        val instances = File(root, "instances")
        val instance = File(instances, id)
        val result = if (id == DEFAULT) File(root, "userdata") else File(instance, "userdata")
        require(listOf(instances, instance, result).none { Files.isSymbolicLink(it.toPath()) }) { "The instance directory cannot be a symbolic link." }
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
        require(state.getJSONArray("entries").length() < 100) { "Up to 100 instances are supported" }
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
        require(!entry(state, id).optBoolean("archived")) { "Restore the archived instance first." }
        state.put("active", id)
        ModRepository.write(catalog, state.toString(2))
    }

    fun rename(id: String, name: String) {
        val state = read()
        entry(state, id).put("name", validName(name))
        ModRepository.write(catalog, state.toString(2))
    }

    fun archive(id: String, archived: Boolean) {
        require(id != DEFAULT) { "The default instance cannot be archived." }
        val state = read()
        val item = entry(state, id)
        require(!item.optBoolean("deleting")) { "Resume deleting this instance." }
        item.put("archived", archived)
        if (archived && state.getString("active") == id) state.put("active", DEFAULT)
        ModRepository.write(catalog, state.toString(2))
    }

    fun delete(id: String) {
        require(id != DEFAULT) { "The default instance cannot be deleted." }
        val state = read()
        val item = entry(state, id)
        val instance = directory(id).parentFile!!
        val backups = File(root, "backups")
        require(!Files.isSymbolicLink(backups.toPath())) { "The backup directory cannot be a symbolic link." }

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
        if (withControlTextureSource) preferences.put("controlTextureSource", savedControlTextureSource(item) ?: "drawn")
        return preferences
    }

    fun saveControlTextureSource(source: String) {
        require(source in CONTROL_TEXTURE_SOURCES)
        ModRepository.write(controlTextureSourceFile(userData()), source)
    }

    fun savedControlTextureSource(): String? = savedControlTextureSource(activeEntry())

    private fun savedControlTextureSource(item: JSONObject): String? =
        readControlTextureSource(controlTextureSourceFile(directory(item.getString("id")))) ?: legacyTextureSource(item)

    private fun legacyTextureSource(item: JSONObject): String? =
        item.optJSONObject("preferences")?.optString("controlTextureSource")?.takeIf { it in CONTROL_TEXTURE_SOURCES }

    private fun readControlTextureSource(file: File): String? = runCatching {
        if (Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() <= 64)
            file.readText().trim().takeIf { it in CONTROL_TEXTURE_SOURCES } else null
    }.getOrNull()

    fun initializeControlTextureSource(edition: TerrariaSource): String {
        val item = activeEntry()
        val file = controlTextureSourceFile(directory(item.getString("id")))
        readControlTextureSource(file)?.let { return it }
        val source = legacyTextureSource(item) ?: defaultControlTextureSource(edition)
        ModRepository.write(file, source)
        return source
    }

    fun savePreferences(value: JSONObject) {
        val state = read()
        entry(state, state.getString("active")).put("preferences", value)
        ModRepository.write(catalog, state.toString(2))
    }

    private fun validName(name: String): String = name.trim().also {
        require(it.length in 1..80 && it.none { c -> c.code < 32 }) { "Enter an instance name between 1 and 80 characters" }
    }

    private fun checkId(id: String) {
        require(id == DEFAULT || runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) { "Invalid instance ID." }
    }

    companion object {
        const val DEFAULT = "default"

        fun defaultControlTextureSource(edition: TerrariaSource): String = when (edition) {
            TerrariaSource.ANDROID -> "pe"
            TerrariaSource.GOG, TerrariaSource.STEAM -> "drawn"
        }

        val CONTROL_TEXTURE_SOURCES = setOf("drawn", "pe", "calamity", "fargo", "compact")
        fun controlTextureSourceFile(userData: File) = File(userData, "mobile-control-texture-source.txt")
        fun renderResolutionFile(userData: File) = File(userData, "mobile-render-resolution.txt")
    }
}
