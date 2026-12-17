package app.com.tmlpocket.core.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class AndroidBridgeClipboardTest {
    @Test
    fun runsDirectlyWhenAlreadyOnDispatcherThread() {
        var posted = false
        val value = runOnDispatcherBlocking(
            isOnDispatcher = true,
            post = {
                posted = true
                true
            },
        ) { "direct-clip" }

        assertEquals("direct-clip", value)
        assertFalse(posted)
    }

    @Test
    fun dispatchesToUiThreadAndReturnsResult() {
        var ranOnWorker = false
        val value = runOnDispatcherBlocking(
            isOnDispatcher = false,
            post = { runnable ->
                thread(start = true) {
                    ranOnWorker = true
                    runnable.run()
                }
                true
            },
        ) { "posted-clip" }

        assertEquals("posted-clip", value)
        assertTrue(ranOnWorker)
    }

    @Test
    fun returnsNullOnPostFailureTimeoutOrException() {
        assertNull(
            runOnDispatcherBlocking<String>(
                isOnDispatcher = false,
                post = { false },
            ) { "unreachable" },
        )

        assertNull(
            runOnDispatcherBlocking<String>(
                isOnDispatcher = false,
                post = { true }, // Never runs the runnable -> hits timeout
                timeoutMs = 25L,
            ) { "timeout" },
        )

        assertNull(
            runOnDispatcherBlocking<String>(
                isOnDispatcher = true,
                post = { true },
            ) { throw SecurityException("denied") },
        )
    }
}
