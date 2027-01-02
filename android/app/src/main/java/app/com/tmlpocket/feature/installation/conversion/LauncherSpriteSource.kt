package app.com.tmlpocket.feature.installation.conversion

import android.graphics.Bitmap
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import org.apache.commons.compress.compressors.lz4.BlockLZ4CompressorInputStream
import org.json.JSONObject

/** Decode installed PC and PE artwork for the Rust texture atlas. No save files are read here. */
internal object LauncherSpriteSource {
    /** Resolve the immutable PE texture cache for this install, if previously prepared by the game. */
    fun textureCache(content: File?, noBackupFilesDir: File): File? {
        val root = content?.parentFile ?: return null
        return try {
            val report = JSONObject(boundedFile(File(root, "conversion-report.json"), 512 * 1024).toString(Charsets.UTF_8))
            val key = listOf("texture_cache_schema", "texture_profile", "source_apk").joinToString("\n") { report.getString(it) }
            val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
            File(noBackupFilesDir, "pe-textures/$hash").takeIf { File(it, "ready.json").isFile }
        } catch (_: Exception) { null }
    }

    internal class Textures(val content: File?, val cache: File?) {
        fun load(name: String, maxWidth: Int, maxHeight: Int, stripWorldFrame: Boolean = false): Bitmap? {
            val raw = safe { content?.let { boundedFile(File(it, "$name.rawimg"), MAX_RAW) } }
                ?: safe { content?.let { ConvertedTexturePreview.rawImage(File(it, "$name.xnb")) } }
                ?: safe { cache?.let { packed(it, name) } }
                ?: return null
            return safe { decode(raw, maxWidth, maxHeight, stripWorldFrame) }
        }

        fun rawImage(file: File): Bitmap? = safe { decode(boundedFile(file, MAX_RAW), 1024, 2048, false) }

        private fun decode(raw: ByteArray, maxWidth: Int, maxHeight: Int, stripWorldFrame: Boolean): Bitmap {
            val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            require(b.int == 1)
            val width = b.int
            val height = b.int
            require(width in 1..maxWidth && height in 1..2048 && 4L * width * height == b.remaining().toLong())
            val rows = minOf(height, maxHeight)
            val pixels = IntArray(width * rows) {
                val r = b.get().toInt() and 255
                val g = b.get().toInt() and 255
                val blue = b.get().toInt() and 255
                val a = b.get().toInt() and 255
                // World icons bake the translucent grey panel and bevel into the sprite.
                if (a == 0 || (stripWorldFrame && a <= 102 && r == g && g == blue)) 0
                else (a shl 24) or ((r * 255 / a).coerceAtMost(255) shl 16) or
                    ((g * 255 / a).coerceAtMost(255) shl 8) or (blue * 255 / a).coerceAtMost(255)
            }
            return Bitmap.createBitmap(pixels, width, rows, Bitmap.Config.ARGB_8888)
        }
    }

    private data class Entry(val offset: Long, val stored: Int, val raw: Int)
    // The converter publishes a read-only directory by atomic rename; keep only thumbnail entries.
    private var indexedDirectory: File? = null
    private var cachedIndex: Map<String, Entry> = emptyMap()
    @Synchronized private fun index(directory: File): Map<String, Entry> {
        if (directory == indexedDirectory) return cachedIndex
        val entries = mutableMapOf<String, Entry>()
        val bytes = boundedFile(File(directory, "textures.tsv"), 4 * 1024 * 1024)
        bytes.inputStream().bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.startsWith("Images/") && previewPrefixes.any { line.startsWith(it, 7) }) {
                    val parts = line.split('\t', limit = 4)
                    require(parts.size == 4 && entries.size < 16000)
                    entries[parts[0]] = Entry(parts[1].toLong(), parts[2].toInt(), parts[3].toInt())
                }
            }
        }
        indexedDirectory = directory
        cachedIndex = entries
        return entries
    }

    private fun packed(directory: File, name: String): ByteArray? {
        val entry = index(directory)[name] ?: return null
        require(entry.raw in 16..MAX_RAW && entry.stored in 1..entry.raw)
        val pack = File(directory, "textures.bin")
        require(Files.isRegularFile(pack.toPath(), NOFOLLOW_LINKS))
        val data = ByteArray(entry.stored)
        RandomAccessFile(pack, "r").use { file ->
            require(entry.offset in 0..(file.length() - entry.stored))
            file.seek(entry.offset)
            file.readFully(data)
        }
        if (entry.stored == entry.raw) return data
        return ByteArray(entry.raw).also { out ->
            DataInputStream(BlockLZ4CompressorInputStream(data.inputStream())).use {
                it.readFully(out)
                require(it.read() == -1)
            }
        }
    }

    private fun boundedFile(file: File, max: Int): ByteArray {
        val path = file.toPath()
        require(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val size = Files.size(path).also { require(it in 1..max.toLong()) }
        return ByteArray(size.toInt()).also { bytes ->
            DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { it.readFully(bytes) }
        }
    }
    private inline fun <T> safe(action: () -> T): T? = try { action() } catch (_: Exception) { null }
    private val previewPrefixes = listOf("Player_", "UI/Icon", "Item_", "Wings_", "Armor_", "Armor/Armor_",
        "Female_Body_", "Acc_", "Heart\t", "Mana\t")
    private const val MAX_RAW = 4 * 1024 * 1024 + 12
}
