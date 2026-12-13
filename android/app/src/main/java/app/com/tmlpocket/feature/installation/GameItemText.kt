package app.com.tmlpocket.feature.installation

import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Base64

/** Index the game-generated catalog once. Decode only rows requested by the current panel. */
internal class GameItemText private constructor(
    val culture: String, private val bytes: ByteArray, private val offsets: Map<String, Int>,
) {
    data class Entry(val defense: Int, val name: String, val tip: String)

    operator fun get(item: OfflineItem): Entry? {
        val key = if (item.mod.isEmpty()) "terraria/${item.id}" else "${item.mod}/${item.name}".lowercase()
        val start = offsets[key] ?: return null
        var end = start
        while (end < bytes.size && bytes[end] != 10.toByte()) end++
        val parts = String(bytes, start, end - start, Charsets.UTF_8).trimEnd('\r').split('\t', limit = 3)
        if (parts.size != 3) return null
        val defense = parts[0].toIntOrNull() ?: return null
        fun decode(s: String) = Base64.getDecoder().decode(s).toString(Charsets.UTF_8)
        return try { Entry(defense, decode(parts[1]).take(256), decode(parts[2]).take(4096)) }
        catch (_: IllegalArgumentException) { null }
    }

    companion object {
        fun read(data: File, hash: String?): GameItemText? {
            if (hash == null || hash.length != 64) return null
            val dir = File(data, ".player-previews").toPath()
            val file = dir.resolve("item-text.tsv")
            return try {
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return null
                val size = Files.size(file).takeIf { it in 70L..(16L shl 20) } ?: return null
                val bytes = ByteArray(size.toInt())
                DataInputStream(Files.newInputStream(file, NOFOLLOW_LINKS)).use { it.readFully(bytes) }
                val headerEnd = bytes.indexOf(10.toByte())
                if (headerEnd !in 69..100) return null
                val fields = String(bytes, 0, headerEnd, Charsets.UTF_8).trimEnd('\r').split('\t')
                if (fields.size != 3 || fields[0] != "v1" || fields[1] != hash || fields[2].isBlank()) return null
                val offsets = HashMap<String, Int>()
                var start = headerEnd + 1
                var tab = -1
                for (i in start..bytes.size) {
                    if (i == bytes.size || bytes[i] == 10.toByte()) {
                        if (tab - start in 3..512 && i - tab in 3..32768) {
                            val key = String(bytes, start, tab - start, Charsets.UTF_8)
                            if ('/' in key) offsets[key.lowercase()] = tab + 1
                            if (offsets.size >= 60000) break
                        }
                        start = i + 1
                        tab = -1
                    } else if (tab < 0 && bytes[i] == 9.toByte()) tab = i
                }
                GameItemText(fields[2], bytes, offsets)
            } catch (_: Exception) { null }
        }
    }
}
