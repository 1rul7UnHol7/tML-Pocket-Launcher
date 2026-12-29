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
        assertEquals(AndroidBridge.GAME_STATE_CONTENT, flags.effectiveGameMode)

        assertTrue(flags.applySetGameState(0, AndroidBridge.GAME_STATE_CONTENT))
        assertFalse(flags.modLoading)
        assertFalse(flags.isLoading)
        assertEquals(AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE, flags.effectiveGameMode)
    }

    @Test
    fun nestedManagedLoadExitDoesNotPrematurelyClearModLoading() {
        val flags = GameStateFlags()
        assertTrue(flags.applySetGameState(1, AndroidBridge.GAME_STATE_CONTENT))
        assertFalse(flags.applySetGameState(1, AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE))
        assertEquals(AndroidBridge.GAME_STATE_CONTENT, flags.effectiveGameMode)

        // ModContent.Load exits while outer ModLoader.Load is still running.
        assertFalse(flags.applySetGameState(0, AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE))
        assertTrue(flags.modLoading)
        assertFalse(flags.managedLoading)
        assertTrue(flags.isLoading)
        assertEquals(AndroidBridge.GAME_STATE_CONTENT, flags.effectiveGameMode)

        assertTrue(flags.applySetGameState(0, AndroidBridge.GAME_STATE_CONTENT))
        assertFalse(flags.modLoading)
        assertFalse(flags.isLoading)
        assertEquals(AndroidBridge.GAME_STATE_GAMEPLAY_INTERRUPTIBLE, flags.effectiveGameMode)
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
