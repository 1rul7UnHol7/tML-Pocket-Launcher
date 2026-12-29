package app.com.tmlpocket.feature.mods

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

class ModRepository @JvmOverloads constructor(
    val userData: File,
    private val indexFile: File? = null,
    private val workshopSources: File? = null,
) {
    class MissingDependencies(val versions: Map<String, String>) :
        IllegalStateException("Missing dependencies: " + versions.keys.joinToString(", "))

    private val root = File(userData, "Mods")
    private val enabledFile = File(root, "enabled.json")
    private val packsFile = File(userData, "launcher-mod-packs.json")

    private data class CachedMod(
        val size: Long, val modified: FileTime, val key: Any?, val metadata: TmodMetadata, val digest: Lazy<String>,
    )
    private val cache = mutableMapOf<File, CachedMod>()

    private var restored = false
    private var indexDirty = false
    private var byName: Map<String, List<File>> = emptyMap()
    private var indexedDirectoryTime: FileTime? = null
    private val iconCache = lazy {
        object : androidx.collection.LruCache<File, String>(4 * 1024 * 1024) {
            override fun sizeOf(key: File, value: String) = 64 + value.length * 2
        }
    }

    private fun restoreIndex(): JSONObject? {
        if (restored) return null
        restored = true
        val file = indexFile ?: return null
        return runCatching { JSONObject(file.readText()).getJSONObject("mods") }.getOrNull()
    }

    private fun saveIndex() {
        val file = indexFile ?: return
        if (!indexDirty) return
        runCatching {
            val rows = JSONObject()
            for ((source, record) in cache) {
                rows.put(source.name, record.metadata.json(false)
                    .put("optionalDeps", JSONArray(record.metadata.optionalDependencies))
                    .put("mtime", record.modified.toString()).put("fileKey", record.key?.toString().orEmpty()))
            }
            write(file, JSONObject().put("mods", rows).toString())
            indexDirty = false
        }
    }

    private fun restoredMetadata(row: JSONObject?, attrs: BasicFileAttributes): TmodMetadata? {
        if (row == null || row.optLong("size", -1) != attrs.size() ||
            row.optString("mtime") != attrs.lastModifiedTime().toString() ||
            row.optString("fileKey") != attrs.fileKey()?.toString().orEmpty()) return null
        return runCatching {
            TmodMetadata(row.getString("id"), row.getString("version"), row.getString("loaderVersion"),
                row.getString("title"), row.getString("author"), row.getString("description"),
                row.getJSONArray("deps").strings(), row.getInt("side"), attrs.size(), row.getJSONArray("optionalDeps").strings())
        }.getOrNull()
    }

    private fun CachedMod.matches(attrs: BasicFileAttributes) =
        size == attrs.size() && modified == attrs.lastModifiedTime() && key == attrs.fileKey()

    private fun invalidate(file: File) {
        if (cache.remove(file) != null) indexDirty = true
        if (iconCache.isInitialized()) iconCache.value.remove(file)
        indexedDirectoryTime = null
    }

    private fun readMetadata(file: File, attrs: BasicFileAttributes, saved: JSONObject? = null): TmodMetadata {
        invalidate(file)
        val restored = restoredMetadata(saved?.optJSONObject(file.name), attrs)
        return (restored ?: TmodReader.read(file)).also {
            if (restored == null) indexDirty = true
            cache[file] = CachedMod(attrs.size(), attrs.lastModifiedTime(), attrs.fileKey(), it, lazy { digest(file) })
        }
    }

    private fun File.isTmodExtension(): Boolean = extension.equals("tmod", ignoreCase = true)

    private fun directoryTime() = runCatching { Files.getLastModifiedTime(root.toPath()) }.getOrNull()

    @Synchronized private fun scan(): List<Pair<File, Result<TmodMetadata>>> {
        val directoryTime = directoryTime()
        val files = root.listFiles().orEmpty().filter { it.isTmodExtension() && it.isFile }.sortedBy { it.name }
        val saved = restoreIndex()
        for (removed in cache.keys - files.toSet()) invalidate(removed)
        val scanned = files.map { file ->
            file to runCatching {
                val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                val prior = cache[file]
                if (prior != null && prior.matches(attrs)) prior.metadata else readMetadata(file, attrs, saved)
            }
        }
        if (saved != null && saved.length() != cache.size) indexDirty = true
        byName = scanned.filter { it.second.isSuccess }.groupBy({ it.second.getOrThrow().name }, { it.first })
        indexedDirectoryTime = directoryTime
        saveIndex()
        return scanned
    }

    @Synchronized fun findModFile(id: String): File? {
        if (indexedDirectoryTime == null || indexedDirectoryTime != directoryTime()) scan()
        byName[id]?.firstOrNull { it.isFile }?.let { return it }
        byName.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value?.firstOrNull { it.isFile }?.let { return it }
        return root.listFiles()?.firstOrNull {
            it.isFile && it.isTmodExtension() && it.nameWithoutExtension.equals(id, ignoreCase = true)
        }
    }

    @Synchronized fun icons(ids: List<String>): JSONObject {
        require(ids.size in 1..30) { "Up to 30 mod icons can be read at once." }
        val icons = iconCache.value
        val result = JSONObject()
        val pending = ids.toMutableSet()
        require(pending.all(modInternalName::matches)) { "Invalid mod name" }
        if (indexedDirectoryTime == null || indexedDirectoryTime != directoryTime()) scan()
        for (id in ids.distinct()) {
            for (file in byName[id].orEmpty()) {
                if (Files.isSymbolicLink(file.toPath())) continue
                val record = cache[file] ?: continue
                val current = runCatching { Files.readAttributes(file.toPath(), BasicFileAttributes::class.java) }.getOrNull()
                if (current == null || !record.matches(current)) continue
                val icon = icons.get(file) ?: runCatching { TmodReader.readIcon(file, setOf(id))?.second.orEmpty() }
                    .getOrNull()?.also { icons.put(file, it) } ?: continue
                pending.remove(id)
                if (icon.isNotEmpty()) {
                    result.put(id, icon)
                    break
                }
            }
        }
        // A file may have been replaced in place or have readable artwork but invalid metadata.
        if (pending.isNotEmpty()) for (file in root.listFiles().orEmpty().sortedBy { it.name }) {
            if (pending.isEmpty()) break
            if (!file.isTmodExtension() || Files.isSymbolicLink(file.toPath()) || !file.isFile) continue
            val (id, icon) = runCatching { TmodReader.readIcon(file, pending) }.getOrNull() ?: continue
            result.put(id, icon)
            pending.remove(id)
        }
        return result
    }

    @Synchronized fun list(): JSONArray {
        val enabled = try {
            enabled()
        } catch (_: org.json.JSONException) {
            // tML handles invalid selections at load time. Listing installed files is read-only.
            emptySet()
        }
        val enabledLower = enabled.mapTo(mutableSetOf()) { it.lowercase() }
        val result = JSONArray()
        val scanned = scan()
        val installedByLower = scanned.mapNotNull { (_, read) -> read.getOrNull() }.associateBy { it.name.lowercase() }
        val counts = scanned.mapNotNull { it.second.getOrNull()?.name?.lowercase() }.groupingBy { it }.eachCount()
        scanned.forEach { (file, read) ->
            read.fold(
                onSuccess = { meta ->
                    result.put(
                        meta
                            .json(meta.name.lowercase() in enabledLower)
                            .put("changed", file.lastModified())
                            .put("workshopId", if (counts[meta.name.lowercase()] == 1)
                                workshopSource(file) { cache.getValue(file).digest.value } else null)
                            .put("dependencies", dependencyStatus(meta, installedByLower, enabledLower))
                    )
                },
                onFailure = { failure ->
                    result.put(
                        JSONObject()
                            .put("id", file.nameWithoutExtension)
                            .put("title", file.name)
                            .put("size", file.length())
                            .put("changed", file.lastModified())
                            .put("error", failure.message ?: failure.javaClass.simpleName)
                            .put("enabled", false)
                            .put("deps", JSONArray())
                    )
                },
            )
        }
        return result
    }

    private fun dependencyStatus(
        mod: TmodMetadata,
        installedByLower: Map<String, TmodMetadata>,
        enabledLower: Set<String>,
    ): JSONArray {
        val dependencies = JSONArray()
        fun append(references: List<String>, optional: Boolean) {
            references.distinct().forEach { reference ->
                val (name, requiredVersion) = dependencyReference(reference)
                val local = installedByLower[name.lowercase()]
                val canonicalName = local?.name ?: name
                val status = when {
                    local == null -> "missing"
                    requiredVersion.isNotEmpty() && !versionAtLeast(local.version, requiredVersion) -> "outdated"
                    canonicalName.lowercase() !in enabledLower -> "disabled"
                    else -> "enabled"
                }
                dependencies.put(
                    JSONObject()
                        .put("name", canonicalName)
                        .put("title", local?.title ?: name)
                        .put("requiredVersion", requiredVersion)
                        .put("installedVersion", local?.version.orEmpty())
                        .put("optional", optional)
                        .put("status", status)
                )
            }
        }
        append(mod.dependencies, false)
        append(mod.optionalDependencies, true)
        return dependencies
    }

    // The source records live in app private storage, outside game folders and backups.
    private fun sourceRecord(file: File) = workshopSources?.let { File(it, file.name) }

    private fun workshopSource(file: File, digestOfFile: () -> String): String? = runCatching {
        if (Files.isSymbolicLink(file.toPath())) return null
        val record = sourceRecord(file) ?: return null
        if (!record.isFile) return null
        val saved = JSONObject(record.readText())
        if (saved.getString("sha256") != digestOfFile()) return null
        saved.getString("id")
    }.getOrNull()

    private fun digest(file: File): String {
        val sha256 = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                sha256.update(buffer, 0, count)
            }
        }
        return sha256.digest().joinToString("") { "%02x".format(it) }
    }

    @Synchronized fun importFile(file: File) {
        installFile(file, null, false, null)
    }

    @Synchronized internal fun installWorkshopFile(
        file: File,
        sourceId: String,
        update: Boolean,
        localRevision: JSONObject? = null,
        validate: (TmodMetadata) -> Unit = {},
    ): String = installFile(file, sourceId, update, localRevision, validate)

    private fun attributes(file: File) =
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)

    private fun installFile(
        file: File,
        sourceId: String?,
        update: Boolean,
        localRevision: JSONObject?,
        validate: (TmodMetadata) -> Unit = {},
    ): String {
        val staged = attributes(file)
        require(staged.isRegularFile) { "Invalid temporary mod file" }
        val meta = TmodReader.read(file, verifyHash = true)
        validate(meta)
        require(meta.name != LegacyTouchMod.ID) { "MobileJoystick is included as a launcher game patch." }
        check(root.isDirectory || root.mkdirs()) { "Could not create the mod directory." }
        val canonical = File(root, "${meta.name}.tmod")
        val ignoreCase = sourceId != null
        val existing = root.listFiles().orEmpty().filter { candidate ->
            if (!candidate.isTmodExtension()) return@filter false
            val attrs = attributes(candidate)
            if (!attrs.isRegularFile) return@filter false
            // A directory timestamp misses in-place edits. Check each file and always
            // re-read a possible replacement before choosing an overwrite target.
            val prior = cache[candidate]
            if (prior != null && prior.matches(attrs) && !prior.metadata.name.equals(meta.name, ignoreCase) &&
                runCatching { TmodReader.readName(candidate) }.getOrNull() == prior.metadata.name) {
                return@filter false
            }
            runCatching { readMetadata(candidate, attrs).name }.getOrNull()?.equals(meta.name, ignoreCase) == true
        }
        require(existing.size <= 1) { "Multiple copies of ${meta.name} were found. Keep one copy and import again." }
        val destination = existing.singleOrNull() ?: canonical
        require(!Files.isSymbolicLink(destination.toPath())) { "The mod destination cannot be a symbolic link." }
        if (existing.isEmpty() && destination.isFile) {
            require(runCatching { TmodReader.read(destination) }.isFailure) { "Another mod already uses this file name: ${destination.name}" }
        }
        val record = sourceRecord(destination)
        if (sourceId != null) {
            checkNotNull(record)
            require(!update || existing.isNotEmpty()) { "Installed mod not found. Check for updates again." }
            val installedSource = if (destination.isFile) workshopSource(destination) { digest(destination) } else null
            if (localRevision != null) {
                // A first Workshop update may adopt only the unchanged, unbound file the user selected.
                require(update && installedSource == null && existing.size == 1) { "The local mod has changed. Check for updates again." }
                val installed = TmodReader.read(destination)
                require(installed.name == meta.name && installed.version == localRevision.getString("version") &&
                    destination.lastModified() == localRevision.getLong("changed") && installed.size == localRevision.getLong("size") &&
                    newerVersion(meta.version, installed.version)) { "The local mod has changed. Check for updates again." }
            } else {
                require(!destination.exists() || installedSource == sourceId) {
                    "The installed mod has a different or unknown Workshop source. Check for updates in Mods."
                }
            }
        }

        val source = sourceId?.let { JSONObject().put("id", it).put("sha256", digest(file)) }
        val current = attributes(file)
        require(current.isRegularFile && staged.size() == current.size() &&
            staged.lastModifiedTime() == current.lastModifiedTime() && staged.fileKey() == current.fileKey()) {
            "The temporary mod file changed. Try again."
        }
        // Clear the old binding first so an interruption cannot authorize the wrong source.
        if (record != null) Files.deleteIfExists(record.toPath())
        Files.move(file.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        invalidate(destination)
        if (source != null) write(checkNotNull(record), source.toString())
        return meta.name
    }

    fun createImportTemp(): File {
        check(userData.isDirectory || userData.mkdirs()) { "Could not create the mod staging directory." }
        return File.createTempFile(".mod-import-", ".tmp", userData)
    }

    fun setEnabled(ids: Set<String>, value: Boolean, replace: Boolean = false) {
        val mods = metadata()
        val canonicalByLower = mods.keys.associateBy { it.lowercase() }
        val resolvedIds = linkedSetOf<String>()
        for (id in ids) {
            val canonical = canonicalByLower[id.lowercase()]
            require(canonical != null) { "The selected mod could not be found." }
            resolvedIds.add(canonical)
        }
        val selected = if (replace) mutableSetOf() else enabled().mapNotNullTo(mutableSetOf()) { canonicalByLower[it.lowercase()] ?: it }
        if (value) {
            val validated = mutableSetOf<String>()
            val missing = linkedMapOf<String, String>()
            fun enable(id: String, visiting: MutableSet<String>) {
                if (id in validated) return
                require(visiting.add(id)) { "Circular mod dependency: $id" }
                val mod = mods.getValue(id)
                mod.dependencies.forEach { reference ->
                    val (dependency, requiredVersion) = dependencyReference(reference)
                    val canonicalDep = canonicalByLower[dependency.lowercase()]
                    val installed = canonicalDep?.let { mods[it] }
                    if (installed == null || (requiredVersion.isNotEmpty() && !versionAtLeast(installed.version, requiredVersion))) {
                        val name = canonicalDep ?: missing.keys.find { it.equals(dependency, true) } ?: dependency
                        val previous = missing[name]
                        if (previous == null || versionAtLeast(requiredVersion, previous)) {
                            missing[name] = requiredVersion
                        }
                        return@forEach
                    }
                    enable(canonicalDep, visiting)
                }
                visiting.remove(id)
                selected.add(id)
                validated.add(id)
            }
            resolvedIds.forEach { enable(it, mutableSetOf()) }
            if (missing.isNotEmpty()) throw MissingDependencies(missing)
        } else {
            selected.removeAll(resolvedIds)
            var changed: Boolean
            do {
                changed =
                    selected.removeAll { id ->
                        mods[id]?.dependencies?.any {
                            val dep = it.substringBefore('@').trim()
                            (canonicalByLower[dep.lowercase()] ?: dep) !in selected
                        } == true
                    }
            } while (changed)
        }
        write(enabledFile, JSONArray(selected.sorted()).toString(2))
    }

    @Synchronized fun delete(id: String) {
        require(id.matches(modInternalName)) { "Invalid mod name" }
        if (id in metadata()) setEnabled(setOf(id), false)
        // Metadata name, rather than a user-supplied path, selects the file.
        var deletedAny = false
        root
            .listFiles()
            ?.filter { it.isTmodExtension() }
            ?.forEach { file ->
                val result = runCatching { TmodReader.read(file).name }
                if (
                    result.getOrNull() == id ||
                        (result.isFailure && file.nameWithoutExtension == id)
                )
                {
                    sourceRecord(file)?.let { Files.deleteIfExists(it.toPath()) }
                    check(file.delete()) { "Could not delete the mod." }
                    invalidate(file)
                    deletedAny = true
                }
            }
        if (deletedAny) {
            byName = byName.filterKeys { it != id }
            saveIndex()
        }
    }

    fun packs(): JSONArray = if (packsFile.isFile) JSONArray(packsFile.readText()) else JSONArray()

    fun importPack(file: File, defaultName: String): JSONObject {
        val bytes = file.readBytes()
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> Charsets.UTF_16LE
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        val reader = JSONTokener(String(bytes, charset).removePrefix("\uFEFF"))
        val value = reader.nextValue()
        require(reader.nextClean() == '\u0000') { "Unexpected content after the mod pack JSON." }
        val (name, list) = when (value) {
            is JSONArray -> defaultName to value
            is JSONObject -> {
                val name = value.opt("name") as? String ?: error("The mod pack has no name.")
                name to (value.optJSONArray("mods") ?: error("The mod pack is missing its mods list."))
            }
            else -> error("Choose a JSON file containing a mod list.")
        }
        val ids = (0 until list.length()).map { index ->
            list.get(index) as? String ?: error("Mod list entry ${index + 1} must be an internal mod name")
        }
        return savePack(name, ids)
    }

    fun savePack(name: String, ids: List<String> = enabled().sorted()): JSONObject {
        require(name.trim().isNotEmpty() && name.length <= 80 && ids.size <= 4096) { "Invalid mod pack name or list" }
        require(ids.all(modInternalName::matches)) { "Invalid mod name" }
        val array = packs()
        val pack = JSONObject().put("name", name.trim()).put("mods", JSONArray(ids.distinct()))
        val result = JSONArray()
        for (i in 0 until array.length()) if (
            array.getJSONObject(i).getString("name") != name.trim()
        )
            result.put(array.get(i))
        require(result.length() < 200) { "The mod pack limit has been reached" }
        result.put(pack)
        write(packsFile, result.toString(2))
        return pack
    }

    fun applyPack(name: String) {
        val pack =
            packs().let { array ->
                (0 until array.length())
                    .map { array.getJSONObject(it) }
                    .firstOrNull { it.getString("name") == name }
            } ?: error("Mod pack could not be found")
        val ids = pack.getJSONArray("mods").strings().filter { it != LegacyTouchMod.ID }.toSet()
        // Resolve the complete selection before its single atomic commit.
        setEnabled(ids, true, replace = true)
    }

    fun deletePack(name: String) {
        val array = packs()
        val remaining = JSONArray()
        for (index in 0 until array.length()) {
            val pack = array.getJSONObject(index)
            if (pack.getString("name") != name) remaining.put(pack)
        }
        write(packsFile, remaining.toString(2))
    }

    private fun metadata() = scan().mapNotNull { it.second.getOrNull() }.associateBy { it.name }

    private fun enabled(): Set<String> =
        if (enabledFile.isFile) JSONArray(enabledFile.readText()).strings().toSet() else emptySet()

    companion object {
        private fun dependencyReference(reference: String): Pair<String, String> =
            reference.substringBefore('@').trim() to reference.substringAfter('@', "").trim()

        fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

        fun write(file: File, contents: String) {
            check(file.parentFile?.isDirectory == true || file.parentFile?.mkdirs() == true)
            val temp = File.createTempFile(".launcher-", ".json", file.parentFile)
            try {
                temp.outputStream().use { stream ->
                    stream.write(contents.toByteArray(Charsets.UTF_8))
                    stream.fd.sync()
                }
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } finally {
                temp.delete()
            }
        }

        // System.Version treats missing build/revision components as -1, unlike dependency minima.
        private fun newerVersion(candidate: String, current: String): Boolean {
            fun parts(value: String): List<Int>? {
                val components = value.split('.')
                if (components.size !in 2..4) return null
                return components.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
            }
            val next = parts(candidate) ?: return false
            val old = parts(current) ?: return false
            for (i in 0..3) {
                val diff = next.getOrElse(i) { -1 }.compareTo(old.getOrElse(i) { -1 })
                if (diff != 0) return diff > 0
            }
            return false
        }

        internal fun versionAtLeast(actual: String, required: String): Boolean {
            val left = actual.split('.').map { it.toIntOrNull() ?: 0 }
            val right = required.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(left.size, right.size)) {
                val diff = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
                if (diff != 0) return diff > 0
            }
            return true
        }
    }
}
