package app.com.tmlpocket.feature.stores.deck

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckPlayGateTest {
    @Test
    fun shutdownTargetsOnlySteamInTheCurrentGamescopeSession() {
        assertTrue(isSessionClient("10 (steam) S 9 7 7 0", 7))
        assertFalse(isSessionClient("10 (steamwebhelper) S 9 7 7 0", 7))
        assertFalse(isSessionClient("10 (steam) S 9 8 7 0", 7))
        assertFalse(isSessionClient("10 (steam) S 9 7 8 0", 7))
        assertFalse(isSessionClient("10 (steam) S 9 1 1 0", 1))
        assertFalse(isSessionClient("10 (steam) S", 7))
    }

    @Test
    fun onlyTheLocalClientWithTheCurrentSessionCanRequestTml() {
        var loggedIn = false
        val gate = DeckPlayGate("current", 123) { loggedIn }
        val valid = "TML1 1281930 current\n".toByteArray()
        assertFalse(gate.accept(123, valid))
        loggedIn = true
        assertFalse(gate.accept(456, valid))
        assertFalse(gate.accept(123, "TML1 105600 current\n".toByteArray()))
        assertFalse(gate.accept(123, "TML1 1281930 stale\n".toByteArray()))
        assertFalse(gate.accept(123, "TML1 1281930 current -server\n".toByteArray()))
        assertTrue(gate.accept(123, valid))
        assertFalse(gate.accept(123, valid))
        gate.retry()
        loggedIn = false
        assertFalse(gate.accept(123, valid))
        loggedIn = true
        assertTrue(gate.accept(123, valid))
    }
}
