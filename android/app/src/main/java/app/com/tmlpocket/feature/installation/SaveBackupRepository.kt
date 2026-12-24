package app.com.tmlpocket.feature.installation

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Call off the main thread, with the game stopped (including during recovery). All extensions
 * below Players/ and Worlds/ are retained. Other userdata is never replaced.
 *
 * Repository calls are serialized across instances and processes. The on-disk journal is a
 * write-ahead undo log: an interrupted, uncommitted restore always returns to the old pair.
 * Readers outside this repository must call recover() before using saves after a restart;
 * two directory renames cannot provide a simultaneous switch to a running game.
 */
internal class SaveBackupRepository(
    private val userData: File,
    private val backupRoot: File,
    private val flushDirectory: (Path) -> Unit = ::syncAndroidDirectory,
) {
    fun list(): JSONArray = locked { data, backups ->
        recoverLocked(data, backups)
        JSONArray(archives(backups).sortedByDescending { Files.getLastModifiedTime(it, NOFOLLOW_LINKS).toMillis() }
            .map { metadata(it) })
    }

    fun create(cancelled: () -> Boolean = { false }): JSONObject = locked { data, backups ->
        recoverLocked(data, backups)
        createLocked(data, backups, cancelled)
    }

    /** Export a validated snapshot, not a backup ID. The caller owns the destination stream. */
    fun exportCurrent(output: OutputStream, cancelled: () -> Boolean = { false }) = locked { data, backups ->
        recoverLocked(data, backups)
        val staged = backups.resolve(".backup-${UUID.randomUUID()}.tmp")
        try {
            writeArchive(data, staged, cancelled)
            Files.newInputStream(staged, READ, NOFOLLOW_LINKS).use { copy(it, output, MAX_BYTES, cancelled, CRC32()) }
            output.flush()
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    /** Publish a complete ZIP in the selected existing directory on its own filesystem. */
    fun exportToDirectory(directory: File, cancelled: () -> Boolean = { false }): File = locked { data, backups ->
        recoverLocked(data, backups)
        checkCancelled(cancelled)
        val folder = directory.toPath().toAbsolutePath().normalize()
        this.directory(folder)
        val excluded = (TREES + TRANSACTION).map(data::resolve).filter(::exists)
        checkBackup(generateSequence(folder) { it.parent }.none { parent -> excluded.any { Files.isSameFile(parent, it) } }) {
            "不能将备份导出到 Players、Worlds 或恢复工作目录内。"
        }
        val staged = folder.resolve(".backup-${UUID.randomUUID()}.tmp")
        try {
            writeArchive(data, staged, cancelled)
            checkCancelled(cancelled)
            val target = folder.resolve("tml-saves-${UUID.randomUUID()}.zip")
            // A link publishes the finished inode atomically and fails if the name is taken.
            // Android shared/FAT storage often forbids links. Its same-directory move uses
            // rename, and omitting REPLACE_EXISTING keeps the provider's no-clobber check.
            try {
                Files.createLink(target, staged)
            } catch (taken: java.nio.file.FileAlreadyExistsException) {
                throw taken
            } catch (_: java.nio.file.FileSystemException) {
                Files.move(staged, target)
            } catch (_: UnsupportedOperationException) {
                Files.move(staged, target)
            }
            syncDirectory(folder)
            target.toFile()
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    /**
     * Return the number of imported files. Accept ZIPs, Players/Worlds and their direct parent.
     * Inputs may share directories. Duplicate file paths, portable aliases and type conflicts
     * reject the entire selection. An imported file replaces an exact match in the live saves.
     */
    fun importSelection(files: List<File>, cancelled: () -> Boolean = { false }): Int = locked { data, backups ->
        recoverLocked(data, backups)
        checkBackup(files.size <= MAX_DIRECTORY_ENTRIES) { "所选文件和目录过多。" }
        restoreTransaction(data, "", backups, cancelled, merge = true) { incoming ->
            val batch = ImportBatch()
            var count = 0
            for (file in files) {
                checkCancelled(cancelled)
                val source = file.toPath().toAbsolutePath().normalize()
                val attrs = safeAttributes(source)
                if (attrs.isDirectory) {
                    val trees = if (source.fileName?.toString() in TREES) listOf(source)
                        else TREES.map(source::resolve).filter(::exists)
                    for (tree in trees) {
                        count += stageDirectory(tree, incoming, batch, cancelled)
                    }
                } else if (file.extension.equals("zip", ignoreCase = true) || hasZipHeader(source)) {
                    checkBackup(attrs.size() in 22..(MAX_BYTES - batch.archiveBytes)) { "所选 ZIP 总大小超过 16 GiB 或不完整。" }
                    batch.archiveBytes += attrs.size()
                    // ZipFile reopens its argument. Validate and inflate the same immutable copy.
                    val staged = backups.resolve(".backup-${UUID.randomUUID()}.tmp")
                    try {
                        copyFile(source, attrs, staged, cancelled)
                        count += processArchive(staged, incoming, cancelled, wrapped = true, batch = batch)
                    } finally {
                        Files.deleteIfExists(staged)
                    }
                }
            }
            checkBackup(count > 0) { "所选内容中没有 Players 或 Worlds 存档文件。" }
            count
        }.getInt("files")
    }

    /** Resolve the whole selection before contacting Steam. Only a single source may supply a save family. */
    private fun cloudDestinations(files: JSONArray): List<String> {
        checkBackup(files.length() in 1..MAX_DIRECTORY_ENTRIES) { "请选择有效数量的云存档。" }
        val names = Names()
        val sources = mutableMapOf<String, Pair<Int, String>>()
        val primaries = mutableSetOf<String>()
        val destinations = List(files.length()) { index ->
            val entry = files.getJSONObject(index)
            val appId = entry.getInt("appId")
            val source = entry.getString("filename").replace('\\', '/')
            val leaf = source.substringAfterLast('/')
            val ext = leaf.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val kind = SaveKind.values().firstOrNull { ext == it.primary || ext == it.companion }
            checkBackup((appId == 105600 || appId == 1281930) && kind != null &&
                leaf.substringBeforeLast('.').isNotBlank()) { "无效的云存档：$leaf" }
            val folder = requireNotNull(kind).folder
            val family = Normalizer.normalize("$folder/${leaf.substringBeforeLast('.')}", Normalizer.Form.NFC)
                .lowercase(Locale.ROOT)
            val origin = appId to source.substringBeforeLast('.')
            val previous = sources.putIfAbsent(family, origin)
            checkBackup(previous == null || previous == origin) { "云存档同名，请只选择一个来源：$leaf" }
            if (ext == kind.primary) primaries.add(family)
            names.add("$folder/$leaf")
        }
        checkBackup(primaries.size == sources.size) { "请同时选择云存档主文件和对应的模组存档。" }
        return destinations
    }

    fun importCloud(
        files: JSONArray,
        cacheDir: File,
        cancelled: () -> Boolean,
        download: (Int, JSONObject, File) -> Unit,
    ): JSONObject {
        val paths = cloudDestinations(files)
        val staging = Files.createTempDirectory(cacheDir.canonicalFile.toPath(), "steam-cloud-")
        try {
            // No network waits under the cross-process save lock. Use private, per-request filenames.
            val downloads = paths.indices.map { index ->
                checkCancelled(cancelled)
                val output = staging.resolve(index.toString())
                val entry = files.getJSONObject(index)
                download(index, entry, output.toFile())
                checkCancelled(cancelled)
                verifyCloudFile(output, entry, cancelled)
                output
            }
            return locked { data, backups ->
                recoverLocked(data, backups)
                var backup: Path? = null
                var backedUp = 0
                val selected = paths.mapTo(hashSetOf()) { it.lowercase(Locale.ROOT) }
                restoreTransaction(data, "", null, cancelled, merge = true) { incoming ->
                    val originals = incoming.resolve("cloud-originals")
                    var total = 0L
                    for ((index, relative) in paths.withIndex()) {
                        checkCancelled(cancelled)
                        val source = downloads[index]
                        val attrs = regular(source)
                        total += attrs.size()
                        checkBackup(total <= MAX_BYTES) { "导入存档的总大小超过 16 GiB。" }
                        copyFile(source, attrs, incoming.resolve(relative), cancelled)
                        val live = data.resolve(relative)
                        if (!exists(live.parent)) continue
                        directory(live.parent)
                        val kind = SaveKind.values().first { it.folder == relative.substringBefore('/') }
                        if (relative.endsWith(".${kind.primary}", ignoreCase = true)) {
                            val sidecar = relative.substringBeforeLast('.') + "." + kind.companion
                            checkBackup(sidecar.lowercase(Locale.ROOT) in selected || !exists(data.resolve(sidecar))) {
                                "本地存在同名模组存档，请同时选择配套文件：$sidecar"
                            }
                        }
                        if (exists(live)) {
                            val copy = originals.resolve(relative)
                            Files.createDirectories(copy.parent)
                            copyFile(live, regular(live), copy, cancelled)
                            backedUp++
                        }
                    }
                    if (backedUp > 0) {
                        val parent = data.resolve("CloudBackups")
                        if (!exists(parent)) Files.createDirectory(parent)
                        directory(parent)
                        syncDirectory(data)
                        syncTreeDirectories(originals)
                        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(java.util.Date())
                        val target = parent.resolve("$stamp-${UUID.randomUUID()}")
                        move(originals, target)
                        backup = target
                    }
                    paths.size
                }
                JSONObject().put("imported", paths.size).put("backedUp", backedUp)
                    .put("backupDir", backup?.toString().orEmpty()).put("errors", JSONArray())
            }
        } finally {
            removeTree(staging)
        }
    }

    private fun verifyCloudFile(path: Path, entry: JSONObject, cancelled: () -> Boolean) {
        val size = regular(path).size()
        val listed = entry.optLong("fileSize")
        val sha = entry.optString("sha")
        checkBackup(size in 1..(256L shl 20) && (listed == size || (listed <= 0 && sha.isNotBlank()))) {
            "云存档大小不匹配，请刷新列表后重试。"
        }
        if (sha.isBlank()) return
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkCancelled(cancelled)
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        checkBackup(actual.equals(sha, ignoreCase = true)) { "云存档校验失败，请刷新列表后重试。" }
    }

    private class ImportBatch {
        val names = Names()
        var bytes = 0L
        var archiveBytes = 0L
        var archiveEntries = 0
    }

    private fun hasZipHeader(path: Path): Boolean = Files.newInputStream(path, READ, NOFOLLOW_LINKS).buffered().use {
        it.read() == 0x50 && it.read() == 0x4b && it.read() == 3 && it.read() == 4
    }

    private fun stageDirectory(tree: Path, incoming: Path, batch: ImportBatch, cancelled: () -> Boolean): Int {
        checkBackup(!incoming.startsWith(tree) && !tree.startsWith(incoming)) { "所选目录与导入工作目录重叠。" }
        var files = 0
        walk(tree, tree.fileName.toString(), 1, cancelled) { source, relative, attrs ->
            val target = incoming.resolve(batch.names.add(relative + if (attrs.isDirectory) "/" else "", allowExisting = attrs.isDirectory))
            if (attrs.isDirectory) {
                directory(Files.createDirectories(target))
            } else {
                checkBackup(attrs.size() <= MAX_BYTES - batch.bytes) { "导入存档的总大小超过 16 GiB。" }
                copyFile(source, attrs, target, cancelled)
                Files.setLastModifiedTime(target, attrs.lastModifiedTime())
                batch.bytes += attrs.size()
                files++
            }
        }
        return files
    }

    /** Merge just Players/Worlds, including wrapped trees, into the current game. No filename contract. */
    fun importCurrent(input: InputStream, cancelled: () -> Boolean = { false }): Int = locked { data, backups ->
        recoverLocked(data, backups)
        val staged = backups.resolve(".backup-${UUID.randomUUID()}.tmp")
        try {
            Files.newOutputStream(staged, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use {
                copy(input, it, MAX_BYTES, cancelled, CRC32())
            }
            restoreLocked(data, staged, "", backups, cancelled, merge = true).getInt("files")
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    /** Validates every entry and its CRC before atomically publishing a private copy. */
    fun importArchive(source: File, cancelled: () -> Boolean = { false }): JSONObject = locked { data, backups ->
        recoverLocked(data, backups)
        checkCancelled(cancelled)
        checkBackup(archives(backups).size < MAX_BACKUPS) { "存档备份数量已达上限，请先将部分备份移到其他目录。" }
        val requested = source.absoluteFile.toPath().normalize()
        val input = requested.parent?.toFile()?.canonicalFile?.toPath()?.resolve(requested.fileName) ?: requested
        val before = regular(input)
        checkBackup(before.size() in 22..MAX_BYTES) { "备份文件超过 16 GiB 或不完整。" }
        Files.newInputStream(input, READ, NOFOLLOW_LINKS).use { stream ->
            importLocked(backups, stream, cancelled, slotArchive = false) { copied ->
                val after = regular(input)
                checkBackup(copied == before.size() && copied == after.size() &&
                    before.lastModifiedTime() == after.lastModifiedTime() && before.fileKey() == after.fileKey()) {
                    "导入时备份文件发生变化，请重试。"
                }
            }
        }
    }

    private fun importLocked(
        backups: Path, input: InputStream, cancelled: () -> Boolean, slotArchive: Boolean,
        verifySource: (Long) -> Unit = {}
    ): JSONObject {
        val id = UUID.randomUUID().toString()
        val staged = backups.resolve(".backup-$id.tmp")
        val published = backups.resolve(if (slotArchive) "slot-$id.zip" else "$id.zip")
        try {
            FileChannel.open(staged, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { output ->
                val size = copy(input, Channels.newOutputStream(output), MAX_BYTES, cancelled, CRC32())
                verifySource(size)
                output.force(true)
            }
            processArchive(staged, null, cancelled)
            checkCancelled(cancelled)
            move(staged, published)
            return metadata(published, id)
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    /** Fully validates the private archive. Callers must copy it, never move or modify it. */
    fun archive(id: String): File = locked { data, backups ->
        recoverLocked(data, backups)
        checkBackup(ID.matches(id)) { "存档备份编号无效。" }
        val file = backups.resolve("$id.zip")
        processArchive(file, null, { false })
        file.toFile()
    }

    fun delete(id: String) = locked { data, backups ->
        recoverLocked(data, backups)
        checkBackup(ID.matches(id)) { "存档备份编号无效。" }
        val archive = backups.resolve("$id.zip")
        regular(archive)
        Files.delete(archive)
        syncDirectory(backups)
    }

    /** Returns {id, restored:true, backup:<pre-restore backup entry or null>}. */
    fun restore(id: String, cancelled: () -> Boolean = { false }): JSONObject = locked { data, backups ->
        recoverLocked(data, backups)
        checkBackup(ID.matches(id)) { "存档备份编号无效。" }
        restoreLocked(data, backups.resolve("$id.zip"), id, backups, cancelled)
    }

    private fun restoreLocked(
        data: Path, archive: Path, id: String, safetyRoot: Path?, cancelled: () -> Boolean, merge: Boolean = false
    ): JSONObject {
        checkCancelled(cancelled)
        regular(archive)
        return restoreTransaction(data, id, safetyRoot, cancelled, merge) { incoming ->
            processArchive(archive, incoming, cancelled, wrapped = merge)
        }
    }

    private fun restoreTransaction(
        data: Path, id: String, safetyRoot: Path?, cancelled: () -> Boolean, merge: Boolean,
        stage: (Path) -> Int
    ): JSONObject {
        checkCancelled(cancelled)
        val transaction = data.resolve(TRANSACTION)
        Files.createDirectory(transaction)
        syncDirectory(data)
        try {
            val incoming = Files.createDirectory(transaction.resolve("incoming"))
            val previous = Files.createDirectory(transaction.resolve("previous"))
            TREES.forEach { Files.createDirectory(incoming.resolve(it)) }
            val files = stage(incoming)
            // Steam Cloud validates and backs up its selection separately before merging.
            val needsBackup = if (merge) {
                retainOtherSaves(data, incoming, cancelled, allowOmittedCompanion = safetyRoot != null)
            } else safetyRoot != null && savesExist(data, cancelled)
            syncTreeDirectories(incoming)
            val safetyBackup = if (needsBackup && safetyRoot != null) {
                createLocked(data, safetyRoot, cancelled)
            } else null
            val journal = JSONObject().put("version", 1)
            TREES.forEach { name ->
                val live = data.resolve(name)
                if (exists(live)) directory(live)
                journal.put(name, exists(live))
            }
            writeMarker(transaction, "journal", journal.toString())
            checkCancelled(cancelled)
            for (name in TREES) {
                val live = data.resolve(name)
                if (journal.getBoolean(name)) move(live, previous.resolve(name))
                checkCancelled(cancelled)
                move(incoming.resolve(name), live)
                checkCancelled(cancelled)
            }
            // Once committed is durable, recovery keeps the entire new pair. Cancellation
            // after this point cannot undo a successful restore.
            writeMarker(transaction, "committed", "1")
            cleanupTransaction(transaction)
            return JSONObject().put("id", id).put("restored", true).put("files", files).put("backup", safetyBackup ?: JSONObject.NULL)
        } catch (failure: Throwable) {
            try {
                recoverTransaction(data)
            } catch (recoveryFailure: Throwable) {
                failure.addSuppressed(recoveryFailure)
            }
            throw failure
        }
    }

    /** Keep the trailing Workshop ID recognizable and reserve the entire save family under the save lock. */
    fun importWorkshopWorld(title: String, id: String, world: File, sidecar: File?) = withSaveAccess { data ->
        val worlds = data.resolve("Worlds")
        if (!exists(worlds)) {
            Files.createDirectory(worlds)
            syncDirectory(data)
        }
        directory(worlds)
        fun key(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        val occupied = hashSetOf<String>()
        Files.newDirectoryStream(worlds).use { entries ->
            for (entry in entries) {
                val name = entry.fileName.toString()
                val suffix = SaveKind.WORLD.suffix(name) ?: continue
                occupied.add(key(name.dropLast(suffix.length)))
            }
        }
        val stem = generateSequence(1) { it + 1 }.map { copy ->
            val suffix = if (copy == 1) " [$id]" else " ($copy) [$id]"
            // Leave room for the longest backup extension on byte-limited storage.
            var prefix = title
            while ((prefix + suffix + ".twld.bak2").toByteArray().size > 255) {
                prefix = prefix.substring(0, prefix.offsetByCodePoints(prefix.length, -1))
            }
            prefix + suffix
        }.first { key(it) !in occupied }

        // Stage only the new files. The existing individual-save journal undoes any
        // published files until the transaction directory is renamed to completed.
        val recovery = LegacySaveRecovery(data.toFile())
        val transaction = Files.createDirectory(recovery.transaction)
        try {
            syncDirectory(data)
            val sources = listOfNotNull(sidecar, world)
            val targets = sources.mapIndexed { index, file ->
                val source = file.absoluteFile.parentFile!!.canonicalFile.toPath().resolve(file.name)
                val attrs = regular(source)
                checkBackup(attrs.size() > 0) { "工坊世界文件为空。" }
                copyFile(source, attrs, transaction.resolve(index.toString()), { false })
                val extension = if (file == world) ".wld" else ".twld"
                worlds.resolve(stem + extension)
            }
            writeMarker(transaction, "plan", recovery.importPlan(targets))
            // Publish the playable .wld last, after its optional companion is in place.
            targets.forEachIndexed { index, target -> move(transaction.resolve(index.toString()), target) }
            move(transaction, recovery.completed)
        } finally {
            recovery.recover()
        }
    }

    /** Share the undo/recovery boundary with individual save imports and removals. */
    fun <T> withSaveAccess(action: (Path) -> T): T = locked { data, backups ->
        recoverLocked(data, backups)
        action(data)
    }

    fun recover() {
        locked { data, backups -> recoverLocked(data, backups) }
    }

    fun <T> withSlots(action: SlotStorage.() -> T): T = locked { data, backups ->
        recoverLocked(data, backups)
        SlotStorage(data, backups).action()
    }

    /** Used only inside withSlots, while the instance's cross-process lock is held. */
    inner class SlotStorage(private val data: Path, private val backups: Path) {
        private val index = backups.resolve("slots.json")
        private val temporary = backups.resolve("slots.json.tmp")

        private val legacy = data.resolve(".game-save-slots")
        val legacyKey: String get() = data.parent.fileName.toString().takeIf { ID.matches(it) } ?: "default"

        fun readIndex(): JSONObject? = if (exists(index)) JSONObject(readMarker(index, MAX_INDEX_BYTES)) else null

        fun legacyIndex(): JSONObject? {
            if (backups == legacy || !exists(legacy)) return null
            directory(legacy)
            val oldIndex = legacy.resolve("slots.json")
            return if (exists(oldIndex)) JSONObject(readMarker(oldIndex, MAX_INDEX_BYTES)) else null
        }

        private fun folder(slot: String): Path {
            checkBackup(slot in SLOT_NAMES) { "存档槽名称无效。" }
            val path = backups.resolve(slot)
            if (!exists(path)) Files.createDirectory(path)
            directory(path)
            return path
        }

        private fun filename(id: String): String {
            checkBackup(ID.matches(id)) { "存档槽编号无效。" }
            return "slot-$id.zip"
        }

        fun migrateEntry(slot: String, id: String, sameRoot: Boolean) {
            val source = (if (sameRoot) backups else legacy).resolve(filename(id))
            regular(source)
            val dest = folder(slot)
            val staged = dest.resolve(".backup-${UUID.randomUUID()}.tmp")
            val target = dest.resolve(filename(id))
            // An uncommitted migration may have left a complete, immutable generation.
            if (exists(target)) { processArchive(target, null, { false }); return }
            try {
                Files.newInputStream(source, READ, NOFOLLOW_LINKS).use { input ->
                    FileChannel.open(staged, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { out ->
                        copy(input, Channels.newOutputStream(out), MAX_BYTES, { false }, CRC32())
                        out.force(true)
                    }
                }
                processArchive(staged, null, { false })
                move(staged, target)
            } finally {
                Files.deleteIfExists(staged)
            }
        }

        fun hasSaves(): Boolean = savesExist(data)
        fun create(slot: String): JSONObject = createLocked(data, folder(slot), { false }, slotArchive = true)
        fun importStream(slot: String, input: InputStream): JSONObject = importLocked(folder(slot), input, { false }, slotArchive = true)

        fun restore(slot: String, id: String) {
            restoreLocked(data, folder(slot).resolve(filename(id)), id, null, { false })
        }

        // The atomic index switch commits slot contents and the rotation cursor together.
        // ZIPs are immutable. Either side of an interrupted switch can safely be collected.
        fun commit(indexState: JSONObject) {
            val content = indexState.toString()
            checkBackup(content.toByteArray(Charsets.UTF_8).size <= MAX_INDEX_BYTES) { "存档槽索引超过大小限制。" }
            writeSynced(temporary, content)
            Files.move(temporary, index, ATOMIC_MOVE, REPLACE_EXISTING)
        }

        fun discardIncompleteIndex() {
            if (exists(temporary)) {
                regular(temporary)
                Files.delete(temporary)
            }
        }

        fun collect(referenced: Map<String, String>) {
            val folders = SLOT_NAMES.associateWith(::folder)
            referenced.forEach { (slot, id) -> regular(folders.getValue(slot).resolve(filename(id))) }
            // Make the observed index durable before retiring any previous generation.
            syncDirectory(backups)
            discardIncompleteIndex()
            folders.forEach { (slot, dir) ->
                val retained = referenced[slot]?.let(::filename)
                var scanned = 0
                Files.newDirectoryStream(dir).use { files ->
                    for (file in files) {
                        checkBackup(++scanned <= MAX_DIRECTORY_ENTRIES) { "存档槽目录内容过多。" }
                        val name = file.fileName.toString()
                        if (name != retained && (SLOT_ARCHIVE.matches(name) || STAGING.matches(name))) {
                            regular(file)
                            Files.delete(file)
                        }
                    }
                }
            }
        }
    }

    private fun <T> locked(action: (Path, Path) -> T): T {
        try {
            return synchronized(MONITOR) {
                val data = root(userData)
                val backups = root(backupRoot)
                checkBackup(TREES.none { backups.startsWith(data.resolve(it)) } &&
                    !backups.startsWith(data.resolve(TRANSACTION))) { "备份目录不能放在存档或恢复工作目录内。" }
                val lock = data.resolve(".save-backup.lock")
                if (exists(lock)) regular(lock)
                FileChannel.open(lock, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
                    channel.lock().use {
                        // A single public slot index is shared even by different game instances.
                        val sharedLock = backups.resolve(".backup-root.lock")
                        if (exists(sharedLock)) regular(sharedLock)
                        FileChannel.open(sharedLock, CREATE, WRITE, NOFOLLOW_LINKS).use { shared ->
                            shared.lock().use { action(data, backups) }
                        }
                    }
                }
            }
        } catch (failure: CancellationException) {
            if (failure.message == "存档操作已取消。") throw failure
            throw CancellationException("存档操作已取消。").also { it.initCause(failure) }
        } catch (failure: SaveBackupException) {
            throw failure
        } catch (failure: Exception) {
            throw SaveBackupException("存档操作失败，请检查备份文件、存储空间和文件访问权限。", failure)
        }
    }

    private fun root(file: File): Path {
        val requested = file.absoluteFile.toPath().normalize()
        // Canonicalize trusted ancestors (Android's /data/user/0 may itself be an alias),
        // but never accept a link as the configured directory or inside either root.
        val path = requested.parent?.toFile()?.canonicalFile?.toPath()?.resolve(requested.fileName) ?: requested
        if (exists(path)) directory(path)
        if (!exists(path)) Files.createDirectories(path)
        directory(path)
        return path
    }

    private fun recoverLocked(data: Path, backups: Path) {
        recoverTransaction(data)
        LegacySaveRecovery(data.toFile()).recover()
        var scanned = 0
        Files.newDirectoryStream(backups).use { entries ->
            for (entry in entries) {
                checkBackup(++scanned <= MAX_DIRECTORY_ENTRIES) { "备份目录中的文件过多，请整理后重试。" }
                if (STAGING.matches(entry.fileName.toString())) {
                    regular(entry)
                    Files.delete(entry)
                    syncDirectory(backups)
                }
            }
        }
    }

    private fun recoverTransaction(data: Path) {
        val transaction = data.resolve(TRANSACTION)
        if (!exists(transaction)) return
        directory(transaction)
        val journalPath = transaction.resolve("journal")
        val committed = transaction.resolve("committed")
        if (exists(committed)) {
            checkBackup(readMarker(committed) == "1") { "存档恢复完成记录已损坏，请保留恢复工作目录。" }
        } else if (exists(journalPath)) {
            val journal = JSONObject(readMarker(journalPath))
            checkBackup(journal.length() == 3 && journal.getInt("version") == 1) { "存档恢复记录已损坏，请保留恢复工作目录。" }
            // Validate the whole journal before modifying either tree.
            TREES.forEach { checkBackup(journal.get(it) is Boolean) { "存档恢复记录已损坏，请保留恢复工作目录。" } }
            val previous = transaction.resolve("previous")
            directory(previous)
            for (name in TREES) {
                val old = previous.resolve(name)
                val live = data.resolve(name)
                if (exists(old)) {
                    checkBackup(journal.getBoolean(name)) { "存档恢复记录与原存档不一致，请保留恢复工作目录。" }
                    directory(old)
                    removeTree(live)
                    move(old, live)
                } else if (!journal.getBoolean(name)) {
                    removeTree(live)
                    syncDirectory(data)
                } else {
                    // Either its first rename never happened, or a previous recovery
                    // already put this original tree back. Both are safe to repeat.
                    directory(live)
                }
            }
        }
        cleanupTransaction(transaction)
    }

    private fun cleanupTransaction(transaction: Path) {
        removeTree(transaction.resolve("incoming"))
        val previous = transaction.resolve("previous")
        if (exists(previous)) {
            directory(previous)
            TREES.forEach { removeTree(previous.resolve(it)) }
            syncDirectory(previous)
        }
        // Keep committed until the undo journal is durably removed. Otherwise a death
        // during cleanup could interpret an already committed transaction as an undo.
        Files.deleteIfExists(transaction.resolve("journal"))
        syncDirectory(transaction)
        removeTree(previous)
        Files.deleteIfExists(transaction.resolve("committed"))
        Files.deleteIfExists(transaction.resolve("journal.tmp"))
        Files.deleteIfExists(transaction.resolve("committed.tmp"))
        syncDirectory(transaction)
        Files.delete(transaction)
        syncDirectory(transaction.parent)
    }

    private fun createLocked(data: Path, backups: Path, cancelled: () -> Boolean, slotArchive: Boolean = false): JSONObject {
        checkCancelled(cancelled)
        if (!slotArchive) {
            checkBackup(archives(backups).size < MAX_BACKUPS) { "存档备份数量已达上限，请先将部分备份移到其他目录。" }
        }
        val id = UUID.randomUUID().toString()
        val staged = backups.resolve(".backup-$id.tmp")
        val published = backups.resolve(if (slotArchive) "slot-$id.zip" else "$id.zip")
        try {
            writeArchive(data, staged, cancelled)
            move(staged, published)
            return metadata(published, id)
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    private fun writeArchive(data: Path, staged: Path, cancelled: () -> Boolean) {
        var files = 0
        var bytes = 0L
        val names = Names()
        FileChannel.open(staged, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
            val bounded = ArchiveOutput(Channels.newOutputStream(channel))
            ZipOutputStream(bounded).use { zip ->
                for (name in TREES) {
                    val tree = data.resolve(name)
                    if (!exists(tree)) continue
                    walk(tree, name, 1, cancelled) { path, relative, attributes ->
                        val entryName = relative + if (attributes.isDirectory) "/" else ""
                        names.add(entryName)
                        val entry = ZipEntry(entryName)
                        entry.time = attributes.lastModifiedTime().toMillis()
                        zip.putNextEntry(entry)
                        if (!attributes.isDirectory) {
                            checkBackup(attributes.size() <= MAX_BYTES - bytes) { "存档总大小超过 16 GiB。" }
                            val crc = CRC32()
                            val copied = Files.newInputStream(path, READ, NOFOLLOW_LINKS).use {
                                copy(it, zip, MAX_BYTES - bytes, cancelled, crc)
                            }
                            val after = regular(path)
                            checkBackup(copied == attributes.size() && copied == after.size() &&
                                attributes.lastModifiedTime() == after.lastModifiedTime() &&
                                attributes.fileKey() == after.fileKey()) { "备份时存档发生变化，请关闭游戏后重试。" }
                            bytes += copied
                            files++
                        }
                        zip.closeEntry()
                    }
                }
                checkBackup(files > 0) { "没有可备份的存档文件。" }
                checkCancelled(cancelled)
                zip.finish()
                zip.flush()
                channel.force(true)
            }
        }
        // Validate our own output with the same metadata limits used by restore.
        inspectDirectory(staged, cancelled)
        checkCancelled(cancelled)
    }

    private fun savesExist(data: Path, cancelled: () -> Boolean = { false }): Boolean {
        var found = false
        val names = Names()
        for (name in TREES) {
            val tree = data.resolve(name)
            if (!exists(tree)) continue
            walk(tree, name, 1, cancelled) { _, relative, attributes ->
                names.add(relative + if (attributes.isDirectory) "/" else "")
                if (attributes.isRegularFile) found = true
            }
        }
        return found
    }

    private fun walk(
        path: Path,
        relative: String,
        depth: Int,
        cancelled: () -> Boolean,
        visit: (Path, String, BasicFileAttributes) -> Unit
    ) {
        checkCancelled(cancelled)
        checkBackup(depth <= MAX_DEPTH) { "存档目录层级超过限制。" }
        val attributes = safeAttributes(path)
        if (depth == 1) checkBackup(attributes.isDirectory) { "Players 和 Worlds 必须是目录。" }
        visit(path, relative, attributes)
        if (attributes.isDirectory) {
            Files.newDirectoryStream(path).use { entries ->
                for (entry in entries) walk(entry, "$relative/${entry.fileName}", depth + 1, cancelled, visit)
            }
        }
    }

    /** Keep each primary and its companion together, including independent .bak and .bak2 pairs. */
    private class ImportedSaves {
        private val primaries = HashSet<String>()
        private val companions = HashSet<String>()

        // Use the same portable spelling rules as Names. Keep the directory and backup suffix.
        private fun family(path: String): Pair<String, Boolean>? {
            val kind = if (path.startsWith("Players/")) SaveKind.PLAYER else SaveKind.WORLD
            val suffix = kind.suffix(path) ?: return null
            val stem = Normalizer.normalize(path.dropLast(suffix.length), Normalizer.Form.NFC).lowercase(Locale.ROOT)
            val primary = suffix.startsWith(".${kind.primary}")
            val generation = suffix.substringAfter('.', "").substringAfter('.', "")
            return "$stem\u0000$generation" to primary
        }

        fun add(path: String) {
            val (key, primary) = family(path) ?: return
            if (primary) primaries.add(key) else companions.add(key)
        }

        fun replaces(path: String): Boolean {
            val (key, primary) = family(path) ?: return false
            if (key in primaries) return true
            checkBackup(!primary || key !in companions) { "请同时导入模组存档对应的主文件：$path" }
            return key in companions
        }
    }

    /** Return whether a live save was displaced. Only staged trees are modified here. */
    private fun retainOtherSaves(
        data: Path, incoming: Path, cancelled: () -> Boolean, allowOmittedCompanion: Boolean
    ): Boolean {
        val names = Names()
        val imported = ImportedSaves()
        var replaced = false
        var total = 0L
        for (name in TREES) {
            walk(incoming.resolve(name), name, 1, cancelled) { _, path, attrs ->
                names.add(path + if (attrs.isDirectory) "/" else "")
                if (attrs.isRegularFile) {
                    imported.add(path)
                    total += attrs.size()
                }
            }
        }
        for (name in TREES) {
            val tree = data.resolve(name)
            if (!exists(tree)) continue
            walk(tree, name, 1, cancelled) { source, path, attrs ->
                // Reject case/Unicode aliases even on filesystems that would silently fold them.
                names.add(path + if (attrs.isDirectory) "/" else "", allowExisting = true)
                val target = incoming.resolve(path)
                if (attrs.isRegularFile && imported.replaces(path)) {
                    // Cloud only backed up exact matches. Never drop an unselected variant there.
                    checkBackup(allowOmittedCompanion || exists(target)) { "请同时选择本地存档对应的配套文件：$path" }
                    replaced = true
                    return@walk
                }
                if (exists(target)) {
                    checkBackup(safeAttributes(target).isDirectory == attrs.isDirectory) { "导入存档与现有文件的目录类型冲突。" }
                } else if (attrs.isDirectory) {
                    Files.createDirectory(target)
                } else {
                    checkBackup(attrs.size() <= MAX_BYTES - total) { "合并后的存档超过 16 GiB。" }
                    copyFile(source, attrs, target, cancelled)
                    total += attrs.size()
                    Files.setLastModifiedTime(target, attrs.lastModifiedTime())
                }
            }
        }
        return replaced
    }

    private fun copyFile(source: Path, attrs: BasicFileAttributes, target: Path, cancelled: () -> Boolean) {
        FileChannel.open(target, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
            val count = Files.newInputStream(source, READ, NOFOLLOW_LINKS).use {
                copy(it, Channels.newOutputStream(channel), attrs.size(), cancelled, CRC32())
            }
            val after = regular(source)
            checkBackup(count == attrs.size() && count == after.size() &&
                attrs.lastModifiedTime() == after.lastModifiedTime() && attrs.fileKey() == after.fileKey()) {
                "复制时源文件发生变化，请重试。"
            }
            channel.force(true)
        }
    }

    private fun zipParts(entry: ZipEntry): List<String> {
        val raw = entry.name.removeSuffix("/")
        val parts = raw.split('/').dropWhile { it == "." }
        checkBackup(!raw.startsWith('/') && '\\' !in raw && ':' !in raw &&
            raw.none { it.code < 32 || it.code == 127 } && parts.size <= MAX_DEPTH &&
            parts.none { it.isEmpty() || it == "." || it == ".." }) { "ZIP 包含不安全的路径。" }
        return parts
    }

    /** Select one save root. A full game export can also contain Mods/foo/Players or macOS metadata. */
    private fun savePrefix(zip: ZipFile, cancelled: () -> Boolean): List<String> {
        var prefix: List<String>? = null
        var ambiguous = false
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            checkCancelled(cancelled)
            val entry = entries.nextElement()
            val parts = zipParts(entry)
            if ("__MACOSX" in parts) continue
            val start = parts.indexOfFirst { it in TREES }
            if (start < 0 || (start == parts.lastIndex && !entry.isDirectory)) continue
            val parent = parts.take(start)
            val best = prefix
            if (best == null || start < best.size) {
                prefix = parent
                ambiguous = false
            } else if (start == best.size && parent != best) {
                ambiguous = true
            }
        }
        checkBackup(prefix != null && !ambiguous) { "ZIP 中没有可识别的存档目录，或存在多个同级游戏存档目录。" }
        return checkNotNull(prefix)
    }

    private fun processArchive(
        archive: Path, destination: Path?, cancelled: () -> Boolean, wrapped: Boolean = false, batch: ImportBatch? = null
    ): Int {
        val expectedEntries = inspectDirectory(archive, cancelled)
        if (batch != null) {
            batch.archiveEntries += expectedEntries
            checkBackup(batch.archiveEntries <= MAX_ENTRIES) { "所选 ZIP 的条目总数超过限制。" }
        }
        val names = Names()
        var seen = 0
        var total = batch?.bytes ?: 0L
        var files = 0
        ZipFile(archive.toFile()).use { zip ->
            val prefix = if (wrapped) savePrefix(zip, cancelled) else null
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                checkCancelled(cancelled)
                val entry = entries.nextElement()
                seen++
                val name = if (prefix != null) {
                    val parts = zipParts(entry)
                    // Do not inflate or reinterpret unrelated content, even if it contains another Players tree.
                    if (parts.size <= prefix.size || parts.subList(0, prefix.size) != prefix ||
                        parts[prefix.size] !in TREES || (parts.lastIndex == prefix.size && !entry.isDirectory)) continue
                    parts.drop(prefix.size).joinToString("/") + if (entry.isDirectory) "/" else ""
                } else entry.name
                val relative = names.add(name)
                batch?.names?.add(name, allowExisting = entry.isDirectory)
                checkBackup(entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED) { "备份使用了不支持的 ZIP 压缩方式。" }
                checkBackup(entry.size in 0..MAX_BYTES && entry.compressedSize in 0..MAX_BYTES) { "备份中的文件大小无效。" }
                val target = destination?.resolve(relative)
                checkBackup(target == null || target.normalize().startsWith(destination)) { "备份包含不安全的文件路径。" }
                if (entry.isDirectory) {
                    checkBackup(entry.size == 0L) { "备份中的目录条目包含文件数据。" }
                    if (target != null) directory(Files.createDirectories(target))
                } else {
                    checkBackup(entry.size <= MAX_BYTES - total) { "备份解压后的总大小超过 16 GiB。" }
                    val crc = CRC32()
                    val copied = zip.getInputStream(entry).use { input ->
                        val limit = minOf(entry.size, MAX_BYTES - total)
                        if (target == null) {
                            copy(input, DISCARD, limit, cancelled, crc)
                        } else {
                            directory(Files.createDirectories(target.parent))
                            FileChannel.open(target, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { output ->
                                val count = copy(input, Channels.newOutputStream(output), limit, cancelled, crc)
                                output.force(true)
                                count
                            }
                        }
                    }
                    checkBackup(copied == entry.size && crc.value == entry.crc) { "存档备份已损坏或不完整。" }
                    total += copied
                    files++
                }
            }
        }
        checkBackup(seen == expectedEntries && files > 0) { "ZIP 中没有 Players 或 Worlds 存档文件，或目录记录不一致。" }
        batch?.bytes = total
        return files
    }

    private fun inspectDirectory(archive: Path, cancelled: () -> Boolean): Int =
        ZipDirectory.inspect(archive.toFile(), regular(archive).size(), MAX_BYTES, MAX_ENTRIES) { checkCancelled(cancelled) }

    private fun archives(backups: Path): List<Path> {
        val result = ArrayList<Path>()
        var scanned = 0
        Files.newDirectoryStream(backups).use { entries ->
            for (entry in entries) {
                checkBackup(++scanned <= MAX_DIRECTORY_ENTRIES) { "备份目录中的文件过多，请整理后重试。" }
                if (!ARCHIVE.matches(entry.fileName.toString())) continue
                checkBackup(regular(entry).size() in 22..MAX_BYTES) { "存档备份文件大小无效或超过 16 GiB。" }
                checkBackup(result.size < MAX_BACKUPS) { "存档备份数量超过限制。" }
                result.add(entry)
            }
        }
        return result
    }

    private fun metadata(path: Path, id: String = path.fileName.toString().removeSuffix(".zip")): JSONObject {
        val attributes = regular(path)
        return JSONObject().put("id", id).put("name", "存档备份 $id")
            .put("created", attributes.lastModifiedTime().toMillis()).put("size", attributes.size())
    }

    private fun writeMarker(transaction: Path, name: String, content: String) {
        val temporary = transaction.resolve("$name.tmp")
        writeSynced(temporary, content)
        move(temporary, transaction.resolve(name))
    }

    private fun writeSynced(temporary: Path, content: String) {
        FileChannel.open(temporary, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
            val buffer = java.nio.ByteBuffer.wrap(content.toByteArray(Charsets.UTF_8))
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
    }

    private fun readMarker(path: Path, maxBytes: Int = MAX_MARKER_BYTES): String {
        checkBackup(regular(path).size() in 1..maxBytes.toLong()) { "存档恢复记录大小无效。" }
        return Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { input ->
            val bytes = ByteArray(maxBytes + 1)
            var size = 0
            while (size < bytes.size) {
                val count = input.read(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            checkBackup(size in 1..maxBytes) { "存档恢复记录大小无效。" }
            String(bytes, 0, size, Charsets.UTF_8)
        }
    }

    private fun move(source: Path, target: Path) {
        checkBackup(!exists(target)) { "存档目标已存在，请恢复未完成的操作后重试。" }
        Files.move(source, target, ATOMIC_MOVE)
        syncDirectory(target.parent)
        if (source.parent != target.parent) syncDirectory(source.parent)
    }

    private fun syncTreeDirectories(path: Path) {
        directory(path)
        Files.newDirectoryStream(path).use { entries ->
            for (entry in entries) if (safeAttributes(entry).isDirectory) syncTreeDirectories(entry)
        }
        syncDirectory(path)
    }

    private fun syncDirectory(path: Path) {
        directory(path)
        flushDirectory(path)
    }

    /** Never follows links, including during rollback/cleanup. Limit damage from corrupt staging. */
    private fun removeTree(path: Path) {
        var remaining = MAX_ENTRIES * 3 + 32
        fun remove(current: Path, depth: Int) {
            if (!exists(current)) return
            checkBackup(--remaining >= 0 && depth <= MAX_DEPTH + 4) { "恢复工作目录超过清理限制，请保留目录并检查。" }
            val attributes = Files.readAttributes(current, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            if (attributes.isDirectory && !attributes.isSymbolicLink &&
                current.toRealPath() == current.toAbsolutePath().normalize()) {
                Files.newDirectoryStream(current).use { entries ->
                    for (entry in entries) remove(entry, depth + 1)
                }
            }
            Files.delete(current)
        }
        remove(path, 0)
    }

    private fun safeAttributes(path: Path): BasicFileAttributes {
        val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        checkBackup(!attributes.isSymbolicLink && (attributes.isRegularFile || attributes.isDirectory) &&
            path.toRealPath() == path.toAbsolutePath().normalize()) { "存档存储中包含链接或特殊文件。" }
        return attributes
    }

    private fun regular(path: Path): BasicFileAttributes = safeAttributes(path).also {
        checkBackup(it.isRegularFile) { "存档备份文件不存在或不是普通文件。" }
    }

    private fun directory(path: Path) {
        checkBackup(safeAttributes(path).isDirectory) { "存档存储目录不存在或无效。" }
    }

    private fun exists(path: Path): Boolean = Files.exists(path, NOFOLLOW_LINKS)

    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException("存档操作已取消。")
    }

    private fun copy(input: InputStream, output: OutputStream, limit: Long, cancelled: () -> Boolean, crc: CRC32): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkCancelled(cancelled)
            val count = input.read(buffer)
            if (count < 0) return total
            checkBackup(count.toLong() <= limit - total) { "存档备份中的数据超过大小限制。" }
            output.write(buffer, 0, count)
            crc.update(buffer, 0, count)
            total += count
        }
    }

    private class ArchiveOutput(output: OutputStream) : FilterOutputStream(output) {
        private var size = 0L
        override fun write(value: Int) {
            checkBackup(size < MAX_BYTES) { "备份文件超过 16 GiB。" }
            out.write(value)
            size++
        }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            checkBackup(length.toLong() <= MAX_BYTES - size) { "备份文件超过 16 GiB。" }
            out.write(bytes, offset, length)
            size += length
        }
    }

    /** Also rejects case/Unicode aliases and file-vs-directory collisions on portable storage. */
    private class Names {
        private val explicit = HashSet<String>()
        private val types = HashMap<String, Boolean>()
        private val spellings = HashMap<String, String>()
        private var metadataBytes = 0L
        var count = 0
            private set

        fun add(name: String, allowExisting: Boolean = false): String {
            val nameBytes = name.toByteArray(Charsets.UTF_8).size
            checkBackup(nameBytes <= MAX_PATH_BYTES &&
                name.isNotEmpty() && !name.startsWith('/') && '\\' !in name && ':' !in name &&
                name.none { it.code < 32 || it.code == 127 || it in "<>\"|?*" }) { "存档路径不安全或数量、长度超过限制。" }
            val isDirectory = name.endsWith('/')
            val relative = if (isDirectory) name.dropLast(1) else name
            val parts = relative.split('/')
            checkBackup(parts.size in 1..MAX_DEPTH && parts.first() in TREES &&
                (parts.size > 1 || isDirectory) && parts.all {
                    it.isNotEmpty() && it != "." && it != ".." && !it.endsWith('.') && !it.endsWith(' ') &&
                        it.toByteArray(Charsets.UTF_8).size <= 255 &&
                        it.substringBefore('.').uppercase(Locale.ROOT) !in RESERVED_NAMES
                }) { "存档路径不安全。" }
            var original = ""
            for ((index, part) in parts.withIndex()) {
                original = if (original.isEmpty()) part else "$original/$part"
                val key = Normalizer.normalize(original, Normalizer.Form.NFC).lowercase(Locale.ROOT)
                val directory = index < parts.lastIndex || isDirectory
                val oldSpelling = spellings.putIfAbsent(key, original)
                checkBackup(oldSpelling == null || oldSpelling == original) { "存档包含大小写或文字规范化后重名的路径。" }
                val oldType = types.putIfAbsent(key, directory)
                checkBackup(types.size <= MAX_ENTRIES) { "存档文件和目录数量超过限制。" }
                checkBackup(oldType == null || oldType == directory) { "存档备份中的文件与目录路径冲突。" }
                if (index == parts.lastIndex) {
                    if (explicit.add(key)) {
                        metadataBytes += 128 + nameBytes
                        checkBackup(++count <= MAX_ENTRIES && metadataBytes <= MAX_METADATA) { "存档路径数量或长度超过限制。" }
                    } else checkBackup(allowExisting) { "存档备份中存在重复路径。" }
                }
            }
            return relative
        }
    }

    private companion object {
        val MONITOR = Any()
        val DISCARD = object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
        }
        val TREES = listOf("Players", "Worlds")
        const val TRANSACTION = ".save-backup-restore"
        const val MAX_BYTES = 16L * 1024 * 1024 * 1024
        const val MAX_METADATA = 32L * 1024 * 1024
        const val MAX_ENTRIES = 100_000
        const val MAX_BACKUPS = 10_000
        const val MAX_DIRECTORY_ENTRIES = 20_000
        const val MAX_PATH_BYTES = 1024
        const val MAX_DEPTH = 64
        const val MAX_MARKER_BYTES = 1024
        val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        const val MAX_INDEX_BYTES = 32 * 1024
        val SLOT_NAMES = listOf("auto1", "auto2", "manual1", "manual2")
        val SLOT_ARCHIVE = Regex("slot-${ID.pattern}\\.zip")
        val ARCHIVE = Regex("${ID.pattern}\\.zip")
        val STAGING = Regex("\\.backup-${ID.pattern}\\.tmp")
        val RESERVED_NAMES = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }

    }
}

internal fun syncAndroidDirectory(path: Path) {
    val descriptor = Os.open(path.toString(), OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
    try {
        Os.fsync(descriptor)
    } catch (failure: ErrnoException) {
        // Some shared Android volumes cannot fsync directories.
        if (failure.errno !in setOf(OsConstants.EINVAL, OsConstants.EOPNOTSUPP, OsConstants.ENOSYS)) throw failure
    } finally {
        Os.close(descriptor)
    }
}

private class SaveBackupException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

internal fun checkBackup(condition: Boolean, message: () -> String) {
    if (!condition) throw SaveBackupException(message())
}
