package app.com.tmlpocket.feature.game

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupStageJournalTest {
    @Test fun slowStorageDoesNotBlockTheProducerOrQueueEveryDetail() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writes = CopyOnWriteArrayList<String>()
        val journal = StartupStageJournal("test") { detail ->
            if (detail == "initial") {
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            writes.add(detail)
        }
        try {
            journal.record("initial")
            assertTrue(started.await(5, TimeUnit.SECONDS))
            repeat(1000) { journal.record("mod $it") }
        } finally {
            release.countDown()
            journal.close()
        }
        assertEquals(listOf("initial", "mod 999"), writes)
    }

    @Test fun flushKeepsReloadsWorkingAndCloseRejectsLateProgress() {
        val writes = CopyOnWriteArrayList<String>()
        val journal = StartupStageJournal("test") { writes.add(it) }
        journal.record("loading")
        journal.flush()
        repeat(100) { journal.record("loading") }
        journal.flush()
        journal.record("reload")
        journal.close()
        journal.record("late")
        journal.close()
        assertEquals(listOf("loading", "reload"), writes)
    }

    @Test fun trailingUpdatePersistsWithoutAnotherCallback() {
        val trailing = CountDownLatch(1)
        val journal = StartupStageJournal("test") { if (it == "last") trailing.countDown() }
        try {
            journal.record("first")
            journal.flush()
            journal.record("last")
            assertTrue(trailing.await(5, TimeUnit.SECONDS))
        } finally {
            journal.close()
        }
    }

    @Test fun failedWriteIsRetriedAndOnlyTheStoredPrefixMatters() {
        val attempted = CountDownLatch(1)
        val writes = CopyOnWriteArrayList<String>()
        val journal = StartupStageJournal("test") { detail ->
            if (attempted.count > 0) {
                attempted.countDown()
                throw IOException("fixture")
            }
            writes.add(detail)
        }
        val prefix = "x".repeat(2000)
        try {
            journal.record(prefix + "a")
            assertTrue(attempted.await(5, TimeUnit.SECONDS))
            journal.flush()
            journal.record(prefix + "b")
        } finally {
            journal.close()
        }
        assertEquals(listOf(prefix), writes)
    }
}
