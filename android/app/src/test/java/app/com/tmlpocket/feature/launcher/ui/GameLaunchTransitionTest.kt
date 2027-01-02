package app.com.tmlpocket.feature.launcher.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameLaunchTransitionTest {
    private val transition = GameLaunchTransition()

    @Test fun steamReturnKeepsLoadingVisibleUntilFirstGameFrame() = runBlocking {
        val released = CompletableDeferred<Unit>()
        val checked = CompletableDeferred<Unit>()
        val launch = launch(start = CoroutineStart.UNDISPATCHED) {
            transition.prepareSteam {
                released.await()
                assertTrue(transition.active)
                checked.await()
                transition.beginLaunch()
                assertTrue(transition.active)
                assertFalse(transition.cancelSteamCheck())
            }
        }
        assertTrue(transition.active)
        transition.prepareSteam { error("Duplicate Play request") }
        released.complete(Unit)
        checked.complete(Unit)
        launch.join()
        assertTrue(transition.active)
        transition.finish()
        assertFalse(transition.active)
    }

    @Test fun blockedCheckOrWarningReleasesLoadingScreenAndAllowsRetry() = runBlocking {
        transition.prepareSteam { assertTrue(transition.active) }
        assertFalse(transition.active)
        val failure = runCatching { transition.prepareSteam { error("Check failed") } }
        assertEquals("Check failed", failure.exceptionOrNull()?.message)
        assertFalse(transition.active)
        transition.prepareSteam { transition.beginLaunch() }
        assertTrue(transition.active)
    }

    @Test fun backWhileWaitingForSteamCancelsOnlyThePendingLaunch() = runBlocking {
        val launch = launch(start = CoroutineStart.UNDISPATCHED) {
            transition.prepareSteam { awaitCancellation() }
        }
        assertTrue(transition.cancelSteamCheck())
        launch.join()
        assertTrue(launch.isCancelled)
        assertFalse(transition.active)
        assertFalse(transition.cancelSteamCheck())
        transition.beginLaunch()
        transition.prepareSteam { error("Cannot replace an active launch") }
        assertFalse(transition.cancelSteamCheck())
        assertTrue(transition.active)
    }
}
