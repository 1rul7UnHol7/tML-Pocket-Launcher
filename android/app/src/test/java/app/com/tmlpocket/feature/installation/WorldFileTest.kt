package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorldFileTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = File(tmp.root, "Original.wld")
    private val backup get() = File(tmp.root, "Original.wld.rename.bak")
    private val seed = "00987654321"
    private val created = 1700000000123L

    private fun ByteBuffer.text(s: String) {
        val data = s.toByteArray()
        var n = data.size
        while (n >= 128) { put((n or 128).toByte()); n = n ushr 7 }
        put(n.toByte()); put(data)
    }

    // Build a sectioned world independently of the parser, including opaque multi-buffer tile data.
    private fun world(name: String = "雪", version: Int = 279, ticks: Long = Long.MIN_VALUE or
        (621355968000000000L + created * 10000L)): ByteArray {
        val b = ByteBuffer.allocate(310000).order(LITTLE_ENDIAN)
        with(b) {
            putInt(version); put("relogic".toByteArray()); put(2); putInt(81); putLong(1)
            putShort(11); put(ByteArray(44)); putShort(10); put(0x81.toByte()); put(2)
            fun mark(i: Int) { putInt(26 + i * 4, position()) }
            mark(0); text(name); text(seed); putLong(42L); put(ByteArray(16) { it.toByte() })
            putInt(666); putInt(0); putInt(134400); putInt(0); putInt(38400)
            putInt(2400); putInt(8400); putInt(2); put(ByteArray(8) { 1 }); putLong(ticks)
            put(6); repeat(17) { putInt(it) }; putInt(4200); putInt(370)
            putDouble(401.5); putDouble(750.0); putDouble(12.5); put(1); putInt(4); put(0); put(1)
            putInt(333); putInt(444); put(1); put(ByteArray(600))
            mark(1); put(ByteArray(300000) { (it * 13).toByte() })
            for (i in 2..9) { mark(i); putInt(i) }
            mark(10); put(1); text(name); putInt(666)
        }
        return b.array().copyOf(b.position())
    }

    @Test fun reads279IncludingLocalDateSeedAndFrameTable() {
        file.writeBytes(world())
        val h = WorldFile.read(file)
        assertTrue(h.canRename); assertTrue(h.crimson)
        assertEquals("雪", h.name); assertEquals(seed, h.seed); assertEquals(created, h.created)
        assertEquals(listOf(279, 8400, 2400, 2, 4200, 370),
            listOf(h.version, h.width, h.height, h.mode, h.spawnX, h.spawnY))
        assertEquals(401.5, h.surface, 0.0); assertEquals(750.0, h.rock, 0.0)
        assertEquals(300000, h.tilesEnd - h.tilesStart)
        assertEquals(10, h.important.size)
        assertEquals(listOf(0, 7, 9), h.important.indices.filter { h.important[it] })
        file.writeBytes(world(ticks = 0))
        assertNull(WorldFile.read(file).created)
    }

    @Test fun renameKeepsExactBytesExceptOffsetsAndBothNames() {
        val companions = listOf(".twld", ".twld.bak", ".twld.bak2", ".wld.bak", ".wld.bak2").map {
            File(tmp.root, "Original$it").apply { writeText(name) }
        }
        var current = world("海".repeat(45)) // 135 UTF-8 bytes, two-byte length prefix
        file.writeBytes(current)
        for (name in listOf("A", "全新的世界🌿", "山".repeat(40))) {
            WorldFile.rename(file, name) {}
            assertArrayEquals(current, backup.readBytes())
            current = world(name)
            assertArrayEquals(current, file.readBytes())
            assertEquals(name, WorldFile.read(file).name)
            companions.forEach { assertEquals(it.name, it.readText()) }
        }
        assertEquals(companions.size + 2, tmp.root.listFiles()!!.size)
    }

    @Test fun malformedFooterOffsetsAndOtherVersionsNeverRewritten() {
        val good = world()
        val footer = ByteBuffer.wrap(good).order(LITTLE_ENDIAN).getInt(66)
        for (bad in listOf(world(version = 278), good.copyOf(footer), good + byteArrayOf(0),
            good.clone().apply { this[footer] = 0 }, good.clone().apply { this[footer + 2]++ },
            good.clone().apply { this[lastIndex]++ },
            good.clone().apply { ByteBuffer.wrap(this).order(LITTLE_ENDIAN).putInt(46, 0) })) {
            file.writeBytes(bad)
            assertFalse(WorldFile.read(file).canRename)
            assertTrue(runCatching { WorldFile.rename(file, "new") {} }.isFailure)
            assertArrayEquals(bad, file.readBytes())
            assertFalse(backup.exists())
        }
    }

    @Test fun concurrentEditWithUnchangedLengthAndTimestampIsNotOverwritten() {
        val original = world()
        val changed = original.clone().apply { this[200000]++ }
        for (whenChanged in 1..3) {
            file.writeBytes(original)
            val time = Files.getLastModifiedTime(file.toPath())
            var checks = 0
            val result = runCatching {
                WorldFile.rename(file, "new") {
                    if (++checks == whenChanged) {
                        file.writeBytes(changed)
                        Files.setLastModifiedTime(file.toPath(), time)
                    }
                }
            }
            assertTrue(result.isFailure)
            assertArrayEquals(changed, file.readBytes())
            assertFalse(tmp.root.listFiles()!!.any { it.extension == "tmp" })
        }
    }

    @Test fun rejectsUnsafeNamesAndSymlinksAndStopsWhenGameStarts() {
        val data = world()
        file.writeBytes(data)
        for (name in listOf("", "  ", "..", "☼/", "a\nb", "a".repeat(41), "\ud800")) {
            assertTrue(runCatching { WorldFile.rename(file, name) {} }.isFailure)
        }
        var calls = 0
        assertTrue(runCatching { WorldFile.rename(file, "new") { check(++calls < 2) } }.isFailure)
        assertFalse(backup.exists())
        val link = File(tmp.root, "link.wld")
        Files.createSymbolicLink(link.toPath(), file.toPath())
        assertTrue(runCatching { WorldFile.rename(link, "new") {} }.isFailure)
        Files.createSymbolicLink(backup.toPath(), file.toPath())
        assertTrue(runCatching { WorldFile.rename(file, "new") {} }.isFailure)
        assertArrayEquals(data, file.readBytes())
    }
}
