package app.com.tmlpocket.feature.installation

import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorldModsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun file(gzip: Boolean = true, body: DataOutputStream.() -> Unit): File {
        val file = temp.newFile()
        val raw = file.outputStream()
        DataOutputStream(if (gzip) GZIPOutputStream(raw) else raw).use {
            it.tag(10, "")
            it.body()
            it.writeByte(0)
        }
        return file
    }

    private fun DataOutputStream.tag(type: Int, key: String) {
        writeByte(type)
        text(key)
    }
    private fun DataOutputStream.text(value: String) {
        val bytes = value.toByteArray()
        writeShort(bytes.size)
        write(bytes)
    }
    private fun DataOutputStream.compound(key: String, body: DataOutputStream.() -> Unit) {
        tag(10, key)
        body()
        writeByte(0)
    }
    private fun DataOutputStream.bytes(key: String, data: ByteArray) {
        tag(7, key)
        writeInt(data.size)
        write(data)
    }
    private fun DataOutputStream.entries(wall: Boolean) {
        tag(9, if (wall) "wallMap" else "tileMap")
        writeByte(10)
        writeInt(1)
        tag(2, "value"); writeShort(if (wall) 513 else 0x8001)
        tag(8, "mod"); text("ExampleMod")
        tag(8, "name"); text(if (wall) "Wall" else "灯🏮")
        tag(8, "uType"); text("ModLoader/UnloadedTile")
        if (!wall) { tag(1, "framed"); writeByte(1) }
        writeByte(0)
    }

    @Test fun onlyCalamityHeaderFlagsChangeDifficulty() {
        fun world(revenge: Int, death: Int, mod: String = "CalamityMod") = file {
            compound("0header") {
                compound("modHeaders") {
                    compound("$mod/WorldSelectionDifficultySystem") {
                        tag(1, "RevengeanceMode"); writeByte(revenge)
                        tag(1, "DeathMode"); writeByte(death)
                    }
                }
            }
            bytes("body", ByteArray(3 * 1024 * 1024)) // larger than the header read limit
        }
        assertEquals("复仇", WorldMods.difficulty(world(1, 0)))
        assertEquals("死亡", WorldMods.difficulty(world(1, 1)))
        assertNull(WorldMods.difficulty(world(0, 0)))
        assertNull(WorldMods.difficulty(world(1, 1, "OtherMod")))
        assertNull(WorldMods.difficulty(file { compound("tiles") {} }))
    }

    @Test fun readsColumnMajorDataBeforeMapsAndReusesNames() {
        val file = file {
            tag(9, "chests"); writeByte(10); writeInt(1)
            bytes("ignored", ByteArray(78000)); writeByte(0)
            compound("tiles") {
                bytes("tileData", byteArrayOf(0,0, 1,-128,7,2,0,1,0, 0,0, 1,-128,3,0,0,0,0, 0,0, 0,0))
                entries(false)
                bytes("wallData", byteArrayOf(0,0, 1,2,1, 0,0, 0,0, 0,0, 1,2,0))
                entries(true)
            }
            tag(11, "ignoredInts"); writeInt(1); writeInt(28)
        }
        val seen = mutableListOf<String>()
        val names = mutableListOf<String>()
        WorldMods.overlay(file, 2, 3, {}) { x, y, name, wall ->
            seen += "$x,$y $name $wall"
            names += name
        }
        assertEquals(listOf("0,1 ExampleMod/灯🏮 false", "1,0 ExampleMod/灯🏮 false",
            "0,1 ExampleMod/Wall true", "1,2 ExampleMod/Wall true"), seen)
        assertSame(names[0], names[1])
        assertSame(names[2], names[3])
    }

    @Test fun legacySkipsFramesColorsAndRunsAcrossColumns() {
        val file = file(gzip = false) {
            compound("tiles") {
                entries(false); entries(true)
                // Skip 256, a framed tile + wall run crossing columns, wall only, skip 255.
                bytes("data", byteArrayOf(-1,1, 0xfb.toByte(),1,-128,10,0,20,9,1,2,4,1, 16,1,2, -1))
            }
        }
        val seen = mutableListOf<String>()
        WorldMods.overlay(file, 2, 257, {}) { x, y, _, wall -> seen += "$x,$y $wall" }
        assertEquals(listOf("0,256 true", "0,256 false", "1,0 true", "1,0 false", "1,1 true"), seen)
    }

    @Test fun malformedSectionsAndUnmappedIdsFailClosed() {
        fun rejected(file: File) {
            assertThrows(Exception::class.java) { WorldMods.overlay(file, 1, 1, {}) { _, _, _, _ -> fail() } }
        }
        rejected(file { compound("tiles") { tag(7,"tileData"); writeInt(Int.MAX_VALUE) } })
        rejected(file { compound("tiles") { bytes("tileData", byteArrayOf(1,2,0)); bytes("wallData", ByteArray(2)) } })
        rejected(file { compound("tiles") { bytes("tileData", byteArrayOf(1,-128,0)); entries(false); bytes("wallData", ByteArray(2)) } })
        rejected(file { compound("tiles") { bytes("data", byteArrayOf(2)) } })
        rejected(file { compound("tiles") { bytes("tileData", ByteArray(2)); bytes("wallData", ByteArray(3)) } })
    }

    @Test fun cancellationPropagatesDuringLargeSkippedPayload() {
        val file = file { bytes("unrelated", ByteArray(400000)) }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            WorldMods.overlay(file, 2, 2, { if (++checks == 4) throw CancellationException() }) { _, _, _, _ -> fail() }
        }
    }
}
