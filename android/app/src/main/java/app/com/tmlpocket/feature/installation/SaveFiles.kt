package app.com.tmlpocket.feature.installation

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal enum class SaveKind(val folder: String, val primary: String, val companion: String) {
    PLAYER("Players", "plr", "tplr"), WORLD("Worlds", "wld", "twld");

    fun suffix(name: String): String? = listOf(primary, companion).flatMap { ext ->
        listOf(".$ext", ".$ext.bak", ".$ext.bak2")
    }.firstOrNull { name.endsWith(it, ignoreCase = true) }

    companion object {
        fun forFile(name: String): SaveKind? = when {
            isMap(name) -> PLAYER
            else -> values().firstOrNull { it.suffix(name) != null }
        }

        fun isMap(name: String) = listOf(".map", ".tmap", ".map.bak", ".tmap.bak", ".map.bak2", ".tmap.bak2").any { name.endsWith(it, true) }
    }
}

internal data class SaveEntry(val kind: SaveKind, val file: File, val size: Long, val modified: Long, internal val fileKey: String?) {
    val fileName get() = file.name
    val name get() = file.nameWithoutExtension
}

internal data class SaveDocument(val name: String, val size: Long?, val open: () -> InputStream)

/** Called under the backup repository's file lock for mutations and recovery. */
internal class SaveFiles(data: File) {
    private val root = data.absoluteFile.parentFile!!.canonicalFile.toPath().resolve(data.name)
    private val transaction = root.resolve(".individual-save-transaction")
    private val garbage = root.resolve(".individual-save-complete")

    fun list(kind: SaveKind): List<SaveEntry> {
        val directory = root.resolve(kind.folder)
        if (!directoryExists(root) || !directoryExists(directory)) return emptyList()
        return children(directory).mapNotNull { path ->
            val name = path.fileName.toString()
            if (!validName(name) || !name.endsWith(".${kind.primary}", true) || !validName(name.substringBeforeLast('.'))) return@mapNotNull null
            entry(kind, path)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    private fun entry(kind: SaveKind, path: Path): SaveEntry? {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        val attr = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (!hasHeader(path, kind, attr.size())) return null
        return SaveEntry(kind, path.toFile(), attr.size(), attr.lastModifiedTime().toMillis(), attr.fileKey()?.toString())
    }

    private fun hasHeader(path: Path, kind: SaveKind, size: Long): Boolean {
        // A modern .plr encrypts the version and FileMetadata with Terraria's UTF-16LE key.
        if (size < 32 || kind == SaveKind.PLAYER && size % 16 != 0L) return false
        val block = ByteArray(16)
        try {
            DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { it.readFully(block) }
        } catch (_: java.io.EOFException) { return false }
        val header = if (kind == SaveKind.PLAYER) {
            val key = "h3y_gUyZ".toByteArray(Charsets.UTF_16LE)
            Cipher.getInstance("AES/CBC/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
                doFinal(block)
            }
        } else block
        val version = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int
        if (version !in 1..10000) return false
        // Versions predating FileMetadata store only a version followed by format-specific data.
        if (version < 135) return true
        return header.copyOfRange(4, 11).contentEquals("relogic".toByteArray(Charsets.US_ASCII)) &&
            header[11].toInt() == if (kind == SaveKind.PLAYER) 3 else 2
    }

    private fun planImport(kind: SaveKind, docs: List<SaveDocument>): List<Pair<SaveDocument, Path>> {
        val primary = docs.filter { kind.suffix(it.name) == ".${kind.primary}" }
        require(primary.isNotEmpty()) { "请选择主存档 .${kind.primary}，可一并选择配套文件。" }
        val stems = primary.map { it.name.substringBeforeLast('.') }
        require(stems.all(::validName) && stems.map(::key).distinct().size == stems.size) { "存档名称无效或重复。" }
        val directory = root.resolve(kind.folder)
        ensureDirectory(root)
        ensureDirectory(directory)
        val existing = children(directory)
        val owners = stems.associateBy(::key)
        for (path in existing) {
            val name = path.fileName.toString()
            val suffix = kind.suffix(name)
            require(suffix == null || key(name.dropLast(suffix.length)) !in owners) { "目标已有同名存档或配套文件：$name" }
            if (kind == SaveKind.PLAYER && key(name) in owners) {
                require(name == owners[key(name)] && directoryExists(path) && children(path).isEmpty()) { "目标已有同名角色目录：$name" }
            }
        }
        val paths = docs.map { doc ->
            val suffix = kind.suffix(doc.name)
            if (suffix != null) {
                val owner = owners[key(doc.name.dropLast(suffix.length))] ?: error("配套文件缺少同名主存档：${doc.name}")
                directory.resolve(owner + suffix)
            } else {
                require(kind == SaveKind.PLAYER && isMap(doc.name) && stems.size == 1) { "无法确定所选文件的归属：${doc.name}" }
                directory.resolve(stems.single()).resolve(doc.name)
            }
        }
        require(paths.map { key(it.toString()) }.distinct().size == paths.size) { "所选文件名重复。" }
        val parentKeys = paths.map { key(it.parent.toString()) }.toSet()
        check(paths.none { key(it.toString()) in parentKeys }) { "存档文件与地图目录重名。" }
        return docs.zip(paths)
    }

    fun importFiles(kind: SaveKind, docs: List<SaveDocument>, ready: () -> Unit = {}): Int {
        require(docs.all { SaveKind.forFile(it.name) == kind }) { "所选存档类型不匹配。" }
        return importSelection(docs, ready = ready)
    }

    // Plan both folders before staging anything so a bad world cannot leave a partial player import.
    fun importSelection(docs: List<SaveDocument>, cancelled: () -> Boolean = { false }, ready: () -> Unit = {}): Int {
        require(docs.size in 1..1024 && docs.all { validName(it.name) }) { "所选文件名无效。" }
        val groups = docs.groupBy { requireNotNull(SaveKind.forFile(it.name)) { "无法识别存档格式：${it.name}" } }
        val primaries = mutableMapOf<Path, SaveKind>()
        val pairs = groups.flatMap { (kind, group) ->
            planImport(kind, group).onEach { (_, path) ->
                if (path.fileName.toString().endsWith(".${kind.primary}")) primaries[path] = kind
            }
        }.sortedBy { it.second in primaries }
        ready()
        transact(true, pairs.map { it.second }, ready) {
            var budget = 16L shl 30
            for ((index, pair) in pairs.withIndex()) {
                val (doc, target) = pair
                require(doc.size == null || doc.size in 1..budget) { "文件为空或超过可导入大小：${doc.name}" }
                val staged = transaction.resolve(index.toString())
                val count = doc.open().use { input -> FileChannel.open(staged, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
                    val output = Channels.newOutputStream(channel)
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        check(!cancelled()) { "操作已取消" }
                        val n = input.read(buffer)
                        if (n == -1) break
                        require(n > 0 && n <= budget - copied) { "文件读取异常或超过可导入大小。" }
                        output.write(buffer, 0, n)
                        copied += n
                    }
                    channel.force(true)
                    copied
                } }
                require(count > 0 && (doc.size == null || count == doc.size)) { "文件不完整：${doc.name}" }
                primaries[target]?.let { kind ->
                    require(hasHeader(staged, kind, count)) { "无法识别存档格式：${doc.name}" }
                }
                budget -= count
            }
            check(!cancelled()) { "操作已取消" }
        }
        return primaries.size
    }

    fun deleteConfirmed(entries: List<SaveEntry>, ready: () -> Unit = {}) {
        require(entries.isNotEmpty()) { "请选择要删除的存档。" }
        val paths = linkedSetOf<Path>()
        val mapFolders = linkedSetOf<Path>()
        for ((kind, group) in entries.groupBy { it.kind }) {
            val directory = root.resolve(kind.folder)
            require(directoryExists(root) && directoryExists(directory)) { "当前实例已更改。" }
            val files = children(directory)
            for (selected in group) {
                val path = directory.resolve(selected.fileName)
                require(selected.file.toPath() == path && selected == entry(kind, path)) { "存档已更改，请刷新后重新确认。" }
                // Ambiguous case-only stems can exist on private Linux storage. Only exact stems own companions.
                paths.add(path)
                for (file in files) {
                    val name = file.fileName.toString()
                    val suffix = kind.suffix(name) ?: continue
                    if (name.dropLast(suffix.length) == selected.name && suffix != ".${kind.primary}" && Files.isRegularFile(file, NOFOLLOW_LINKS)) paths.add(file)
                }
                if (kind == SaveKind.PLAYER) {
                    val maps = files.firstOrNull { it.fileName.toString() == selected.name }
                    if (maps != null && Files.isDirectory(maps, NOFOLLOW_LINKS)) {
                        mapFolders.add(maps)
                        paths.addAll(children(maps).filter { isMap(it.fileName.toString()) && Files.isRegularFile(it, NOFOLLOW_LINKS) })
                    }
                }
            }
        }
        ready()
        transact(false, paths.toList(), ready) {}
        // Remove empty character directories only. Leave unrecognized files and links in place.
        mapFolders.forEach { maps ->
            if (Files.isDirectory(maps, NOFOLLOW_LINKS)) try { Files.delete(maps) } catch (_: java.nio.file.DirectoryNotEmptyException) { }
        }
    }

    /** The journal is published only after every input has been staged and checked. A transaction
     * directory rename commits the batch. Prior to that rename, recovery undoes completed moves. */
    private fun transact(importing: Boolean, paths: List<Path>, ready: () -> Unit, stage: () -> Unit) {
        check(paths.size <= 100000 && paths.all(::allowedPath)) { "存档路径无效或文件过多。" }
        Files.createDirectory(transaction)
        try {
            stage()
            ready()
            val lines = listOf(if (importing) "import" else "delete") + paths.map { root.relativize(it).toString() }
            val temporary = transaction.resolve("plan.tmp")
            FileChannel.open(temporary, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
                Channels.newOutputStream(channel).write(lines.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8))
                channel.force(true)
            }
            Files.move(temporary, transaction.resolve("plan"), ATOMIC_MOVE)
            for ((index, path) in paths.withIndex()) {
                val staged = transaction.resolve(index.toString())
                require(directoryExists(path.parent.parent)) { "存档目录已更改。" }
                if (importing) {
                    ensureDirectory(path.parent)
                    Files.move(staged, path) // Default move requires an absent target.
                } else {
                    require(directoryExists(path.parent) && Files.isRegularFile(path, NOFOLLOW_LINKS)) { "存档文件已更改。" }
                    Files.move(path, staged)
                }
            }
            Files.move(transaction, garbage, ATOMIC_MOVE)
        } catch (failure: Throwable) {
            try { recover() } catch (undo: Throwable) { failure.addSuppressed(undo) }
            throw failure
        }
        deleteTree(garbage.toFile())
    }

    fun recover() {
        if (directoryExists(garbage)) deleteTree(garbage.toFile())
        if (!directoryExists(transaction)) return
        val plan = transaction.resolve("plan")
        if (Files.exists(plan, NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(plan, NOFOLLOW_LINKS) && Files.size(plan) <= (64L shl 20)) { "存档操作记录已损坏。" }
            val lines = Files.readAllLines(plan, Charsets.UTF_8)
            require(lines.size in 2..100001 && lines.first() in setOf("import", "delete")) { "存档操作记录已损坏。" }
            val importing = lines.first() == "import"
            val paths = lines.drop(1).map { relative -> root.resolve(relative).also { path ->
                require(allowedPath(path) && root.relativize(path).toString() == relative) { "存档恢复路径无效。" }
            } }
            for (index in paths.indices.reversed()) {
                val path = paths[index]
                val staged = transaction.resolve(index.toString())
                require(directoryExists(path.parent.parent)) { "存档目录已更改。" }
                val stagedExists = Files.exists(staged, NOFOLLOW_LINKS)
                if (importing && !stagedExists || !importing && stagedExists) {
                    require(directoryExists(path.parent)) { "存档目录已更改。" }
                    val (from, to) = if (importing) path to staged else staged to path
                    require(Files.isRegularFile(from, NOFOLLOW_LINKS)) { "存档恢复源文件无效。" }
                    Files.move(from, to)
                }
            }
            Files.delete(plan)
        }
        deleteTree(transaction.toFile())
    }

    private fun allowedPath(path: Path): Boolean {
        if (!path.startsWith(root) || path.normalize() != path) return false
        val parts = root.relativize(path).map { it.toString() }
        if (parts.size !in 2..3 || !parts.all(::validName)) return false
        val kind = SaveKind.values().firstOrNull { it.folder == parts.first() } ?: return false
        return if (parts.size == 2) kind.suffix(parts[1]) != null else kind == SaveKind.PLAYER && isMap(parts[2])
    }

    private fun children(path: Path): List<Path> = Files.newDirectoryStream(path).use { it.toList() }
    private fun ensureDirectory(path: Path) { if (!directoryExists(path)) Files.createDirectory(path) }
    private fun directoryExists(path: Path): Boolean {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return false
        require(Files.isDirectory(path, NOFOLLOW_LINKS)) { "存档目录无效或包含链接。" }
        return true
    }
    private fun key(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    private fun validName(name: String) = name.isNotBlank() && !name.startsWith('.') && !name.endsWith('.') && !name.endsWith(' ') &&
        name.toByteArray().size <= 255 && name.none { it.code < 32 || it.code == 127 || it in "/\\:<>\"|?*" }
    private fun isMap(name: String): Boolean = validName(name) && SaveKind.isMap(name)
}
