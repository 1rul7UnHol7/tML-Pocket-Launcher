package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamClientTransactionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val base get() = tmp.root.resolve("steam-online")
    private val client get() = base.resolve("Steam")
    private val stage get() = base.resolve("unpacked")
    private val tx get() = SteamClientTransaction(client)

    private fun prepare(root: File, version: String) {
        root.resolve("package").mkdirs()
        root.resolve("package/deck-pocket-version").writeText(version)
        root.resolve("steamrtarm64").mkdirs()
        for (name in listOf("steam", "steamwebhelper")) root.resolve("steamrtarm64/$name").writeText(version)
    }

    @Test fun updateAndRollbackPreserveAccountsGamesAndSaves() {
        prepare(stage, "1")
        val notices = listOf("ThirdPartyLegalNotices-Chromium.html", "ThirdPartyLegalNotices.css",
            "ThirdPartyLegalNotices.doc", "ThirdPartyLegalNotices.html")
        notices.forEach { stage.resolve(it).writeText("old") }
        tx.publish(stage)
        val user = listOf("config/loginusers.vdf", "userdata/save", "steamapps/common/game", "steam.cfg",
            "compatibilitytools.d/tool", "package/other").map {
            client.resolve(it).apply { parentFile!!.mkdirs(); writeText("keep") }
        }
        prepare(stage, "2")
        notices.forEach { stage.resolve(it).writeText("new") }
        tx.publish(stage)
        assertTrue(notices.all { client.resolve(it).readText() == "new" })
        assertEquals("2", tx.version())
        assertEquals("1", tx.version(tx.previous))
        tx.rollback()
        assertEquals("1", tx.version())
        assertEquals("2", tx.version(tx.previous))
        assertEquals("1", client.resolve("steamrtarm64/steam").readText())
        assertTrue(notices.all { client.resolve(it).readText() == "old" })
        assertTrue(user.all { it.readText() == "keep" })
    }

    @Test fun refusedStageCannotReplaceGamesOrBreakLiveVersion() {
        prepare(client, "1")
        prepare(stage, "2")
        stage.resolve("steamapps").mkdir()
        assertThrows(IllegalStateException::class.java) { tx.publish(stage) }
        assertEquals("1", tx.version())
        assertFalse(tx.pending())
        stage.resolve("steamapps").delete()
        stage.resolve("steamrtarm64/steam").delete()
        assertThrows(IllegalStateException::class.java) { tx.publish(stage) }
        assertEquals("1", tx.version())
    }

    @Test fun interruptedSwitchRevertsBothBeforeAndDuringPublish() {
        prepare(client, "1")
        prepare(stage, "2")
        val journal = base.resolve("switching")
        journal.mkdir()
        Files.move(client.resolve("steamrtarm64").toPath(), journal.resolve("steamrtarm64").toPath())
        tx.recover()
        assertEquals("1", client.resolve("steamrtarm64/steam").readText())
        Files.move(client.toPath(), journal.toPath())
        client.mkdir()
        journal.resolve(".publishing").createNewFile()
        Files.move(stage.resolve("steamrtarm64").toPath(), client.resolve("steamrtarm64").toPath())
        repeat(2) { tx.recover() }
        assertEquals("1", tx.version())
        assertEquals("2", stage.resolve("steamrtarm64/steam").readText())
        assertFalse(tx.pending())
    }

    @Test fun committedSwitchFinishesBackupAfterRestart() {
        prepare(client, "3")
        prepare(tx.previous, "1")
        prepare(base.resolve("committed"), "2")
        tx.recover()
        assertEquals("3", tx.version())
        assertEquals("2", tx.version(tx.previous))
    }

    @Test fun cleanupOnlyTouchesDownloadsAndRequiresExclusiveAccess() {
        prepare(client, "1")
        val cache = tmp.newFolder("cache")
        val disk = DeckStorage(tmp.root, cache)
        base.resolve("packages").mkdir()
        base.resolve("packages/chunk").writeText("123")
        cache.resolve("deck-runtime").mkdir()
        cache.resolve("deck-runtime/temp").writeText("12")
        val keep = client.resolve("steamapps/large").apply { parentFile!!.mkdirs(); writeText("game") }
        val save = tmp.root.resolve("steam-home/save").apply { parentFile!!.mkdirs(); writeText("keep") }
        withDeckLock(tmp.root) {
            assertThrows(DeckBusy::class.java) { withDeckLock(tmp.root) { disk.clearDownloads() } }
            assertEquals(5L, disk.usage().cache)
            assertEquals(3L, disk.usage().client)
            disk.clearDownloads()
        }
        assertEquals(0L, withDeckLock(tmp.root) { disk.usage().cache })
        assertEquals("game", keep.readText())
        assertEquals("keep", save.readText())
    }
}
