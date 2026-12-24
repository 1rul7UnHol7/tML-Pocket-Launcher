package app.com.tmlpocket.feature.game

import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashRecoveryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun brokenSessionStillAllowsProcessTimestampAndUnknownRenderFields() {
        val process = CrashDiagnostics.metadata("""{"started":42}""")
        for (raw in listOf("", " ", "{", "[]", """{"renderer":"native","version":""")) {
            val session = CrashDiagnostics.metadata(raw)
            assertEquals("unknown", session.optString("renderer", "unknown"))
            assertEquals(42L, CrashDiagnostics.startTime(session, process, 100L))
        }
    }

    @Test fun historyNeedsAValidStartTime() {
        val missing = CrashDiagnostics.metadata("")
        for (raw in listOf("{}", """{"started":0}""", """{"started":101}""", """{"started":"bad"}""")) {
            assertNull(CrashDiagnostics.startTime(CrashDiagnostics.metadata(raw), missing, 100L))
        }
        val session = CrashDiagnostics.metadata("""{"started":30,"renderer":"native"}""")
        val process = CrashDiagnostics.metadata("""{"started":50}""")
        assertEquals(30L, CrashDiagnostics.startTime(session, process, 100L))
        assertEquals("native", session.optString("renderer"))
    }

    @Test fun missingAndRotatedProcessLogsDoNotHideRemainingEvidence() {
        val previous = folder.newFile("game-process.log.1")
        val latest = folder.newFile("game-process.log").apply { writeText("[stderr] fatal error\nlast line") }
        assertTrue(previous.delete())
        val logs = listOf(previous, folder.root, latest)
        assertEquals("[stderr] fatal error\nlast line", CrashDiagnostics.processLog(logs))
        assertEquals("", CrashDiagnostics.processLog(listOf(previous)))
    }

    @Test fun rotatedLogcatStillFiltersByGamePid() {
        val file = folder.newFile("logcat.log").apply {
            writeText("01-02 10:22:11.456 123 456 E SDL : game\n01-02 10:22:11.456 999 456 E SDL : unrelated")
        }
        val text = CrashDiagnostics.gameLog(listOf(folder.root.resolve("missing"), file), 123)
        assertTrue(text.contains("game"))
        assertFalse(text.contains("unrelated"))
    }

    @Test fun inventoryProviderMayRevokeOrLoseTheDocument() {
        var failures = 0
        val onFailure: (Exception) -> Unit = { failures++ }
        assertEquals(-1, readInventoryPng(ByteArray(4), onFailure) { throw FileNotFoundException() })
        assertEquals(-1, readInventoryPng(ByteArray(4), onFailure) { throw SecurityException() })
        assertEquals(-1, readInventoryPng(ByteArray(4), onFailure) { null })
        assertEquals(2, failures)
    }

    @Test fun inventoryReadAndCloseFailuresReturnTheBridgeError() {
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException()
        }
        val closeFails = object : ByteArrayInputStream(byteArrayOf(1)) {
            override fun close(): Unit = throw IOException()
        }
        for (stream in listOf(broken, closeFails)) {
            assertEquals(-1, readInventoryPng(ByteArray(4), { assertTrue(it is IOException) }) { stream })
        }
    }

    @Test fun inventoryCapacityPreservesExactFitAndOversizeResults() {
        val buffer = ByteArray(3)
        fun read(data: ByteArray) = readInventoryPng(buffer, { throw it }) { data.inputStream() }
        assertEquals(1, read(byteArrayOf(1)))
        assertEquals(3, read(byteArrayOf(1, 2, 3)))
        assertArrayEquals(byteArrayOf(1, 2, 3), buffer)
        assertEquals(-2, read(ByteArray(4)))
    }

    @Test fun astcSupportRecognizesPluginAngleIdentity() {
        assertTrue(GameCrashReports.rendererSupportsAstc("native", "current"))
        assertTrue(GameCrashReports.rendererSupportsAstc("angle", "current"))
        assertTrue(GameCrashReports.rendererSupportsAstc("dev.tml.renderer.angle:angle", "current"))
        assertTrue(GameCrashReports.rendererSupportsAstc("vulkan", "current"))
        assertFalse(GameCrashReports.rendererSupportsAstc("vulkan", "0.1.16"))
        assertFalse(GameCrashReports.rendererSupportsAstc("dev.tml.renderer.dxvk:dxvk", "current"))
    }

    @Test fun postMortemLogcatTriggersWhenLiveCaptureDiedOrWentStale() {
        assertTrue(GameCrashReports.shouldCapturePostMortemLogcat(liveCaptureAlive = false, logcatLastModifiedMs = 10_000L, exitTimestampMs = 11_000L))
        assertTrue(GameCrashReports.shouldCapturePostMortemLogcat(liveCaptureAlive = true, logcatLastModifiedMs = 10_000L, exitTimestampMs = 20_000L))
        assertTrue(GameCrashReports.shouldCapturePostMortemLogcat(liveCaptureAlive = true, logcatLastModifiedMs = 0L, exitTimestampMs = 20_000L))
        assertFalse(GameCrashReports.shouldCapturePostMortemLogcat(liveCaptureAlive = true, logcatLastModifiedMs = 18_000L, exitTimestampMs = 20_000L))
        assertFalse(GameCrashReports.shouldCapturePostMortemLogcat(liveCaptureAlive = true, logcatLastModifiedMs = 18_000L, exitTimestampMs = null))
    }
}
