package app.com.tmlpocket.feature.stores.deck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckHandoffTest {
    private val pending = mutableMapOf<Runnable, Long>()
    private val exits = mutableListOf<Any>()
    private val client = Any()
    private val handoff = DeckHandoff<Any>(
        { task, delay -> pending[task] = delay },
        { pending.remove(it) },
        { exits.add(it) },
    )

    @Test fun returningToSteamCancelsShutdownAndSupportsAnotherGame() {
        handoff.retain(client)
        repeat(2) {
            handoff.bind()
            assertTrue(pending.isEmpty())
            assertNull(handoff.reclaim { error("A bound game still owns the client") })
            handoff.unbind()
            val shutdown = pending.keys.single()
            assertEquals(20_000L, pending[shutdown])
            assertSame(client, handoff.reclaim { true })
            assertNull(handoff.active)
            assertTrue(pending.isEmpty())
            handoff.destroy()
            handoff.retain(client)
            shutdown.run()
            assertTrue(exits.isEmpty())
        }
    }

    @Test fun launchCancelledBeforeBindingCanReturnToLibrary() {
        handoff.retain(client)
        assertEquals(180_000L, pending.values.single())
        assertSame(client, handoff.reclaim { true })
        assertTrue(pending.isEmpty())
        assertNull(handoff.reclaim { true })
    }

    @Test fun rebindCancelsExitAndTimedOutShutdownCanBeReclaimed() {
        handoff.retain(client)
        handoff.bind()
        handoff.unbind()
        handoff.bind()
        assertTrue(pending.isEmpty())
        handoff.unbind()
        val shutdown = pending.keys.single()
        shutdown.run()
        shutdown.run()
        assertEquals(listOf(client), exits)
        assertNull(handoff.reclaim { false })
        assertSame(client, handoff.active)
        assertSame(client, handoff.reclaim { true })
    }
}
