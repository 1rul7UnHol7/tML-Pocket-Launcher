package app.com.tmlpocket.feature.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameBackGestureTest {
    private val scheduled = mutableListOf<Runnable>()
    private val actions = mutableListOf<String>()
    private val gesture = GameBackGesture(
        schedule = { scheduled.add(it) },
        remove = { scheduled.remove(it) },
        onSingle = { actions.add("back") },
        onDouble = { actions.add("toggle") },
    )

    @Test fun singleBackWaitsForTheDoubleTapWindowAndFiresOnce() {
        gesture.press()
        assertTrue(actions.isEmpty())
        val timeout = scheduled.removeAt(0)
        timeout.run()
        timeout.run()
        assertEquals(listOf("back"), actions)
    }

    @Test fun doubleBackOnlyTogglesTheFloatingButton() {
        gesture.press()
        val stale = scheduled.single()
        gesture.press()
        assertTrue(scheduled.isEmpty())
        stale.run()
        assertEquals(listOf("toggle"), actions)
    }

    @Test fun separatePressesEachReachTheGame() {
        repeat(2) {
            gesture.press()
            scheduled.removeAt(0).run()
        }
        assertEquals(listOf("back", "back"), actions)
    }

    @Test fun thirdPressStartsANewGesture() {
        repeat(3) { gesture.press() }
        scheduled.single().run()
        assertEquals(listOf("toggle", "back"), actions)
    }

    @Test fun losingFocusCancelsTheOldPressWithoutConsumingTheNextOne() {
        gesture.press()
        val stale = scheduled.single()
        gesture.cancel()
        gesture.cancel()
        assertTrue(scheduled.isEmpty())
        gesture.press()
        stale.run()
        assertTrue(actions.isEmpty())
        scheduled.single().run()
        assertEquals(listOf("back"), actions)
    }
}
