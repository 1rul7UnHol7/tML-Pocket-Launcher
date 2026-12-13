package app.com.tmlpocket.feature.installation

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.GZIPInputStream

/** tML 1.4.4 WorldIO / TileIO_Basic / TileIO_Legacy. TagIO is big endian, the embedded
 * BinaryWriter tile streams are little endian. No .tmod or game code is loaded. */
internal object WorldMods {
    private const val MAX_BYTES = 384 * 1024 * 1024
    private const val MAX_CELLS = 40_000_000
    private const val CALAMITY = "CalamityMod/WorldSelectionDifficultySystem"

    /** Read only the first header, as WorldIO.ReadWorldHeader does. A missing flag is not
     * evidence of a mod difficulty. In Death mode both flags may be enabled. */
    fun difficulty(file: File): String? = read(file, {}, 2 * 1024 * 1024) { input ->
        input.root()
        if (input.byte() != 10 || input.string() != "0header") return@read null
        var revenge = false
        var death = false
        input.fields { key, type ->
            if (key == "modHeaders" && type == 10) input.fields { name, kind ->
                if (name == CALAMITY && kind == 10) input.fields { flag, tag ->
                    when {
                        flag == "RevengeanceMode" && tag == 1 -> revenge = input.byte() == 1
                        flag == "DeathMode" && tag == 1 -> death = input.byte() == 1
                        else -> input.skipTag(tag)
                    }
                } else input.skipTag(kind)
            } else input.skipTag(type)
        }
        when { death -> "死亡"; revenge -> "复仇"; else -> null }
    }

    /** tML writes the byte arrays BEFORE their dictionaries. First index the arrays and
     * validate the complete TagIO stream, then replay the arrays without buffering the world.
     * The caller must keep existing foreground pixels when receiving a background wall. */
    fun overlay(file: File, width: Int, height: Int, check: () -> Unit,
                paint: (x: Int, y: Int, name: String, wall: Boolean) -> Unit) {
        require(width > 0 && height > 0 && width.toLong() * height <= MAX_CELLS)
        val index = Index()
        val before = attributes(file)
        read(file, check, MAX_BYTES) { input ->
            input.root()
            var found = false
            input.fields { key, type ->
                if (key == "tiles") {
                    require(!found && type == 10)
                    found = true
                    index.parse(input)
                } else input.skipTag(type)
            }
            require(found && input.atEnd())
        }
        val cells = width * height
        read(file, check, MAX_BYTES) { input ->
            for (part in index.parts) {
                input.skip(part.start - input.pos)
                input.limit = part.start + part.size
                when (part.key) {
                    "data" -> index.legacy(input, cells, height, paint)
                    else -> {
                        val wall = part.key == "wallData"
                        require(part.size in (2 * cells)..((if (wall) 3 else 7) * cells))
                        val entries = if (wall) index.walls else index.tiles
                        for (x in 0 until width) for (y in 0 until height) {
                            val id = input.littleShort()
                            if (id == 0) continue
                            val entry = requireNotNull(entries[id])
                            input.skip(if (entry.framed && !wall) 5 else 1)
                            paint(x, y, entry.name, wall)
                        }
                    }
                }
                require(input.pos == input.limit)
                input.limit = MAX_BYTES
            }
        }
        val after = attributes(file)
        require(before.size() == after.size() && before.lastModifiedTime() == after.lastModifiedTime() &&
            before.fileKey() == after.fileKey())
        check()
    }

    private class Entry(val name: String, val framed: Boolean)
    private class Part(val key: String, val start: Int, val size: Int)
    private class Index {
        val tiles = arrayOfNulls<Entry>(65536)
        val walls = arrayOfNulls<Entry>(65536)
        val parts = ArrayList<Part>(2)
        private var nameBudget = 2 * 1024 * 1024

        fun parse(input: Cursor) {
            val seen = mutableSetOf<String>()
            input.fields { key, type ->
                when (key) {
                    "tileMap", "wallMap" -> {
                        require(seen.add(key) && type == 9 && input.byte() == 10)
                        val count = input.int()
                        require(count in 0..65535)
                        val entries = if (key == "tileMap") tiles else walls
                        repeat(count) { entry(input, entries) }
                    }
                    "tileData", "wallData", "data" -> {
                        require(seen.add(key) && type == 7)
                        val size = input.int()
                        parts.add(Part(key, input.pos, size))
                        input.skip(size)
                    }
                    else -> input.skipTag(type)
                }
            }
            if ("data" in seen) require(parts.size == 1)
            else require("tileData" in seen && "wallData" in seen)
        }

        private fun entry(input: Cursor, entries: Array<Entry?>) {
            var mod = ""
            var name = ""
            var framed = false
            var id = 0
            input.fields { key, type ->
                when (key) {
                    "mod" -> { require(type == 8); mod = input.string() }
                    "name" -> { require(type == 8); name = input.string() }
                    "framed" -> { require(type == 1); framed = input.byte() != 0 }
                    "value" -> id = when (type) {
                        2 -> input.short() // ushort encoded as a signed TagIO short
                        3 -> input.int()
                        else -> error("Invalid block id")
                    }
                    else -> input.skipTag(type)
                }
            }
            require(id in 1..65535 && entries[id] == null && name.isNotBlank() && mod.isNotBlank())
            nameBudget -= name.length + mod.length
            require(nameBudget >= 0)
            entries[id] = Entry("$mod/$name", framed)
        }

        fun legacy(input: Cursor, cells: Int, height: Int, paint: (Int, Int, String, Boolean) -> Unit) {
            var pos = 0
            var next = false
            while (pos < cells) {
                if (!next) {
                    do {
                        val skip = input.byte()
                        pos += skip
                        require(pos <= cells)
                        if (pos == cells) return
                    } while (skip == 255)
                }
                val flags = input.byte()
                require(flags and 0x11 != 0)
                val tile = if (flags and 1 != 0) requireNotNull(tiles[input.littleShort()]) else null
                if (tile != null) {
                    if (tile.framed) {
                        input.skip(if (flags and 2 != 0) 2 else 1)
                        input.skip(if (flags and 4 != 0) 2 else 1)
                    }
                    if (flags and 8 != 0) input.skip(1)
                }
                val wall = if (flags and 16 != 0) requireNotNull(walls[input.littleShort()]) else null
                if (wall != null && flags and 32 != 0) input.skip(1)
                val count = if (flags and 64 != 0) 1 + input.byte() else 1
                require(pos + count <= cells)
                repeat(count) {
                    if (pos and 0x3fff == 0) input.check()
                    if (wall != null) paint(pos / height, pos % height, wall.name, true)
                    if (tile != null) paint(pos / height, pos % height, tile.name, false)
                    pos++
                }
                next = flags and 128 != 0
            }
        }
    }

    private fun attributes(file: File): BasicFileAttributes =
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS).also {
            require(it.isRegularFile && it.size() in 1L..MAX_BYTES.toLong())
        }

    private fun <T> read(file: File, check: () -> Unit, limit: Int, action: (Cursor) -> T): T {
        check()
        attributes(file)
        Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).buffered(32768).use { raw ->
            raw.mark(2)
            val gzip = raw.read() == 31 && raw.read() == 139
            raw.reset()
            val payload = if (gzip) GZIPInputStream(raw, 32768) else raw
            return payload.use { action(Cursor(it, check, limit)) }
        }
    }

    /** A single buffer for both passes. All skips go through refill so even a large unrelated
     * mod payload is cancellable, and tile reads cannot spill into the following TagIO field. */
    private class Cursor(val stream: InputStream, val check: () -> Unit, var limit: Int) {
        private val buffer = ByteArray(65536)
        private var offset = 0
        private var end = 0
        private var nodes = 4_000_000
        var pos = 0
            private set

        private fun refill() {
            check()
            offset = 0
            end = stream.read(buffer)
            require(end > 0)
        }
        fun atEnd() = offset == end && stream.read() == -1
        fun byte(): Int {
            require(pos < limit)
            if (offset == end) refill()
            pos++
            return buffer[offset++].toInt() and 255
        }
        fun littleShort() = byte() or (byte() shl 8)
        fun short() = (byte() shl 8) or byte()
        fun int() = (short() shl 16) or short()
        fun skip(size: Int) {
            require(size >= 0 && size <= limit - pos)
            var left = size
            while (left > 0) {
                if (offset == end) refill()
                val n = minOf(end - offset, left)
                offset += n
                pos += n
                left -= n
            }
        }
        fun string(): String {
            val count = short()
            require(count <= 32767)
            if (count > 1024) { skip(count); return "" }
            if (count > end - offset) return ByteArray(count) { byte().toByte() }.decodeToString(throwOnInvalidSequence = true)
            val start = offset
            skip(count)
            return buffer.decodeToString(start, offset, throwOnInvalidSequence = true)
        }
        fun root() { require(byte() == 10); string() }
        inline fun fields(action: (String, Int) -> Unit) {
            while (true) {
                val type = byte()
                if (type == 0) return
                require(--nodes >= 0)
                action(string(), type)
            }
        }
        fun skipTag(type: Int, depth: Int = 0) {
            require(depth < 48)
            when (type) {
                1 -> skip(1)
                2 -> skip(2)
                3, 5 -> skip(4)
                4, 6 -> skip(8)
                7 -> skip(int())
                8 -> skip(short().also { require(it <= 32767) })
                9 -> {
                    val kind = byte()
                    val count = int()
                    require(count >= 0 && (kind in 1..11 || kind == 0 && count == 0))
                    if (kind in 1..6) {
                        val bytes = when (kind) { 1 -> 1; 2 -> 2; 3, 5 -> 4; else -> 8 }
                        require(count <= MAX_BYTES / bytes)
                        skip(count * bytes)
                    } else {
                        require(count <= nodes)
                        nodes -= count
                        repeat(count) { skipTag(kind, depth + 1) }
                    }
                }
                10 -> while (true) {
                    val kind = byte()
                    if (kind == 0) break
                    require(--nodes >= 0)
                    skip(short().also { require(it <= 32767) })
                    skipTag(kind, depth + 1)
                }
                11 -> skip(int().also { require(it in 0..MAX_BYTES / 4) } * 4)
                else -> error("Invalid TagIO type")
            }
        }
    }
}
