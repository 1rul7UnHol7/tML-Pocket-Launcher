package app.com.tmlpocket.feature.installation.domain

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveBackupMergeTest {
    // Use the real temp root so Windows short names do not look like redirected save paths.
    @get:Rule val temp = TemporaryFolder(File(requireNotNull(System.getProperty("java.io.tmpdir"))).canonicalFile)
    private val data by lazy { temp.newFolder("game") }
    private val backups by lazy { temp.newFolder("backups") }
    private val repo by lazy { SaveBackupRepository(data, backups) { } }
    private val player = "Players/One.plr"
    private val world = "Worlds/One.wld"
    private val playerMod = "Players/One.tplr"
    private val worldMod = "Worlds/One.twld"

    private fun seed(vararg paths: String) {
        for (path in paths) File(data, path).apply {
            parentFile!!.mkdirs()
            writeText("old $path")
        }
    }

    private fun archive(vararg paths: String) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { zip ->
            for (path in paths) {
                zip.putNextEntry(ZipEntry("wrapped/$path"))
                zip.write("new $path".toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray().inputStream()

    private fun original(vararg paths: String) {
        for (path in paths) assertEquals("old $path", File(data, path).readText())
        assertFalse(File(data, ".save-backup-restore").exists())
    }

    @Test
    fun vanillaZipReplacesBothFamiliesAndOriginalsCanBeRestored() {
        val other = arrayOf("Players/One/42.map", "Players/Other.tplr", "Worlds/Other.wld", "$playerMod.bak")
        seed(player, playerMod, world, worldMod, *other)
        assertEquals(2, repo.importCurrent(archive(world, player)))
        for (path in listOf(player, world)) assertEquals("new $path", File(data, path).readText())
        for (path in listOf(playerMod, worldMod)) assertFalse(File(data, path).exists())
        original(*other)
        assertEquals(1, repo.list().length())
        repo.restore(repo.list().getJSONObject(0).getString("id"))
        original(player, playerMod, world, worldMod, *other)
    }

    @Test
    fun directorySelectionKeepsAnImportedPairAndIsolatesBackupGenerations() {
        seed(player, playerMod, "$player.bak", "$playerMod.bak", "$playerMod.bak2", world, worldMod)
        val folder = temp.newFolder("Players")
        for (path in listOf(playerMod, player, "$player.bak")) {
            File(folder, File(path).name).writeText("new $path")
        }
        assertEquals(3, repo.importSelection(listOf(folder)))
        assertFalse(File(data, "$playerMod.bak").exists())
        original("$playerMod.bak2", world, worldMod)
        assertEquals("new $playerMod", File(data, playerMod).readText())
        assertEquals("new $player", File(data, player).readText())
        repo.restore(repo.list().getJSONObject(0).getString("id"))
        original(player, playerMod, "$player.bak", "$playerMod.bak")
    }

    @Test
    fun sidecarAloneCannotAttachToAnExistingPrimary() {
        seed(player, world, worldMod)
        for (path in listOf(playerMod, worldMod)) {
            assertThrows(IllegalStateException::class.java) { repo.importCurrent(archive(path)) }
            original(player, world, worldMod)
            assertFalse(File(data, playerMod).exists())
        }
    }

    @Test
    fun newFilesNeedNoBackupAndStaleOrphanIsRecoverable() {
        seed("Players/One.TPLR", world)
        repo.importCurrent(archive("Players/Other.plr"))
        assertEquals(0, repo.list().length())
        repo.importCurrent(archive(player))
        assertFalse(File(data, "Players/One.TPLR").exists())
        repo.restore(repo.list().getJSONObject(0).getString("id"))
        original("Players/One.TPLR", world)
        assertFalse(File(data, player).exists())
    }

    @Test
    fun cancellationAfterFirstSwitchRollsBackBothPairs() {
        seed(player, playerMod, world, worldMod)
        assertThrows(CancellationException::class.java) {
            repo.importCurrent(archive(player, world)) {
                File(data, player).takeIf { it.isFile }?.readText() == "new $player"
            }
        }
        original(player, playerMod, world, worldMod)
    }

    @Test
    fun unselectedCloudCompanionCannotBeDroppedByAMerge() {
        seed("Players/ONE.TPLR")
        val files = org.json.JSONArray().put(org.json.JSONObject()
            .put("filename", "One.plr").put("appId", 105600).put("fileSize", 3))
        assertThrows(IllegalStateException::class.java) {
            repo.importCloud(files, temp.newFolder("cache"), { false }) { _, _, target -> target.writeText("new") }
        }
        original("Players/ONE.TPLR")
        assertFalse(File(data, player).exists())
    }

    @Test
    fun failedSafetyBackupCannotPublish() {
        seed(player, playerMod)
        val broken = SaveBackupRepository(data, backups) { path ->
            if (path == backups.toPath()) throw java.io.IOException("disk full")
        }
        assertThrows(IllegalStateException::class.java) { broken.importCurrent(archive(player)) }
        original(player, playerMod)
    }
}
