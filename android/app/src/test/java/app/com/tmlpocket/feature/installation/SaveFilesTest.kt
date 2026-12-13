package app.com.tmlpocket.feature.installation

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val player = SaveKind.PLAYER
    private val world = SaveKind.WORLD
    private val files get() = SaveFiles(tmp.root)

    private fun contents(kind: SaveKind): ByteArray {
        val block = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(279).put("relogic".toByteArray()).put(if (kind == player) 3.toByte() else 2.toByte()).array()
        if (kind == world) return block
        val key = "h3y_gUyZ".toByteArray(Charsets.UTF_16LE)
        return Cipher.getInstance("AES/CBC/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
            doFinal(block)
        }
    }
    private fun document(name: String, bytes: ByteArray = byteArrayOf(1)) = SaveDocument(name, bytes.size.toLong()) { bytes.inputStream() }
    private fun failed(action: () -> Unit) = assertTrue(runCatching(action).isFailure)

    @Test fun listsMainFilesAndDeletesOnlyOwnedCompanionsAndMaps() {
        val inputs = listOf(document("梅.plr", contents(player)), document("梅.tplr"), document("梅.plr.bak"), document("73.map"), document("73.tmap"))
        assertEquals(1, files.importFiles(player, inputs))
        files.importFiles(player, listOf(document("梅2.plr", contents(player))))
        val folder = File(tmp.root, "Players")
        File(folder, "梅/notes.txt").writeText("keep")
        File(folder, "noise.plr").writeText("not a player")
        File(folder, "bad.plr").writeBytes(contents(world))
        File(folder, "梅-old.tplr").writeText("keep")
        Files.createSymbolicLink(File(folder, "link.plr").toPath(), File(folder, "梅.plr").toPath())
        val saves = files.list(player)
        assertEquals(listOf("梅", "梅2"), saves.map { it.name })
        files.deleteConfirmed(listOf(saves.first()))
        assertEquals(setOf("梅", "梅2.plr", "noise.plr", "bad.plr", "梅-old.tplr", "link.plr"), folder.list()!!.toSet())
        assertEquals(listOf("notes.txt"), File(folder, "梅").list()!!.toList())
    }

    @Test fun importsPlayersAndWorldsTogetherOrRollsBackTheWholeSelection() {
        val docs = listOf(document("Ada.PLR", contents(player)), document("Ada.tplr"), document("73.map"),
            document("Land.wld", contents(world)), document("Land.twld"), document("Land.wld.bak2"))
        failed { files.importSelection(docs + document("Broken.wld")) }
        failed { files.importSelection(docs, cancelled = { true }) }
        assertTrue(files.list(player).isEmpty() && files.list(world).isEmpty())
        assertEquals(2, files.importSelection(docs))
        assertEquals("Ada.plr", files.list(player).single().fileName)
        assertEquals("Land.wld", files.list(world).single().fileName)
        assertTrue(File(tmp.root, "Players/Ada/73.map").isFile)
        assertTrue(File(tmp.root, "Worlds/Land.twld").isFile)
        files.deleteConfirmed(files.list(player) + files.list(world))
        assertTrue(files.list(player).isEmpty() && files.list(world).isEmpty())
    }

    @Test fun rejectsPartialInvalidAmbiguousAndConflictingImports() {
        val main = document("Hero.plr", contents(player))
        failed { files.importFiles(player, listOf(main, SaveDocument("Hero.tplr", null) { throw IOException("provider failed") })) }
        failed { files.importFiles(player, listOf(SaveDocument(main.name, 99, main.open))) }
        failed { files.importFiles(player, listOf(main, document("../outside.map"))) }
        failed { files.importFiles(player, listOf(main, document("Else.tplr"))) }
        failed { files.importFiles(player, listOf(main, document("Other.plr", contents(player)), document("1.map"))) }
        failed { files.importFiles(player, listOf(main, document("hero.PLR", contents(player)))) }
        failed { files.importFiles(world, listOf(document("Hero.wld", contents(player)))) }
        assertTrue(files.list(player).isEmpty())
        val sidecar = File(tmp.root, "Players/HERO.tplr").apply { writeText("original") }
        failed { files.importFiles(player, listOf(main)) }
        assertEquals("original", sidecar.readText())
        assertFalse(File(tmp.root, "Players/Hero.plr").exists())
    }

    @Test fun blocksLiveWritesStaleSelectionAndLinks() {
        val main = document("Land.wld", contents(world))
        var calls = 0
        failed { files.importFiles(world, listOf(main)) { check(++calls == 1) } }
        assertTrue(files.list(world).isEmpty())
        files.importFiles(world, listOf(main, document("Land.twld"), document("Land.wld.bak2")))
        val selected = files.list(world).single()
        val other = SaveFiles(tmp.newFolder("other"))
        other.importFiles(world, listOf(main))
        failed { other.deleteConfirmed(listOf(selected)) }
        selected.file.appendBytes(byteArrayOf(0))
        failed { files.deleteConfirmed(listOf(selected)) }
        files.deleteConfirmed(files.list(world))
        assertTrue(File(tmp.root, "Worlds").list()!!.isEmpty())
        val target = tmp.newFolder("external")
        Files.createSymbolicLink(File(tmp.root, "Players").toPath(), target.toPath())
        failed { files.importFiles(player, listOf(document("Hero.plr", contents(player)))) }
        assertTrue(target.list()!!.isEmpty())
    }

    @Test fun rollsBackInterruptedImportsAndDeletesBeforeReuse() {
        val folder = tmp.newFolder("Worlds")
        val main = File(folder, "Land.wld").apply { writeBytes(contents(world)) }
        val sidecar = File(folder, "Land.twld").apply { writeText("companion") }
        val txn = tmp.newFolder(".individual-save-transaction")
        File(txn, "plan").writeText("delete\nWorlds/Land.wld\nWorlds/Land.twld\n")
        Files.move(main.toPath(), File(txn, "0").toPath())
        files.recover()
        assertArrayEquals(contents(world), main.readBytes())
        assertEquals("companion", sidecar.readText())
        assertTrue(txn.mkdir())
        File(txn, "plan").writeText("import\nWorlds/Land.twld\nWorlds/Land.wld\n")
        Files.move(main.toPath(), File(txn, "1").toPath())
        files.recover()
        assertFalse(main.exists())
        assertFalse(sidecar.exists())
        assertFalse(txn.exists())
    }
}
