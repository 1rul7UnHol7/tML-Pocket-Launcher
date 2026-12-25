package app.com.tmlpocket.core.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidBridgeGameStateTest {
    @Test
    fun clearsModLoadingOnExplicitContentExit() {
        val flags = GameStateFlags()
        assertTrue(flags.applySetGameState(1, AndroidBridge.GAME_STATE_CONTENT))
        assertTrue(flags.modLoading)
        assertTrue(flags.isLoading)

        assertTrue(flags.applySetGameState(0, AndroidBridge.GAME_STATE_CONTENT))
        assertFalse(flags.modLoading)
        assertFalse(flags.isLoading)
    }

    @Test
    fun defensivelyClearsModLoadingWhenGameplayExitArrivesDirectly() {
        val flags = GameStateFlags()
        flags.applySetGameState(1, AndroidBridge.GAME_STATE_CONTENT)
        assertTrue(flags.modLoading)

        val notify = flags.applySetGameState(0, AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE)
        assertTrue(notify)
        assertFalse(flags.modLoading)
        assertFalse(flags.managedLoading)
        assertFalse(flags.isLoading)
        assertEquals(AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE, flags.currentGameMode)
    }

    @Test
    fun preservesLoadingWhileWorldLoadIsStillActiveAfterModLoadExit() {
        val flags = GameStateFlags()
        flags.applySetGameState(1, AndroidBridge.GAME_STATE_CONTENT)
        assertFalse(flags.applySetGameState(1, AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE))
        assertTrue(flags.modLoading)
        assertTrue(flags.managedLoading)
        assertTrue(flags.isLoading)

        assertTrue(flags.applySetGameState(0, AndroidBridge.GAME_STATE_CONTENT))
        assertFalse(flags.modLoading)
        assertTrue(flags.isLoading)

        assertFalse(flags.applySetGameState(0, AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE))
        assertFalse(flags.isLoading)
    }
}
