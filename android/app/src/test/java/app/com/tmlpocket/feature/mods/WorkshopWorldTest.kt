package app.com.tmlpocket.feature.mods

import app.com.tmlpocket.core.localization.localeFixture
import app.com.tmlpocket.feature.installation.domain.SaveBackupRepository
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkshopWorldTest {
    @get:Rule val temp = TemporaryFolder()

    private fun archive(vararg files: Pair<String, String>, type: String = "World"): File {
        val archive = temp.newFile()
        ZipOutputStream(archive.outputStream()).use { zip ->
            fun add(name: String, value: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
            add("workshop.json", """{"ContentType":"$type"}""")
            files.forEach { (name, value) -> add(name, value) }
        }
        return archive
    }

    private fun install(data: File, archive: File, title: String = "One", sync: (Path) -> Unit = {}) {
        val saves = SaveBackupRepository(data, File(temp.root, "backups"), sync)
        val installer = WorkshopContentInstaller(data, { error("Unexpected mod install") }, saves::importWorkshopWorld)
        installer.install(WorkshopContentInstaller.TERRARIA_APP_ID, "42", title, archive)
    }

    private fun File.world(name: String) = resolve("Worlds/$name")
    private fun File.seedProgress() {
        resolve("Worlds").mkdirs()
        world("One [42].wld").writeText("played")
        world("One [42].twld").writeText("played-sidecar")
    }

    private fun File.assertProgress() {
        assertEquals("played", world("One [42].wld").readText())
        assertEquals("played-sidecar", world("One [42].twld").readText())
    }

    @Test
    fun reDownloadCreatesSeparateCopiesAndKeepsWorkshopId() {
        val data = temp.newFolder()
        val payload = archive("world.wld" to "fresh", "world.twld" to "fresh-sidecar")
        install(data, payload)
        data.seedProgress()
        install(data, payload)
        install(data, archive("world.wld" to "vanilla"))
        data.assertProgress()
        assertEquals("fresh", data.world("One (2) [42].wld").readText())
        assertEquals("fresh-sidecar", data.world("One (2) [42].twld").readText())
        assertEquals("vanilla", data.world("One (3) [42].wld").readText())
        assertFalse(data.world("One (3) [42].twld").exists())
        assertEquals(5, data.resolve("Worlds").list()!!.size)
        assertTrue(data.world("One [42].wld").delete())
        assertEquals(setOf("42"), WorkshopContentInstaller.installedResourceIds(data, worlds = true))
    }

    @Test
    fun companionAndBackupAliasesReserveTheirStems() {
        val data = temp.newFolder()
        data.resolve("Worlds").mkdir()
        val sidecar = data.world("CAFE\u0301 [42].TWLD").apply { writeText("keep") }
        val backup = data.world("Café (2) [42].wld.bak").apply { writeText("backup") }
        val secondBackup = data.world("Café (3) [42].twld.bak2").apply { writeText("older") }
        install(data, archive("New.WLD" to "new", "New.TWLD" to "paired"), "Café")
        assertEquals("keep", sidecar.readText())
        assertEquals("backup", backup.readText())
        assertEquals("older", secondBackup.readText())
        assertEquals("new", data.world("Café (4) [42].wld").readText())
        assertEquals("paired", data.world("Café (4) [42].twld").readText())
    }

    @Test
    fun restartRollsBackEachUncommittedBoundaryAndKeepsCommittedPair() {
        val payload = archive("world.wld" to "new", "world.twld" to "new-sidecar")
        val transaction = ".individual-save-transaction"
        val completed = ".individual-save-complete"
        for (phase in 0..3) {
            val data = temp.newFolder()
            val restart = temp.newFolder()
            data.seedProgress()
            var captured = false
            val interrupt = { _: Path ->
                val current = when {
                    data.resolve(completed).isDirectory -> 3
                    !data.resolve("$transaction/plan").isFile -> -1
                    data.world("One (2) [42].wld").isFile -> 2
                    data.world("One (2) [42].twld").isFile -> 1
                    else -> 0
                }
                if (!captured && current == phase) {
                    captured = true
                    // Preserve the exact disk state for a fresh repository before in-process cleanup.
                    for (name in listOf("Worlds", transaction, completed)) {
                        val source = data.resolve(name)
                        if (source.exists()) source.copyRecursively(restart.resolve(name))
                    }
                    if (phase < 3) throw IOException("interrupted at phase $phase")
                }
            }
            if (phase == 3) install(data, payload, sync = interrupt)
            else assertThrows(IllegalStateException::class.java) { install(data, payload, sync = interrupt) }
            assertTrue("Missing snapshot at phase $phase", captured)
            val repo = SaveBackupRepository(restart, temp.newFolder()) { }
            repeat(2) { repo.recover() }
            for (root in listOf(data, restart)) {
                root.assertProgress()
                assertFalse(root.resolve(transaction).exists())
                assertFalse(root.resolve(completed).exists())
                if (phase == 3) {
                    assertEquals("new", root.world("One (2) [42].wld").readText())
                    assertEquals("new-sidecar", root.world("One (2) [42].twld").readText())
                } else {
                    assertEquals(2, root.resolve("Worlds").list()!!.size)
                }
            }
            if (phase < 3) {
                install(restart, payload)
                assertEquals("new", restart.world("One (2) [42].wld").readText())
            }
        }
    }

    @Test
    fun invalidOrEmptyCompanionsCannotPublishAPartialWorld() {
        val data = temp.newFolder()
        data.seedProgress()
        for (companion in listOf("bad.twld" to "wrong", "world.twld" to "")) {
            val payload = archive("world.wld" to "new", companion)
            assertThrows(Exception::class.java) { install(data, payload) }
            data.assertProgress()
            assertEquals(2, data.resolve("Worlds").list()!!.size)
            assertFalse(data.resolve(".individual-save-transaction").exists())
        }
    }

    @Test
    fun longTitlesLeaveSpaceForTheWorkshopIdAndGameBackups() {
        val data = temp.newFolder()
        val title = localeFixture("worldChar").repeat(100)
        val payload = archive("world.wld" to "fresh", "world.twld" to "companion")
        repeat(2) { install(data, payload, title) }
        val files = data.resolve("Worlds").listFiles()!!
        assertEquals(4, files.size)
        for (file in files) {
            assertTrue(file.nameWithoutExtension.endsWith(" [42]"))
            assertTrue((file.name + ".bak2").toByteArray().size <= 255)
        }
    }

    @Test
    fun resourcePackUpdatesStillReplaceOnlyThePack() {
        val data = temp.newFolder()
        data.seedProgress()
        for (version in listOf("original", "updated")) {
            install(data, archive("pack.json" to version, type = "ResourcePack"))
        }
        assertEquals("updated", data.resolve("ResourcePacks/One [42]/pack.json").readText())
        assertEquals(1, data.resolve("ResourcePacks").list()!!.size)
        data.assertProgress()
    }
}
