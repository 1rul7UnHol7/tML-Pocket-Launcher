package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal enum class SaveKind(val folder: String, val primary: String, val companion: String) {
    PLAYER("Players", "plr", "tplr"), WORLD("Worlds", "wld", "twld");

    fun suffix(name: String): String? = listOf(primary, companion).flatMap { ext ->
        listOf(".$ext", ".$ext.bak", ".$ext.bak2")
    }.firstOrNull { name.endsWith(it, ignoreCase = true) }

    companion object {
        fun isMap(name: String) = listOf(".map", ".tmap", ".map.bak", ".tmap.bak", ".map.bak2", ".tmap.bak2").any { name.endsWith(it, true) }
    }
}

/** Undo interrupted Workshop imports and individual-save operations from older launchers. */
internal class LegacySaveRecovery(data: File) {
    private val root = data.absoluteFile.parentFile!!.canonicalFile.toPath().resolve(data.name)
    val transaction = root.resolve(".individual-save-transaction")
    val completed = root.resolve(".individual-save-complete")

    fun importPlan(paths: List<Path>): String {
        require(paths.isNotEmpty() && paths.all(::allowedPath)) { "存档恢复路径无效。" }
        return paths.joinToString("\n", prefix = "import\n") { root.relativize(it).toString() }
    }

    fun recover() {
        if (directoryExists(completed)) deleteTree(completed.toFile())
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
            // Imports reject existing character folders. Roll back only those map
            // folders, including a crash between mkdir and the first file move.
            if (importing) {
                val players = root.resolve(SaveKind.PLAYER.folder)
                for (folder in paths.map { it.parent }.distinct()) {
                    if (folder.parent != players || !Files.isDirectory(folder, NOFOLLOW_LINKS)) continue
                    try {
                        Files.deleteIfExists(folder)
                    } catch (_: DirectoryNotEmptyException) {
                        // Preserve anything outside the journal.
                    }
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

    private fun directoryExists(path: Path): Boolean {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return false
        require(Files.isDirectory(path, NOFOLLOW_LINKS)) { "存档目录无效或包含链接。" }
        return true
    }
    private fun validName(name: String) = name.isNotBlank() && !name.startsWith('.') && !name.endsWith('.') && !name.endsWith(' ') &&
        name.toByteArray().size <= 255 && name.none { it.code < 32 || it.code == 127 || it in "/\\:<>\"|?*" }
    private fun isMap(name: String): Boolean = validName(name) && SaveKind.isMap(name)
}
