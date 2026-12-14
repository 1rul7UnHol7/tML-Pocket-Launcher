package app.com.tmlpocket.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameRuntimeHeapLimitTest {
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
}
