package app.com.tmlpocket.feature.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherRenderStateTest {
    private val transitions = mutableListOf<Boolean>()
    private val state = LauncherRenderState { transitions += it }

    @Test
    fun updatesBeforeResumeCannotStartRendering() {
        state.ownsScreen = true
        assertTrue(state.paused)
        assertTrue(transitions.isEmpty())
        state.resumed = true
        assertFalse(state.paused)
        assertEquals(listOf(false), transitions)
    }

    @Test
    fun progressAndOwnershipChangesWhilePausedWaitForResume() {
        state.resumed = true
        state.ownsScreen = true
        state.resumed = false
        repeat(120) {
            state.ownsScreen = true
            assertTrue(state.paused)
        }
        state.ownsScreen = false
        state.ownsScreen = true
        assertEquals(listOf(false, true), transitions)

        state.resumed = true
        state.ownsScreen = true
        assertFalse(state.paused)
        assertEquals(listOf(false, true, false), transitions)
    }

    @Test
    fun resumeWithComposeOnTopDoesNotWakeRust() {
        state.resumed = true
        assertTrue(state.paused)
        state.ownsScreen = true
        state.resumed = false
        state.ownsScreen = false
        state.resumed = true
        assertTrue(state.paused)
        assertEquals(listOf(false, true), transitions)

        state.ownsScreen = true
        state.ownsScreen = false
        assertEquals(listOf(false, true, false, true), transitions)
    }
}
