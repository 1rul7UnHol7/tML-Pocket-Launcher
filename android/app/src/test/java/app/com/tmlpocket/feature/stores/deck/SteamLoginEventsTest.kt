package app.com.tmlpocket.feature.stores.deck

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamLoginEventsTest {
    @get:Rule val folder = TemporaryFolder()

    private val prefix = "[2026-12-26 08:00:00] [ WaitingForCredentials ] "
    private val success = prefix + "Received logon success response\r\n"

    @Test
    fun loginScreenAndPreviousSessionCannotAuthorizePlay() {
        val file = folder.newFile().apply { writeText(success) }
        val login = SteamLoginEvents(file)
        assertFalse(login.isLoggedIn())
        file.appendText("[2026-12-26 08:00:00] [ None ] SetLoginState: WaitingForCredentials - OK\n")
        file.appendText(prefix + "UI Request: connect\n")
        assertFalse(login.isLoggedIn())
        file.appendText(prefix + "Received logon failure response\n")
        assertFalse(login.isLoggedIn())
        file.appendText(success.trimEnd())
        assertFalse(login.isLoggedIn())
        file.appendText("\r\n")
        assertTrue(login.isLoggedIn())
        assertTrue(login.isLoggedIn())
    }

    @Test
    fun signOutAndClientRestartInvalidatePendingHandoff() {
        val file = folder.root.resolve("steamui_login.txt")
        val login = SteamLoginEvents(file)
        assertFalse(login.isLoggedIn())
        for (event in listOf(
            "UI Request: sign out and restart", "UI Request: restart to user chooser",
            "UI Request: cancel login", "UI Request: go offline",
            "SetLoginState: WaitingForCredentials - OK", "Received logon failure response",
        )) {
            file.appendText(success)
            assertTrue(login.isLoggedIn())
            file.appendText(prefix + event + "\n")
            assertFalse(event, login.isLoggedIn())
        }
        file.appendText(success + "[2026-12-26 08:00:00] Client version: 0\n")
        assertFalse(login.isLoggedIn())
        file.appendText(success)
        assertTrue(login.isLoggedIn())
        file.delete()
        assertFalse(login.isLoggedIn())
    }
}
