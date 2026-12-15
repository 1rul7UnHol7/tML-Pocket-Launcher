package app.com.tmlpocket.core.runtime

import app.com.tmlpocket.feature.renderers.Fna3dVersion
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameRuntimeHeapLimitTest {
    @get:Rule val temp = TemporaryFolder()
    private val mib = 1024L * 1024L

    @Test
    fun autoManagedHeapLimitIgnoresLowTransientAvailMemFromCachedApps() {
        // 8 GB phone (7072 MiB total) with 2.9 GB transient availMem must not collapse to 2048 MiB.
        val limit8Gb = GameRuntime.autoManagedHeapLimitMiB(7072L * mib, 2950L * mib)
        assertTrue("Expected >= 4096 MiB on 8 GB phone, got $limit8Gb", limit8Gb >= 4096)

        // 12 GB phone (11139 MiB total) with 3.5 GB transient availMem must not collapse to 3072 MiB.
        val limit12Gb = GameRuntime.autoManagedHeapLimitMiB(11139L * mib, 3581L * mib)
        assertTrue("Expected >= 6400 MiB on 12 GB phone, got $limit12Gb", limit12Gb >= 6400)

        // 6 GB phone (5717 MiB total) with 1.9 GB transient availMem must not collapse to 1536 MiB.
        val limit6Gb = GameRuntime.autoManagedHeapLimitMiB(5717L * mib, 1940L * mib)
        assertTrue("Expected >= 3328 MiB on 6 GB phone, got $limit6Gb", limit6Gb >= 3328)

        // 4 GB phone (3600 MiB total) stays safe within total - 2 GiB floor.
        val limit4Gb = GameRuntime.autoManagedHeapLimitMiB(3600L * mib, 1200L * mib)
        assertEquals(1536, limit4Gb)
    }

    @Test
    fun astcCacheDirectoryIsolatesCurrentAndLegacyEngines() {
        val currentDir = GameRuntime.astcCacheDirName(Fna3dVersion.CURRENT)
        val v017Dir = GameRuntime.astcCacheDirName(Fna3dVersion.V017)
        val v016Dir = GameRuntime.astcCacheDirName(Fna3dVersion.V016)
        assertEquals("astc-6x6-v1", currentDir)
        assertEquals("astc-6x6-legacy-v1", v017Dir)
        assertEquals("astc-6x6-legacy-v1", v016Dir)
        assertNotEquals(currentDir, v017Dir)
    }

    @Test
    fun cleanOrphanAstcFilesDeletesOnlyTa4AndTa8() {
        val dir = temp.newFolder("astc-6x6-v1")
        val keep = File(dir, "128x128-0123456789abcdef0123456789abcdef.ta6").apply { writeBytes(byteArrayOf(1)) }
        val ta4 = File(dir, "64x64-deadbeef.ta4").apply { writeBytes(byteArrayOf(2)) }
        val ta8 = File(dir, "256x256-cafebabe.ta8").apply { writeBytes(byteArrayOf(3)) }

        assertEquals(2, GameRuntime.cleanOrphanAstcFiles(dir))
        assertTrue(keep.isFile)
        assertFalse(ta4.isFile)
        assertFalse(ta8.isFile)
    }

    @Test
    fun backbufferCasSkipsNative1To1Backbuffer() {
        // Decoupled + 100% UI keeps BackBuffer 1:1 with the display; skip native CAS pass.
        assertFalse(GameRuntime.shouldEnableBackbufferCas("cas", true, 100, 50, false, false))
        assertTrue(GameRuntime.shouldEnableBackbufferCas("cas", true, 75, 50, false, false))
        // Non-decoupled enables CAS only when the BackBuffer itself is scaled.
        assertFalse(GameRuntime.shouldEnableBackbufferCas("cas", false, 100, 100, false, false))
        assertTrue(GameRuntime.shouldEnableBackbufferCas("cas", false, 100, 75, false, false))
        assertTrue(GameRuntime.shouldEnableBackbufferCas("cas", false, 100, 100, true, false))
        assertFalse(GameRuntime.shouldEnableBackbufferCas("smooth", false, 100, 75, false, false))
    }
}
