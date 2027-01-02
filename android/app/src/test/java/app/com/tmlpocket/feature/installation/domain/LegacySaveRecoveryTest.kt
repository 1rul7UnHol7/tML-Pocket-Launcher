package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacySaveRecoveryTest {
    // Use the real temp root so Windows short names do not look like redirected save paths.
    @get:Rule val tmp = TemporaryFolder(File(requireNotNull(System.getProperty("java.io.tmpdir"))).canonicalFile)
    private val files get() = LegacySaveRecovery(tmp.root)

    @Test fun interruptedMapImportCanRetryAtEveryPublicationStep() {
        val players = tmp.newFolder("Players")
        val maps = players.resolve("Hero")
        val targets = listOf(maps.resolve("1.map"), maps.resolve("1.tmap"), players.resolve("Hero.plr"))
        for (published in -1..targets.size) {
            val txn = files.transaction.toFile()
            assertTrue(txn.mkdir())
            targets.indices.forEach { txn.resolve(it.toString()).writeText("slot $it") }
            txn.resolve("plan").writeText(files.importPlan(targets.map { it.toPath() }))
            if (published >= 0) assertTrue(maps.mkdir())
            for (i in 0 until published) Files.move(txn.resolve(i.toString()).toPath(), targets[i].toPath())
            files.recover()
            files.recover()
            assertFalse(txn.exists())
            assertTrue(players.isDirectory)
            assertFalse(maps.exists())
            assertFalse(targets.last().exists())
        }
    }

    @Test fun rollbackKeepsUnrelatedFilesAndOtherCharacterFolders() {
        val players = tmp.newFolder("Players")
        val other = tmp.newFolder("Players", "Other")
        val maps = tmp.newFolder("Players", "Hero")
        val keep = maps.resolve("other.map").apply { writeText("keep") }
        val imported = maps.resolve("1.map").apply { writeText("import") }
        val txn = tmp.newFolder(".individual-save-transaction")
        txn.resolve("plan").writeText(files.importPlan(listOf(imported.toPath(), players.resolve("Hero.plr").toPath())))
        txn.resolve("1").writeText("staged")
        files.recover()
        assertFalse(imported.exists())
        assertEquals("keep", keep.readText())
        assertTrue(other.isDirectory)
        assertFalse(txn.exists())
    }

    @Test fun unpublishedAndCommittedPlansLeaveLiveFoldersAlone() {
        val maps = tmp.newFolder("Players", "Hero")
        val map = maps.resolve("1.map")
        val plan = files.importPlan(listOf(map.toPath()))
        tmp.newFolder(".individual-save-transaction").resolve("pending").writeText(plan)
        files.recover()
        assertTrue(maps.isDirectory)
        map.writeText("committed")
        tmp.newFolder(".individual-save-complete").resolve("plan").writeText(plan)
        files.recover()
        assertEquals("committed", map.readText())
    }

    @Test fun rollsBackInterruptedImportsAndDeletesBeforeReuse() {
        val folder = tmp.newFolder("Worlds")
        val main = File(folder, "Land.wld").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val sidecar = File(folder, "Land.twld").apply { writeText("companion") }
        val txn = tmp.newFolder(".individual-save-transaction")
        File(txn, "plan").writeText("delete\nWorlds${File.separator}Land.wld\nWorlds${File.separator}Land.twld\n")
        Files.move(main.toPath(), File(txn, "0").toPath())
        files.recover()
        assertArrayEquals(byteArrayOf(1, 2, 3), main.readBytes())
        assertEquals("companion", sidecar.readText())
        assertTrue(txn.mkdir())
        File(txn, "plan").writeText("import\nWorlds${File.separator}Land.twld\nWorlds${File.separator}Land.wld\n")
        Files.move(main.toPath(), File(txn, "1").toPath())
        files.recover()
        assertFalse(main.exists())
        assertFalse(sidecar.exists())
        assertFalse(txn.exists())
    }
}
