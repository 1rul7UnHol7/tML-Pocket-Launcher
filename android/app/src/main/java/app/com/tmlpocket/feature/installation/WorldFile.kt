package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

internal data class WorldHeader(
    val name: String, val seed: String, val mode: Int, val created: Long?,
    val width: Int, val height: Int, val surface: Double, val rock: Double,
    val tilesStart: Int, val tilesEnd: Int, val important: BooleanArray,
    val version: Int, val canRename: Boolean, val crimson: Boolean,
    val spawnX: Int = 0, val spawnY: Int = 0
)

/** Terraria 1.4.4. Read only the section directory, header prefix and footer for the list. */
internal object WorldFile {
    private const val INVALID = "世界存档已损坏或格式不受支持。"
    private const val CHANGED = "存档已更改，请刷新后再试。"
    private const val DIRECTORY = 26 // version + FileMetadata + Int16 section count
    private const val SECTIONS_279 = 11
    private const val EPOCH_TICKS = 621355968000000000L
    private data class Layout(val header: WorldHeader, val sections: IntArray, val nameEnd: Int, val id: Int)

    private fun path(file: File): Path {
        val path = file.absoluteFile.toPath()
        require(file.extension.equals("wld", true) && file.nameWithoutExtension.isNotBlank() &&
            path == path.normalize() && Files.isDirectory(path.parent, NOFOLLOW_LINKS)) { INVALID }
        return path
    }

    private fun attributes(path: Path) = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS).also {
        require(it.isRegularFile && it.size() in 32L..Int.MAX_VALUE.toLong()) { INVALID }
    }

    fun read(file: File): WorldHeader {
        val path = path(file)
        attributes(path)
        return layout(path).header
    }

    private fun FileChannel.block(start: Int, count: Int): ByteBuffer {
        position(start.toLong())
        val b = ByteBuffer.allocate(count).order(LITTLE_ENDIAN)
        while (b.hasRemaining()) require(read(b) > 0) { INVALID }
        b.flip()
        return b
    }

    private fun ByteBuffer.u8() = get().toInt() and 255
    private fun ByteBuffer.flag() = u8().also { require(it <= 1) { INVALID } } == 1
    private fun ByteBuffer.skip(count: Int) { position(position() + count) }

    // BinaryWriter uses a 7-bit encoded UTF-8 byte count. Reject overlong or invalid strings.
    private fun ByteBuffer.text(): String {
        val first = u8()
        val n = if (first < 128) first else (first and 127) or (u8().also { require(it in 1..32) { INVALID } } shl 7)
        require(n <= minOf(4096, remaining())) { INVALID }
        val view = slice().also { it.limit(n) }
        skip(n)
        return Charsets.UTF_8.newDecoder().decode(view).toString()
    }

    private fun layout(path: Path): Layout = FileChannel.open(path, READ, NOFOLLOW_LINKS).use { ch ->
        val size = ch.size().also { require(it in 32L..Int.MAX_VALUE.toLong()) { INVALID } }.toInt()
        val b = ch.block(0, minOf(size, 16384))
        val version = b.int.also { require(it in 269..279) { INVALID } }
        require(ByteArray(7).also { b.get(it) }.contentEquals("relogic".toByteArray()) && b.u8() == 2) { INVALID }
        b.skip(12) // revision, favorites
        val count = b.short.toInt().also { require(it in 3..64) { INVALID } }
        val sections = IntArray(count) { b.int }
        require(sections[0] > 0 && sections[1] < sections[2] && sections[2] <= size) { INVALID }
        val types = b.short.toInt().also { require(it > 0) { INVALID } }
        val table = b.position()
        require(sections[0] == table + (types + 7) / 8 && sections[0] < sections[1]) { INVALID }
        val important = BooleanArray(types) { i -> b.get(table + i / 8).toInt() and (1 shl (i % 8)) != 0 }
        b.limit(minOf(sections[1], b.limit()))
        b.position(sections[0])
        val name = b.text().also { require(it.isNotBlank() && it.none(Char::isISOControl)) { INVALID } }
        val nameEnd = b.position()
        val seed = b.text()
        b.skip(8 + 16) // generator version and world GUID
        val id = b.int
        b.skip(16) // bounds, in pixels
        val height = b.int
        val width = b.int
        require(width in 1..32767 && height in 1..32767) { INVALID }
        val mode = b.int
        repeat(8) { b.flag() } // drunk, worthy, anniversary, constant, bees, remix, traps, zenith
        // DateTime.ToBinary stores local dates as UTC ticks, with the kind in the top two bits.
        val ticks = b.long and 0x3fff_ffff_ffff_ffffL
        val created = ticks.takeIf { it in 1L..3155378975999999999L }?.div(10000L)?.minus(EPOCH_TICKS / 10000L)
        b.skip(1 + 17 * 4) // moon, tree/cave variants and background styles
        val spawnX = b.int
        val spawnY = b.int
        val surface = b.double
        val rock = b.double
        require(surface.isFinite() && rock.isFinite()) { INVALID }
        b.skip(8 + 1 + 4 + 2 + 8) // time, day, phase, blood moon, eclipse and dungeon
        val crimson = b.flag()

        // Keep readable previews available for incomplete copies, but never rewrite them.
        val footer = sections.last()
        val nameSize = nameEnd - sections[0]
        val valid = version == 279 && count == SECTIONS_279 &&
            (1 until count).all { sections[it] > sections[it - 1] } && size - footer == nameSize + 5 &&
            ch.block(footer, size - footer).run {
                u8() == 1 && (0 until nameSize).all { get() == b.get(sections[0] + it) } && int == id
            }
        Layout(WorldHeader(name, seed, mode, created, width, height, surface, rock, sections[1], sections[2],
            important, version, valid, crimson, spawnX, spawnY), sections, nameEnd, id)
    }

    private fun encoded(name: String): ByteArray {
        val bytes = name.toByteArray(Charsets.UTF_8)
        val prefix = if (bytes.size < 128) byteArrayOf(bytes.size.toByte())
            else byteArrayOf((bytes.size or 128).toByte(), (bytes.size ushr 7).toByte())
        return prefix + bytes
    }

    /** Stream through bounded buffers, optionally writing a snapshot or the edited copy. */
    private fun copyHash(source: Path, target: Path? = null, edit: Layout? = null, name: ByteArray? = null): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        FileChannel.open(source, READ, NOFOLLOW_LINKS).use { input ->
            target?.let { FileChannel.open(it, WRITE, NOFOLLOW_LINKS) }.use { output ->
                fun emit(data: ByteBuffer) {
                    hash.update(data.asReadOnlyBuffer())
                    if (output != null) while (data.hasRemaining()) check(output.write(data) > 0) { INVALID }
                }
                val size = input.size().also { require(it in 32L..Int.MAX_VALUE.toLong()) { INVALID } }.toInt()
                var end = size
                if (edit != null) {
                    requireNotNull(name)
                    val offsets = edit.sections
                    val prefix = input.block(0, offsets[0])
                    val delta = name.size - (edit.nameEnd - offsets[0])
                    require(size + 2L * delta <= Int.MAX_VALUE) { INVALID }
                    for (i in 1 until offsets.size) prefix.putInt(DIRECTORY + i * 4, offsets[i] + delta)
                    emit(prefix)
                    emit(ByteBuffer.wrap(name))
                    input.position(edit.nameEnd.toLong())
                    end = offsets.last()
                }
                val buffer = ByteBuffer.allocate(128 * 1024)
                while (input.position() < end) {
                    buffer.clear()
                    buffer.limit(minOf(buffer.capacity(), end - input.position().toInt()))
                    check(input.read(buffer) > 0) { CHANGED }
                    buffer.flip()
                    emit(buffer)
                }
                if (edit != null) {
                    val footer = ByteBuffer.allocate(5 + name!!.size).order(LITTLE_ENDIAN)
                    footer.put(1).put(name).putInt(edit.id)
                    footer.flip()
                    emit(footer)
                }
                check(input.size() == size.toLong()) { CHANGED }
                output?.force(true)
            }
        }
        return hash.digest()
    }

    /** Called under SaveRepository's lock. Leave the filename, .twld, .bak and .bak2 intact. */
    fun rename(file: File, newName: String, ready: () -> Unit) {
        require(newName.length in 1..40 && newName.isNotBlank() && newName == newName.trim() &&
            newName.none { it.isISOControl() || it in "/\\:<>\"|?*" } && newName != "." && newName != ".." &&
            Charsets.UTF_8.newEncoder().canEncode(newName)) { "世界名称须为 1–40 个字符，不能包含非法字符。" }
        val live = path(file)
        val dir = live.parent
        val attr = attributes(live)
        val original = layout(live)
        require(original.header.canRename) { INVALID }
        if (original.header.name == newName) return
        val backup = live.resolveSibling(file.name + ".rename.bak")
        val snapshot = Files.createTempFile(dir, ".world-", ".tmp")
        try {
            val before = copyHash(live, snapshot)
            ready()
            check(before.contentEquals(copyHash(snapshot))) { CHANGED }
            val saved = layout(snapshot)
            check(saved.header.canRename && saved.header.name == original.header.name && saved.id == original.id) { CHANGED }
            val candidate = Files.createTempFile(dir, ".world-", ".tmp")
            try {
                val after = copyHash(snapshot, candidate, saved, encoded(newName))
                val result = layout(candidate)
                check(result.header.canRename && result.header.name == newName && result.id == saved.id) { INVALID }
                fun checkLive() {
                    ready()
                    check(Files.isDirectory(dir, NOFOLLOW_LINKS) && before.contentEquals(copyHash(live))) { CHANGED }
                    val now = attributes(live)
                    check(attr.fileKey() == now.fileKey() && attr.lastModifiedTime() == now.lastModifiedTime() &&
                        attr.size() == now.size()) { CHANGED }
                }
                checkLive()
                check(Files.notExists(backup, NOFOLLOW_LINKS) || Files.isRegularFile(backup, NOFOLLOW_LINKS)) { INVALID }
                Files.move(snapshot, backup, ATOMIC_MOVE, REPLACE_EXISTING)
                check(after.contentEquals(copyHash(candidate))) { CHANGED }
                checkLive()
                Files.move(candidate, live, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally { runCatching { Files.deleteIfExists(candidate) } }
        } finally { runCatching { Files.deleteIfExists(snapshot) } }
    }
}
