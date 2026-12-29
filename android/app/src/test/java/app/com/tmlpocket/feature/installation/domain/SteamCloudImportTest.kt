package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamCloudImportTest {
    @get:Rule val temp = TemporaryFolder()
    private val data by lazy { temp.newFolder("game") }
    private val cache by lazy { temp.newFolder("cache") }
    private val repository by lazy { SaveBackupRepository(data, temp.newFolder("backups")) { } }
    private val world get() = File(data, "Worlds/One.wld")
    private val companion get() = File(data, "Worlds/One.twld")

    private fun entry(name: String, appId: Int = 1281930, content: String = "new") = JSONObject()
        .put("appId", appId).put("filename", name).put("fileSize", content.length)
        .put("sha", MessageDigest.getInstance("SHA-1").digest(content.toByteArray()).joinToString("") { "%02x".format(it) })

    private fun pair(content: String = "new") = JSONArray()
        .put(entry("cloud/One.wld", content = content))
        .put(entry("cloud/One.twld", content = content))

    private fun seed() {
        world.parentFile!!.mkdirs()
        world.writeText("original")
        companion.writeText("original sidecar")
    }

    private fun assertUntouched() {
        assertEquals("original", world.readText())
        assertEquals("original sidecar", companion.readText())
        assertFalse(File(data, ".save-backup-restore").exists())
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test
    fun conflictingAppsPathsAndPortableAliasesFailBeforeDownloading() {
        seed()
        val other = listOf(
            entry("cloud/One.wld", 105600), entry("elsewhere\\One.wld"), entry("cloud/one.WLD"),
            entry("cloud/One.twld", 105600), entry("elsewhere/One.twld"), entry("cloud/One.wld"),
        )
        for (collision in other) {
            val files = JSONArray().put(entry("cloud/One.wld")).put(collision)
            assertThrows(IllegalStateException::class.java) {
                repository.importCloud(files, cache, { false }) { _, _, _ -> throw AssertionError("unexpected download") }
            }
        }
        assertFalse(File(data, "CloudBackups").exists())
        assertUntouched()
    }

    @Test
    fun failedCompanionAndCancellationLeaveBothOriginalsInPlace() {
        seed()
        for (failure in listOf(IOException("offline"), InterruptedIOException("cancelled"))) {
            val error = assertThrows(IOException::class.java) {
                repository.importCloud(pair(), cache, { false }) { i, _, target ->
                    if (i == 1) throw failure
                    target.writeText("new")
                }
            }
            assertEquals(failure, error)
            assertUntouched()
        }
        assertFalse(File(data, "CloudBackups").exists())
    }

    @Test
    fun truncatedOrWrongDigestCannotPublish() {
        seed()
        for (bytes in listOf("", "ne", "bad")) {
            assertThrows(IllegalStateException::class.java) {
                repository.importCloud(pair(), cache, { false }) { i, _, target ->
                    target.writeText(if (i == 0) "new" else bytes)
                }
            }
            assertUntouched()
        }
    }

    @Test
    fun repeatedImportsPreserveDistinctBackupsAndUnrelatedFiles() {
        seed()
        val map = File(data, "Players/Ada/42.map")
        map.parentFile!!.mkdirs()
        map.writeText("unchanged")
        fun publish(text: String): File {
            val result = repository.importCloud(pair(text), cache, { false }) { _, _, target -> target.writeText(text) }
            assertEquals(2, result.getInt("imported"))
            assertEquals(2, result.getInt("backedUp"))
            return File(result.getString("backupDir"))
        }
        val first = publish("new")
        val second = publish("next")
        assertNotEquals(first, second)
        assertEquals("original", File(first, "Worlds/One.wld").readText())
        assertEquals("original sidecar", File(first, "Worlds/One.twld").readText())
        assertEquals("new", File(second, "Worlds/One.wld").readText())
        assertEquals("new", File(second, "Worlds/One.twld").readText())
        assertEquals("next", world.readText())
        assertEquals("next", companion.readText())
        assertEquals("unchanged", map.readText())
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test
    fun rollbackAfterFirstTreeSwitchRestoresBothFamilies() {
        seed()
        val player = File(data, "Players/Ada.plr")
        player.parentFile!!.mkdirs()
        player.writeText("old player")
        val files = pair().put(entry("Players/Ada.plr"))
        assertThrows(CancellationException::class.java) {
            repository.importCloud(files, cache, {
                player.isFile && player.readText() == "new"
            }) { _, _, target -> target.writeText("new") }
        }
        repository.recover()
        assertEquals("old player", player.readText())
        assertUntouched()
    }

    @Test
    fun incompleteSelectionsCannotMixWithLocalCompanions() {
        seed()
        for (name in listOf("One.wld", "One.twld")) {
            assertThrows(IllegalStateException::class.java) {
                repository.importCloud(JSONArray().put(entry(name)), cache, { false }) { _, _, file ->
                    file.writeText("new")
                }
            }
            assertUntouched()
        }
    }

    @Test
    fun sameStemPlayerAndWorldCanBeImportedTogetherWithoutExistingFiles() {
        val files = pair().put(entry("Players/One.plr", 105600).apply { remove("sha") })
        val result = repository.importCloud(files, cache, { false }) { _, _, target -> target.writeText("new") }
        assertEquals(3, result.getInt("imported"))
        assertEquals(0, result.getInt("backedUp"))
        assertEquals("", result.getString("backupDir"))
        assertEquals("new", File(data, "Players/One.plr").readText())
        assertEquals("new", world.readText())
        assertEquals("new", companion.readText())
    }
}
