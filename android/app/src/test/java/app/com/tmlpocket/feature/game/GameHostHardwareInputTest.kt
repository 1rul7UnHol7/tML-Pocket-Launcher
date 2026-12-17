package app.com.tmlpocket.feature.game

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameHostHardwareInputTest {
    @Test fun ignoresMediaHeadsetAndSystemKeyCodesForHardwareKbm() {
        val ignored = listOf(
            KeyEvent.KEYCODE_UNKNOWN,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_POWER,
        )
        for (code in ignored) {
            assertTrue("Expected keyCode=$code to be ignored", GameHostActivity.isIgnoredHardwareKeyCode(code))
        }

        val physicalTyping = listOf(
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_S,
            KeyEvent.KEYCODE_D,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_1,
        )
        for (code in physicalTyping) {
            assertFalse("Expected keyCode=$code to remain eligible", GameHostActivity.isIgnoredHardwareKeyCode(code))
        }
    }

    @Test fun edgeTapClearsHardwareModeWhileEdgeSwipeDoesNot() {
        assertTrue(GameHostActivity.shouldClearHardwareOnEdgeTapUp(10f, 10f, 14f, 12f, 20f))
        assertTrue(GameHostActivity.shouldClearHardwareOnEdgeTapUp(10f, 10f, 30f, 10f, 20f))
        assertFalse(GameHostActivity.shouldClearHardwareOnEdgeTapUp(10f, 10f, 45f, 10f, 20f))
        assertFalse(GameHostActivity.shouldClearHardwareOnEdgeTapUp(10f, 10f, 10f, 80f, 20f))
    }

    @Test fun highRefreshPrefers120HzHarmonicForSixtyFpsCap() {
        assertEquals(120f, GameHostActivity.selectPreferredRefreshRate(listOf(60f, 120f, 144f), 60))
        assertEquals(120f, GameHostActivity.selectPreferredRefreshRate(listOf(60f, 120f), 60))
        assertEquals(60f, GameHostActivity.selectPreferredRefreshRate(listOf(60f, 90f), 60))
        assertEquals(120f, GameHostActivity.selectPreferredRefreshRate(listOf(60f, 120f, 144f), 120))
        assertEquals(144f, GameHostActivity.selectPreferredRefreshRate(listOf(60f, 120f, 144f), 0))
    }
}
