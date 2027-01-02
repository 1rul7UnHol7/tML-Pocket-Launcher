package app.com.tmlpocket.feature.installation.conversion

import android.content.Context
import app.com.tmlpocket.R
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONObject

/** Read on an IO dispatcher. No game assembly is loaded or executed. */
internal class VanillaItemText(context: Context, tmlRoot: File?, language: String) {
    private val resources = context.resources
    private val keys by lazy {
        synchronized(cacheLock) {
            itemKeys ?: resources.openRawResource(R.raw.player_item_keys).bufferedReader().use {
                it.readLines()
            }.also { itemKeys = it }
        }
    }
    private val strings by lazy {
        val dll = tmlRoot?.resolve("tModLoader.dll") ?: return@lazy null
        val lang = language.substringBefore('-').substringBefore('_').lowercase()
        val index = locales.indexOf(lang).takeIf { it >= 0 } ?: locales.indexOf("en")
        try {
            val stamp = Stamp(dll.absolutePath, dll.length(), dll.lastModified(), index)
            synchronized(cacheLock) {
                if (stamp != cachedStamp) {
                    cached = try { load(dll, index) } catch (_: Exception) { null }
                    cachedStamp = stamp
                }
                cached
            }
        } catch (_: Exception) { null }
    }

    fun name(id: Int): String {
        val key = keys.getOrNull(id)?.takeIf { id > 0 && it.isNotBlank() } ?: return ""
        return strings?.text("ItemName", key).orEmpty().ifBlank { key.replace('_', ' ').replace(wordBreak, " ") }
    }

    fun tip(id: Int): String {
        val key = keys.getOrNull(id)?.takeIf { id > 0 && it.isNotBlank() } ?: return ""
        return strings?.text("ItemTooltip", key).orEmpty()
    }

    fun common(key: String) = strings?.text("CommonItemTooltip", key).orEmpty()

    private class Catalog(private val entries: JSONObject) {
        fun text(section: String, key: String): String {
            // Only substitute named localization references; never interpret a format string as code.
            var value = lookup(section, key)
            repeat(6) {
                if (!value.contains("{\$")) return value.trim()
                var replacements = 0
                value = reference.replace(value) { match ->
                    if (++replacements > 16) "" else lookup(match.groupValues[1], match.groupValues[2])
                }.take(4096)
            }
            return reference.replace(value, "").trim()
        }

        private fun lookup(section: String, key: String) =
            (entries.optJSONObject(section)?.opt(key) as? String).orEmpty().take(4096)
    }

    private data class Stamp(val path: String, val size: Long, val modified: Long, val locale: Int)

    private companion object {
        val cacheLock = Any()
        var itemKeys: List<String>? = null
        var cachedStamp: Stamp? = null
        var cached: Catalog? = null
        val locales = listOf("de", "en", "es", "fr", "it", "pl", "pt", "ru", "zh")
        val reference = Regex("\\{\\$([A-Za-z0-9_]+)\\.([A-Za-z0-9_]+)\\}")
        val wordBreak = Regex("(?<=[a-z0-9])(?=[A-Z])")

        /** The 1.4.4 tML embedded Items.json blobs occur in culture order, with a LE length prefix.
         * Scan chunks, not the entire assembly in memory. Decode only the requested language. */
        fun load(file: File, index: Int): Catalog? {
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return null
            RandomAccessFile(file, "r").use { input ->
                val size = input.length().takeIf { it in 1L..(96L shl 20) } ?: return null
                val chunk = ByteArray(64 * 1024 + 4)
                val header = ByteArray(48)
                var offset = 0L
                var candidates = 0
                var locale = 0
                while (offset + 4 < size) {
                    val count = minOf(size - offset, chunk.size.toLong()).toInt()
                    input.seek(offset)
                    input.readFully(chunk, 0, count)
                    for (i in 4 until count) {
                        if (chunk[i] != '{'.code.toByte() || chunk[i - 1].toInt() != 0) continue
                        val length = ((chunk[i - 2].toInt() and 255) shl 16) or
                            ((chunk[i - 3].toInt() and 255) shl 8) or (chunk[i - 4].toInt() and 255)
                        if (length !in 100_000..1_048_576 || offset + i + length > size) continue
                        input.seek(offset + i)
                        input.readFully(header)
                        if (!header.toString(Charsets.UTF_8).drop(1).trimStart().startsWith('"')) continue
                        if (++candidates > 48) return null
                        val bytes = ByteArray(length)
                        header.copyInto(bytes)
                        input.readFully(bytes, header.size, length - header.size)
                        val raw = bytes.toString(Charsets.UTF_8)
                        if (!raw.contains("\"ItemName\"") || !raw.contains("\"ItemTooltip\"") ||
                            !raw.contains("\"PiggyBank\"")) continue
                        if (locale++ != index) continue
                        val entries = JSONObject(normalize(raw) ?: return null)
                        if (entries.optJSONObject("ItemName")?.has("PiggyBank") != true) return null
                        // tML extends the vanilla CommonItemTooltip dictionary in a separate,
                        // commented localization blob after Items.json for the same culture.
                        val following = ByteArray(minOf(768L * 1024, size - input.filePointer).toInt())
                        input.readFully(following)
                        val rawExtra = following.toString(Charsets.UTF_8).substringBefore("\"PaintingArtist\": {")
                        val extra = rawExtra.substringAfter("\"tModLoader\": {", "")
                            .substringAfter("\"CommonItemTooltip\": {", "").substringBefore("\n\t}").take(32768)
                        if (extra.isNotEmpty()) runCatching {
                            val common = entries.getJSONObject("CommonItemTooltip")
                            val additions = JSONObject("{$extra}")
                            additions.keys().forEach { k -> if (!common.has(k)) common.put(k, additions.get(k)) }
                        }
                        return Catalog(entries)
                    }
                    offset += count - 4
                }
            }
            return null
        }

        // Support trailing commas and literal tooltip line breaks, and bound parser nesting.
        fun normalize(raw: String): String? {
            val out = StringBuilder(raw.length)
            var quoted = false
            var escaped = false
            var depth = 0
            for (c in raw) {
                if (escaped) escaped = false
                else if (quoted && c == '\\') escaped = true
                else if (c == '"') quoted = !quoted
                else if (quoted) {
                    if (c == '\r') continue
                    if (c == '\n') { out.append("\\n"); continue }
                } else when (c) {
                    ' ', '\n', '\r', '\t' -> continue
                    '{', '[' -> if (++depth > 8) return null
                    '}', ']' -> {
                        if (--depth < 0) return null
                        if (out.lastOrNull() == ',') out.setLength(out.length - 1)
                    }
                    '/', '#', '\'' -> return null
                }
                out.append(c)
            }
            return if (!quoted && depth == 0) out.toString() else null
        }
    }
}
