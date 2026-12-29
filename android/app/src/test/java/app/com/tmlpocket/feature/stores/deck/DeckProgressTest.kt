package app.com.tmlpocket.feature.stores.deck

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

class DeckProgressTest {
    @Test fun onlineComponentsFollowExtractionOnlyOnSupportedBuilds() {
        assertEquals(listOf(DeckStep.RUNTIME, DeckStep.EXTRACT, DeckStep.ONLINE, DeckStep.CLIENT, DeckStep.OPEN),
            DeckStep.forBuild(true))
        assertEquals(listOf(DeckStep.RUNTIME, DeckStep.EXTRACT, DeckStep.CLIENT, DeckStep.OPEN),
            DeckStep.forBuild(false))
        val state = DeckSetupState(DeckStep.ONLINE, sample = DeckProgress.Sample(4_513_986, 9_027_973, 0, 0))
        assertTrue(state.downloading)
        assertEquals(49, state.percent)
        assertFalse(state.copy(error = "Retry", retry = true).downloading)
    }

    @Test fun percentIsOnlyShownWhileReceivingBytes() {
        fun sample(done: Long, total: Long) = DeckSetupState(sample = DeckProgress.Sample(done, total, 0, 0))
        assertNull(DeckSetupState().percent)
        assertNull(sample(0, 0).percent)
        assertEquals(0, sample(0, 100).percent)
        assertEquals(37, sample(3, 8).percent)
        assertNull(sample(100, 100).percent)
        assertNull(sample(40, 100).copy(error = "Failed", retry = true).percent)
        assertFalse(sample(40, 100).copy(error = "Failed").downloading)
    }

    @Test fun pausedTransferResumesWithoutCountingIdleTime() {
        val meter = DeckProgress { 0 }
        meter.sample(0, 100)
        meter.pause(true)
        val pending = FutureTask { meter.sample(35, 100) }
        val worker = thread(isDaemon = true) { pending.run() }
        try {
            assertThrows(TimeoutException::class.java) { pending.get(100, TimeUnit.MILLISECONDS) }
            meter.pause(false)
            assertEquals(DeckProgress.Sample(35, 100, 0, 0), pending.get(2, TimeUnit.SECONDS))
        } finally {
            worker.interrupt()
        }
    }

    @Test fun downloadSamplesRestartAfterMirrorFallback() {
        var now = 0L
        val meter = DeckProgress { now }
        assertEquals(0L, meter.sample(10, 100)!!.bytesPerSecond)
        now = 200
        assertNull(meter.sample(20, 100))
        now = 1000
        assertEquals(DeckProgress.Sample(40, 100, 30, 2), meter.sample(40, 100))
        assertEquals(0L, meter.sample(0, 100)!!.bytesPerSecond)
        assertEquals(0L, meter.sample(0, 200)!!.bytesPerSecond)
    }
}
