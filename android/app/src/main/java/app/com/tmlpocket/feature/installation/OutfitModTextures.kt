package app.com.tmlpocket.feature.installation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import org.json.JSONArray

/** Reads only static images and localization. A mod's assembly is never loaded by the launcher. */
internal class OutfitModTextures(data: File) {
    private val root = File(data, "Mods")
    private var enabledStamp: Stamp? = null
    private var enabled = emptySet<String>()
    private var scannedAt: FileTime? = null
    private val paths = HashMap<String, File>()
    private var overlay: Overlay? = null
    private data class Overlay(val locale: String, val versions: List<Stamp?>, val strings: OutfitItemStrings, var checkedAt: Long)

    private fun packageFor(item: OfflineItem): Index? {
        if (!validName(item.name) || !validName(item.mod) || !Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) return null
        val id = item.mod.lowercase()
        if (id !in enabledMods()) return null
        val file = findFile(id, item.mod) ?: return null
        return index(stamp(file), id)
    }

    // Custom draw layers sometimes use a transparent EquipTexture to suppress vanilla drawing.
    // Keep matching scoped to this exact mod and item, including the registered texture alias.
    private fun wingKeys(item: OfflineItem, index: Index, path: String): List<String> {
        val key = item.name.lowercase()
        val bases = linkedSetOf<String>()
        if (path.substringBefore('/').equals(index.id, true) && '/' in path) {
            bases.add(path.substringAfter('/').lowercase())
            bases.add(path.substringAfterLast('/').lowercase())
        }
        bases.add("${key}_wings")
        bases.add("${key}_wing")
        return bases.flatMap { base -> listOf(base + "_real", base + "_actual", base, base + "_texture") }
            .filter { it in index.images }.distinctBy { index.images[it] }
    }

    @Synchronized fun hasWing(item: OfflineItem): Boolean = try {
        packageFor(item)?.let { wingKeys(item, it, "").isNotEmpty() } == true
    } catch (_: Exception) { false }

    fun wings(item: OfflineItem, path: String): Sequence<Bitmap> = sequence {
        if (path.isNotBlank() && !path.substringBefore('/').equals(item.mod, true)) asset(item, path)?.let { yield(it) }
        val index = try { synchronized(this@OutfitModTextures) { packageFor(item) } } catch (_: Exception) { null }
            ?: return@sequence
        for (key in wingKeys(item, index, path)) {
            val entry = index.images.getValue(key)
            val bitmap = try { decode(index.read(entry), entry.raw) } catch (_: Exception) { null }
            if (bitmap != null) yield(bitmap)
        }
    }

    @Synchronized fun asset(item: OfflineItem, path: String): Bitmap? {
        if (path.isBlank() || '/' !in path) return null
        return try {
            val owner = path.substringBefore('/')
            val key = path.substringAfter('/').lowercase()
            val index = packageFor(item.copy(mod = owner)) ?: return null
            val entry = index.images[key] ?: index.images[key.substringAfterLast('/')] ?: return null
            decode(index.read(entry), entry.raw)
        } catch (_: Exception) { null }
    }

    @Synchronized fun load(item: OfflineItem, suffix: String = ""): Bitmap? {
        return try {
            val index = packageFor(item) ?: return null
            val entry = index.images[(item.name + suffix).lowercase()] ?: return null
            decode(index.read(entry), entry.raw)
        } catch (_: Exception) { null }
    }

    @Synchronized fun text(item: OfflineItem, language: String, bonus: Boolean = false): Pair<String, String>? {
        return try {
            val index = packageFor(item) ?: return null
            val locale = language.take(16).lowercase().substringBefore('-').substringBefore('_')
            val key = item.name.lowercase() + if (bonus) ".setbonus" else ""
            val extra = if (locale == "en") null else try {
                translations(locale).overrideFor(index.id, key)
            } catch (_: Exception) { null }
            if (extra != null && extra.first.isNotBlank() && extra.second.isNotBlank()) return extra
            val local = OutfitItemStrings.merge(extra, messages(index, locale)[key])
            if (locale == "en" || (local != null && local.first.isNotBlank() && local.second.isNotBlank())) return local
            OutfitItemStrings.merge(local, messages(index, "en")[key])
        } catch (_: Exception) { null }
    }

    private fun enabledMods(): Set<String> {
        val file = File(root, "enabled.json")
        val version = stamp(file)
        if (version != enabledStamp) {
            require(version.size in 2L..262144L)
            val bytes = ByteArray(version.size.toInt())
            DataInputStream(Files.newInputStream(file.toPath(), READ, NOFOLLOW_LINKS)).use { it.readFully(bytes) }
            val array = JSONArray(bytes.toString(Charsets.UTF_8))
            require(array.length() <= 4096)
            enabled = (0 until array.length()).mapNotNull { array.optString(it).takeIf(::validName)?.lowercase() }.toSet()
            enabledStamp = version
            scannedAt = null
            overlay = null
        }
        return enabled
    }

    // Imports normally use the mod ID as the filename. For renamed files inspect only the header.
    private fun findFile(id: String, original: String): File? {
        val direct = File(root, "$original.tmod")
        if (Files.isRegularFile(direct.toPath(), NOFOLLOW_LINKS)) return direct
        refreshPaths()
        return paths[id]
    }

    private fun refreshPaths() {
        val changed = Files.getLastModifiedTime(root.toPath(), NOFOLLOW_LINKS)
        if (changed != scannedAt) {
            paths.clear()
            Files.newDirectoryStream(root.toPath()).use { files ->
                for (p in files.asSequence().take(4096)) {
                    if (!p.fileName.toString().endsWith(".tmod", true) || !Files.isRegularFile(p, NOFOLLOW_LINKS)) continue
                    try {
                        val key = DataInputStream(Files.newInputStream(p, READ, NOFOLLOW_LINKS).buffered(1024)).use { input ->
                            Header(input, Files.size(p)).id
                        }
                        if (key in enabled) paths.putIfAbsent(key, p.toFile())
                    } catch (_: Exception) { /* An unrelated invalid mod should not hide the others. */ }
                }
            }
            scannedAt = changed
            overlay = null
        }
    }

    // One pass for all target mods, never one pass per item. Keep the result local to this
    // player library so that different installations / enabled lists cannot share overlays.
    private fun translations(locale: String): OutfitItemStrings {
        refreshPaths()
        // Checking every package's attributes for every occupied slot is expensive on Android.
        val now = System.nanoTime()
        val cached = overlay?.takeIf { it.locale == locale }
        if (cached != null && now - cached.checkedAt < 1_000_000_000L) return cached.strings
        val candidates = enabled.filter { it in paths }.sortedByDescending { isTranslation(it) }.take(64)
        val versions = candidates.map { id -> try { stamp(paths.getValue(id)) } catch (_: Exception) { null } }
        if (cached != null && cached.versions == versions) {
            cached.checkedAt = now
            return cached.strings
        }
        val result = OutfitItemStrings()
        val budget = ScanBudget()
        for ((i, id) in candidates.withIndex()) {
            val version = versions[i] ?: continue
            if (budget.entries <= 0 || budget.bytes <= 0 || budget.files <= 0 || result.cost >= MAX_CACHE / 2) break
            try {
                val pack = index(version, id, budget)
                for ((path, entry) in localeFiles(pack, locale)) {
                    if (budget.files <= 0 || result.cost >= MAX_CACHE / 2) break
                    // A package's own item files are already read by messages().
                    if (!isTranslation(id) && "mods.$id.items" in path) continue
                    val bytes = maxOf(entry.size, entry.packed)
                    if (bytes > budget.bytes) continue
                    budget.bytes -= bytes
                    budget.files--
                    try {
                        result.parse(path, pack.read(entry).toString(Charsets.UTF_8), id, enabled)
                    } catch (_: Exception) { /* Continue with other files. */ }
                }
            } catch (_: Exception) { /* Damaged or changed packages cannot suppress other translations. */ }
        }
        overlay = Overlay(locale, versions, result, System.nanoTime())
        return result
    }

    private class ScanBudget(var entries: Int = 150_000, var bytes: Int = 12 * 1024 * 1024, var files: Int = 512)

    private data class Stamp(val file: File, val size: Long, val modified: FileTime, val key: Any?)
    private data class Entry(val offset: Long, val packed: Int, val size: Int, val raw: Boolean, val score: Int)
    private class Index(val id: String, val version: Stamp, val start: Long, val images: Map<String, Entry>, val locales: Map<String, Entry>, val cost: Int) {
        fun read(entry: Entry): ByteArray {
            val bytes = ByteArray(entry.packed)
            Files.newByteChannel(version.file.toPath(), READ, NOFOLLOW_LINKS).use { ch ->
                ch.position(start + entry.offset)
                DataInputStream(Channels.newInputStream(ch)).readFully(bytes)
            }
            require(stamp(version.file) == version)
            if (entry.packed == entry.size) return bytes
            val inflater = Inflater(true)
            try {
                val decoded = ByteArray(entry.size)
                DataInputStream(InflaterInputStream(bytes.inputStream(), inflater)).use {
                    it.readFully(decoded)
                    require(it.read() == -1 && inflater.finished())
                }
                return decoded
            } finally { inflater.end() }
        }
    }

    private class Header(private val input: DataInputStream, length: Long) {
        var position = 0L
            private set
        val id: String
        init {
            require(input.readInt() == 0x544d4f44) // TMOD
            position = 4
            text()
            input.readFully(ByteArray(20 + 256))
            position += 276
            val payload = integer()
            require(payload > 0 && position + payload == length)
            id = text().lowercase()
            require(validName(id))
        }
        fun integer(): Int {
            position += 4
            return Integer.reverseBytes(input.readInt())
        }
        fun text(): String {
            var length = 0
            for (shift in 0..14 step 7) {
                val x = input.readUnsignedByte()
                position++
                length = length or ((x and 127) shl shift)
                if (x < 128) {
                    require(length in 0..4096)
                    position += length
                    require(position <= 16 * 1024 * 1024)
                    return ByteArray(length).also { input.readFully(it) }.toString(Charsets.UTF_8)
                }
            }
            error("Invalid TMOD path length")
        }
    }

    private companion object {
        const val MAX_TEXTURE = 4 * 1024 * 1024 + 12
        const val MAX_INDEX = 12 * 1024 * 1024
        val indices = LinkedHashMap<Stamp, Index>(8, .75f, true)
        var totalCost = 0

        fun validName(s: String) = s.length in 1..128 && s.all { it.isLetterOrDigit() || it == '_' }

        fun stamp(file: File): Stamp {
            val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(attrs.isRegularFile)
            return Stamp(file, attrs.size(), attrs.lastModifiedTime(), attrs.fileKey())
        }

        // Share only the bounded table across players. Never retain decoded sheets or open handles.
        @Synchronized fun index(stamp: Stamp, id: String, budget: ScanBudget? = null): Index {
            indices[stamp]?.let { require(it.id == id); return it }
            val images = HashMap<String, Entry>()
            val locales = LinkedHashMap<String, Entry>()
            var offset = 0L
            var cost = 1024
            val start = DataInputStream(BufferedInputStream(Files.newInputStream(stamp.file.toPath(), READ, NOFOLLOW_LINKS))).use { input ->
                val table = Header(input, stamp.size)
                require(table.id == id)
                table.text() // Version
                val count = table.integer()
                require(count in 1..100_000)
                if (budget != null) {
                    require(count <= budget.entries)
                    budget.entries -= count
                }
                repeat(count) {
                    val path = table.text().replace('\\', '/').lowercase()
                    val size = table.integer()
                    val packed = table.integer()
                    require(size >= 0 && packed >= 0 && offset + packed <= stamp.size)
                    if (path.endsWith(".hjson") && path.length <= 512 && locales.size < 2048 &&
                        size in 1..MAX_TEXTURE && packed in 1..MAX_TEXTURE) {
                        locales[path] = Entry(offset, packed, size, false, 0)
                        cost += 200 + path.length * 2
                        require(cost <= MAX_INDEX)
                    }
                    val raw = path.endsWith(".rawimg")
                    if (budget == null && size in 1..MAX_TEXTURE && packed in 1..MAX_TEXTURE && (raw || path.endsWith(".png") || path.endsWith(".webp"))) {
                        val key = path.substringAfterLast('/').substringBeforeLast('.')
                        if (key.length in 1..150) {
                            val score = (if (path.startsWith("items/") || "/items/" in path) 4 else 0) + (if (raw) 1 else 0)
                            val prior = images[key]
                            if (prior == null) {
                                cost += 200 + 2 * key.length
                                require(cost <= MAX_INDEX)
                            }
                            val entry = Entry(offset, packed, size, raw, score)
                            if (prior == null || prior.score < score) images[key] = entry
                            // Preserve the exact registered path for aliases and same-named equipment.
                            if ('/' in path && path.length <= 512 && cost < MAX_INDEX / 2 &&
                                ("wing" in key || "items/" in path || "equip" in path)) {
                                images[path.substringBeforeLast('.')] = entry
                                cost += 100 + path.length * 2
                            }
                        }
                    }
                    offset += packed
                }
                require(table.position + offset == stamp.size)
                table.position
            }
            // A locale-only scan must not displace or masquerade as a complete texture index.
            if (budget != null) return Index(id, stamp, start, images, locales, cost)
            while (indices.isNotEmpty() && (totalCost + cost > MAX_INDEX || indices.size >= 32)) {
                val first = indices.entries.iterator()
                totalCost -= first.next().value.cost
                first.remove()
            }
            return Index(id, stamp, start, images, locales, cost).also { indices[stamp] = it; totalCost += cost }
        }

        private val translated = LinkedHashMap<Pair<Stamp, String>, OutfitItemStrings>(8, .75f, true)
        private var textCost = 0
        private const val MAX_CACHE = 8 * 1024 * 1024

        private fun isTranslation(id: String) = "chinese" in id || "translat" in id || "localiz" in id ||
            "zhcn" in id || "zhhans" in id || id.endsWith("cn") || "汉化" in id

        private fun localeFiles(index: Index, locale: String) = index.locales.filterKeys { path ->
            path.split('/').any { it.substringBefore('-').substringBefore('_').substringBefore('.') == locale }
        }.entries.sortedByDescending { "items" in it.key }

        @Synchronized fun messages(index: Index, locale: String): Map<String, Pair<String, String>> {
            val key = index.version to locale
            translated[key]?.let { return it.values }
            val result = OutfitItemStrings()
            var remaining = 6 * 1024 * 1024
            for ((path, entry) in localeFiles(index, locale).take(256)) {
                if (entry.size > remaining) continue
                remaining -= entry.size
                try { result.parse(path, index.read(entry).toString(Charsets.UTF_8), index.id) }
                catch (_: Exception) { /* A single invalid translation file isn't fatal. */ }
                if (result.cost >= MAX_CACHE / 2) break
            }
            while (translated.isNotEmpty() && (translated.size >= 32 || textCost + result.cost > MAX_CACHE)) {
                val first = translated.entries.iterator()
                textCost -= first.next().value.cost
                first.remove()
            }
            translated[key] = result
            textCost += result.cost
            return result.values
        }

        fun decode(bytes: ByteArray, raw: Boolean): Bitmap? {
            if (!raw) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outMimeType in setOf("image/png", "image/webp"))
                require(bounds.outWidth in 1..1024 && bounds.outHeight in 1..4096 && bounds.outWidth * bounds.outHeight <= 1_048_576)
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(buf.int == 1)
            val w = buf.int
            val h = buf.int
            require(w in 1..1024 && h in 1..4096 && 4 * w * h == buf.remaining())
            val pixels = IntArray(w * h) {
                val r = buf.get().toInt() and 255
                val g = buf.get().toInt() and 255
                val b = buf.get().toInt() and 255
                val a = buf.get().toInt() and 255
                if (a == 0) 0 else (a shl 24) or (minOf(255, r * 255 / a) shl 16) or
                    (minOf(255, g * 255 / a) shl 8) or minOf(255, b * 255 / a)
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }
    }
}
