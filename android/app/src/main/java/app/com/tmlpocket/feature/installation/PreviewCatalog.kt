package app.com.tmlpocket.feature.installation

import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Values are logical asset names inside a TMOD, never paths on the device. */
internal class PreviewCatalog private constructor(private val entries: Map<String, Entry>) {
    data class Entry(val frames: Int, val icon: String, val wing: String)

    operator fun get(item: OfflineItem): Entry? = if (item.mod.isBlank()) entries["terraria/${item.id}"]
        else entries["${item.mod}/${item.name}".lowercase()]
    fun vanilla(id: Int) = entries["terraria/$id"]?.frames ?: PreviewItemFrame.vanilla(id)

    companion object {
        private fun valid(path: String): Boolean = path.isEmpty() || (path.length <= 512 && '/' in path &&
            path.split('/').all { part -> part.isNotBlank() && part != "." && part != ".." &&
                part.none { it.isISOControl() || it == '\\' || it == ':' } })

        fun read(data: File, hash: String?): PreviewCatalog? {
            if (hash == null || hash.length != 64) return null
            val dir = File(data, ".player-previews").toPath()
            val path = dir.resolve("equipment.tsv")
            return try {
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
                val size = Files.size(path)
                if (size !in 68L..4194304L) return null
                val bytes = ByteArray(size.toInt())
                DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { it.readFully(bytes) }
                val lines = bytes.toString(Charsets.UTF_8).lineSequence().iterator()
                if (lines.next() != "v1\t$hash") return null
                val result = HashMap<String, Entry>()
                for (line in lines.asSequence().take(50000)) {
                    if (line.length !in 5..1600) continue
                    val fields = line.split('\t', limit = 4)
                    if (fields.size != 4 || !valid(fields[0]) || !valid(fields[2]) || !valid(fields[3])) continue
                    val count = fields[1].toIntOrNull()?.takeIf { it in 0..4096 } ?: continue
                    result[fields[0].lowercase()] = Entry(count, fields[2], fields[3])
                }
                PreviewCatalog(result)
            } catch (_: Exception) { null }
        }
    }
}
