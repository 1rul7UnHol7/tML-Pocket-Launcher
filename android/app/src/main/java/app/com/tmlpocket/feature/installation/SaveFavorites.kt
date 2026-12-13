package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import org.json.JSONObject
import org.json.JSONTokener

/** Terraria.IO.FavoritesFile keys local saves by type and filename including extension. */
internal class SaveFavorites(data: File) {
    private val path = data.toPath().resolve("favorites.json")
    private val SaveKind.group get() = if (this == SaveKind.PLAYER) "Player" else "World"

    private fun read(): JSONObject {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return JSONObject()
        try {
            require(Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) <= MAX_BYTES)
            val text = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readBytes() }.decodeToString(throwOnInvalidSequence = true)
            val input = JSONTokener(text.removePrefix("\uFEFF"))
            val root = input.nextValue() as JSONObject
            require(input.nextClean() == '\u0000')
            for (kind in SaveKind.values()) {
                if (!root.has(kind.group)) continue
                val group = root.getJSONObject(kind.group)
                require(group.keys().asSequence().all { group.get(it) is Boolean })
            }
            return root
        } catch (e: Exception) {
            throw IllegalStateException("无法读取游戏收藏，请检查 favorites.json。", e)
        }
    }

    private fun names(root: JSONObject, kind: SaveKind): Set<String> {
        val group = root.optJSONObject(kind.group) ?: return emptySet()
        return group.keys().asSequence().filter { group.getBoolean(it) }.toSet()
    }

    fun list(kind: SaveKind) = names(read(), kind)

    fun checkDeletable(entries: List<SaveEntry>) {
        val root = read()
        check(entries.none { root.optJSONObject(it.kind.group)?.optBoolean(it.fileName) == true }) { PROTECTED }
    }

    // Called under the instance save lock. Re-read to preserve changes made in the game.
    fun update(kind: SaveKind, changes: Map<String, Boolean>, ready: () -> Unit): Set<String> {
        val root = read()
        val group = root.optJSONObject(kind.group) ?: JSONObject().also { root.put(kind.group, it) }
        for ((name, value) in changes) group.put(name, value)
        val bytes = root.toString(2).toByteArray()
        require(bytes.size <= MAX_BYTES) { "收藏文件过大。" }
        val temp = Files.createTempFile(path.parent, ".favorites-", ".tmp")
        try {
            Files.write(temp, bytes, WRITE, NOFOLLOW_LINKS)
            ready()
            Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
        return names(root, kind)
    }

    companion object {
        const val PROTECTED = "请先取消收藏再删除"
        private const val MAX_BYTES = 4 * 1024 * 1024
    }
}
