package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveBackupRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun backupAndRestoreFlushDirectoriesWithoutReplacingUnrelatedUserData() {
        val data = temporary.newFolder("data")
        val backups = temporary.newFolder("backups")
        val player = File(data, "Players/Player.plr").apply { parentFile!!.mkdirs(); writeText("original") }
        val other = File(data, "preferences.json").apply { writeText("unchanged") }
        val flushed = mutableSetOf<File>()
        val repository = SaveBackupRepository(data, backups) { directory ->
            assertTrue(Files.isDirectory(directory))
            flushed.add(directory.toFile().canonicalFile)
        }
        val id = repository.create().getString("id")
        assertTrue(backups.canonicalFile in flushed)
        player.writeText("newer")
        repository.restore(id)
        assertEquals("original", player.readText())
        assertEquals("unchanged", other.readText())
        assertTrue(data.canonicalFile in flushed)
    }

    @Test fun directorySyncFailureIsReportedAndPreservesLiveSaves() {
        val data = temporary.newFolder("data")
        val player = File(data, "Players/Player.plr").apply { parentFile!!.mkdirs(); writeText("original") }
        val failure = IOException("simulated sync failure")
        val repository = SaveBackupRepository(data, temporary.newFolder("backups")) { throw failure }
        val error = assertThrows(IllegalStateException::class.java) { repository.create() }
        assertSame(failure, error.cause)
        assertEquals("original", player.readText())
    }

    @Test fun rejectsLinkedArchivesAndNestedSaveFilesWithoutChangingLiveData() {
        val folder = temporary.root.toPath().toRealPath()
        val data = Files.createDirectory(folder.resolve("live"))
        val player = Files.createDirectories(data.resolve("Players")).resolve("test.plr")
        Files.writeString(player, "backup")
        val repository = SaveBackupRepository(data.toFile(), temporary.newFolder("backups")) { check(Files.isDirectory(it)) }
        val archive = repository.archive(repository.create().getString("id"))
        val otherData = temporary.newFolder("other")
        File(otherData, "Worlds/test.wld").apply { parentFile!!.mkdirs(); writeText("other") }
        val other = SaveBackupRepository(otherData, temporary.newFolder("other-backups")) { check(Files.isDirectory(it)) }
        val valid = other.archive(other.create().getString("id"))
        Files.writeString(player, "live")
        val loose = Files.writeString(folder.resolve("outside.txt"), "outside")
        val source = Files.createDirectories(folder.resolve("incoming/Players"))
        val link = folder.resolve("linked.zip")
        try {
            Files.createSymbolicLink(link, archive.toPath())
        } catch (denied: java.nio.file.FileSystemException) {
            if (File.separatorChar != '\\') throw denied
            org.junit.Assume.assumeNoException("Windows must allow symbolic link creation", denied)
        }
        val nested = Files.createSymbolicLink(source.resolve("linked.map"), loose)
        try {
            for (selected in listOf(link, source)) {
                assertThrows(IllegalStateException::class.java) {
                    repository.importSelection(listOf(valid, selected.toFile()))
                }
                assertEquals("live", Files.readString(player))
                assertFalse(Files.exists(data.resolve("Worlds/test.wld")))
                assertEquals("outside", Files.readString(loose))
                assertFalse(Files.exists(data.resolve(".save-backup-restore")))
            }
        } finally {
            Files.deleteIfExists(nested)
            Files.deleteIfExists(link)
        }
    }
}
