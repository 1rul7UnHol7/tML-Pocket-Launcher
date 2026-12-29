package app.com.tmlpocket.core.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

        // 4 GB phones (3328-4096 MiB total) stay capped at 1024-1280 MiB for LMKD headroom.
        assertEquals(1024, GameRuntime.autoManagedHeapLimitMiB(3328L * mib, 1100L * mib))
        assertEquals(1280, GameRuntime.autoManagedHeapLimitMiB(3600L * mib, 1200L * mib))
        assertEquals(1280, GameRuntime.autoManagedHeapLimitMiB(4096L * mib, 1400L * mib))

        // 3 GB phone (2800-3072 MiB total) caps at 1024 MiB; 2 GB phone caps at 768 MiB.
        assertEquals(1024, GameRuntime.autoManagedHeapLimitMiB(2800L * mib, 900L * mib))
        assertEquals(1024, GameRuntime.autoManagedHeapLimitMiB(3072L * mib, 900L * mib))
        assertEquals(768, GameRuntime.autoManagedHeapLimitMiB(2048L * mib, 600L * mib))
    }

    @Test
    fun gen0SizeFloorProtectsSub3328MiBDevicesAcrossProfiles() {
        val ram3Gb = 2800L * mib
        for (profile in listOf("balanced", "high", "max", "ultra")) {
            val gen0 = GameRuntime.resolveGcGen0SizeHex(ram3Gb, "0", profile)
            assertNotNull("Expected non-null Gen0 floor on 3 GB device ($profile)", gen0)
            assertEquals("400000", gen0)
        }
        assertEquals("400000", GameRuntime.resolveGcGen0SizeHex(ram3Gb, "5", "balanced"))
        assertEquals("400000", GameRuntime.resolveGcGen0SizeHex(ram3Gb, "7", "balanced"))
        assertEquals("400000", GameRuntime.resolveGcGen0SizeHex(3600L * mib, "7", "power-saving"))
        assertEquals("400000", GameRuntime.resolveGcGen0SizeHex(5717L * mib, "7", "power-saving"))
        assertEquals("400000", GameRuntime.resolveGcGen0SizeHex(11139L * mib, "7", "power-saving"))
        assertEquals("5f", GameRuntime.resolveGcHighMemPercentHex("7", "balanced"))
        assertEquals("5f", GameRuntime.resolveGcHighMemPercentHex("5", "balanced"))
        assertEquals("62", GameRuntime.resolveGcHighMemPercentHex("0", "high"))
        assertEquals("63", GameRuntime.resolveGcHighMemPercentHex("0", "ultra"))

        // Existing higher-RAM tiers keep their tuned Gen0 floors, and Ultra scales above Max.
        assertEquals("600000", GameRuntime.resolveGcGen0SizeHex(3600L * mib, "0", "high"))
        assertEquals("c00000", GameRuntime.resolveGcGen0SizeHex(5717L * mib, "0", "high"))
        assertEquals("1400000", GameRuntime.resolveGcGen0SizeHex(11139L * mib, "0", "high"))
        assertEquals("a00000", GameRuntime.resolveGcGen0SizeHex(3600L * mib, "0", "ultra"))
        assertEquals("1400000", GameRuntime.resolveGcGen0SizeHex(5717L * mib, "0", "ultra"))
        assertEquals("2000000", GameRuntime.resolveGcGen0SizeHex(11139L * mib, "0", "ultra"))
    }

    @Test
    fun resolveTextureMemorySavingKeepsUiAndRuntimeInSync() {
        // 3 GB, 4 GB, and 6 GB 64-bit devices auto-enable ASTC when unset.
        for (ramMiB in listOf(2800L, 3600L, 5717L, 6144L)) {
            val res = GameRuntime.resolveTextureMemorySaving(null, true, "mid", ramMiB, true)
            assertTrue("Expected auto-ASTC ON for ${ramMiB}MiB", res.enabled)
            assertTrue("Expected autoEnabled=true for ${ramMiB}MiB", res.autoEnabled)
        }

        // 8 GB and 12 GB mid/high 64-bit devices default ASTC OFF when unset.
        for (ramMiB in listOf(7072L, 8192L, 11139L)) {
            val res = GameRuntime.resolveTextureMemorySaving(null, true, "high", ramMiB, true)
            assertFalse("Expected auto-ASTC OFF for ${ramMiB}MiB", res.enabled)
            assertFalse(res.autoEnabled)
        }

        // Low-tier or 32-bit devices still auto-enable ASTC.
        assertTrue(GameRuntime.resolveTextureMemorySaving(null, true, "low", 7072L, true).enabled)
        assertTrue(GameRuntime.resolveTextureMemorySaving(null, true, "mid", 7072L, false).enabled)

        // Explicit user preference always overrides auto policy.
        assertFalse(GameRuntime.resolveTextureMemorySaving(false, true, "low", 2800L, true).enabled)
        val onRes = GameRuntime.resolveTextureMemorySaving(true, true, "flagship", 11139L, true)
        assertTrue(onRes.enabled)
        assertFalse(onRes.autoEnabled)

        // Unsupported renderer always resolves OFF.
        assertFalse(GameRuntime.resolveTextureMemorySaving(true, false, "low", 2800L, true).enabled)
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
        assertTrue(GameRuntime.shouldEnableBackbufferCas("cas", false, 100, 100, false, true))
        assertFalse(GameRuntime.shouldEnableBackbufferCas("smooth", false, 100, 75, false, false))
    }

    @Test
    fun vulkanMailboxVsyncPolicyMatchesSwappyAndDriverState() {
        // System Vulkan + 60 FPS + Swappy ON keeps SwappyVk FIFO pacing (spiral breaker guards 30 FPS lock).
        assertFalse(GameRuntime.shouldForceVulkanMailboxVsync(60, swappyEnabled = true, hyperOs = false, customVulkanDriver = false))
        // Swappy OFF, Unlimited FPS, HyperOS, or custom Turnip driver force triple-buffered MAILBOX.
        assertTrue(GameRuntime.shouldForceVulkanMailboxVsync(60, swappyEnabled = false, hyperOs = false, customVulkanDriver = false))
        assertTrue(GameRuntime.shouldForceVulkanMailboxVsync(0, swappyEnabled = true, hyperOs = false, customVulkanDriver = false))
        assertTrue(GameRuntime.shouldForceVulkanMailboxVsync(60, swappyEnabled = true, hyperOs = true, customVulkanDriver = false))
        assertTrue(GameRuntime.shouldForceVulkanMailboxVsync(60, swappyEnabled = true, hyperOs = false, customVulkanDriver = true))
    }

    @Test
    fun swappyDivisorAutoHybridYieldsNonDivisorsToRtss() {
        // Exact integer divisors (+/-5%) stay on Swappy.
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 60, 120f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 120, 120f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 30, 120f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 40, 120f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 90, 90f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 45, 90f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 144, 144f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 72, 144f))
        assertTrue(GameRuntime.shouldEnableSwappyForCap(true, 60, 119.88f))
        // Non-divisors and caps above panel refresh bypass Swappy for exact RTSS pacing.
        assertFalse(GameRuntime.shouldEnableSwappyForCap(true, 90, 120f))
        assertFalse(GameRuntime.shouldEnableSwappyForCap(true, 75, 120f))
        assertFalse(GameRuntime.shouldEnableSwappyForCap(true, 45, 120f))
        assertFalse(GameRuntime.shouldEnableSwappyForCap(true, 120, 144f))
        assertFalse(GameRuntime.shouldEnableSwappyForCap(true, 60, 144f))
        assertFalse(GameRuntime.shouldEnableSwappyForCap(true, 144, 120f))
        assertFalse(GameRuntime.shouldEnableSwappyForCap(true, 0, 120f))
        assertFalse(GameRuntime.shouldEnableSwappyForCap(false, 60, 120f))
    }

    @Test
    fun ultraGcKeepsIndependentGen0Floors() {
        val gib = 1024L * 1024L * 1024L
        assertEquals("2000000", GameRuntime.resolveGcGen0SizeHex(12 * gib, "0", "ultra"))
        assertEquals("1400000", GameRuntime.resolveGcGen0SizeHex(6 * gib, "0", "ultra"))
        assertEquals("a00000", GameRuntime.resolveGcGen0SizeHex(4 * gib, "0", "ultra"))
    }

    @Test
    fun turnipUbwcPolicyKeepsVulkanUbwcWhileGuardingDxvkAndAdreno740Hint() {
        // DXVK always disables UBWC regardless of SoC.
        assertEquals(
            GameRuntime.TurnipUbwcPolicy(disableUbwc = true, enableTpUbwcFlagHint = false),
            GameRuntime.resolveTurnipUbwcPolicy(dxvk = true, sdkInt = 36, socModel = "SM8550", gpuRenderer = "Adreno (TM) 740"),
        )
        // Android 15+ SM8550 (Adreno 740) keeps full UBWC with the flag hint on Vulkan/ANGLE.
        assertEquals(
            GameRuntime.TurnipUbwcPolicy(disableUbwc = false, enableTpUbwcFlagHint = true),
            GameRuntime.resolveTurnipUbwcPolicy(dxvk = false, sdkInt = 35, socModel = "SM8550", gpuRenderer = "Adreno (TM) 740"),
        )
        // Adreno 830 (SM8750/SM8750P) & Adreno 810 keep UBWC enabled on Vulkan (noubwc+sysmem regressed FPS ~34%).
        assertEquals(
            GameRuntime.TurnipUbwcPolicy(disableUbwc = false, enableTpUbwcFlagHint = false),
            GameRuntime.resolveTurnipUbwcPolicy(dxvk = false, sdkInt = 36, socModel = "SM8750", gpuRenderer = "Adreno (TM) 830"),
        )
        assertEquals(
            GameRuntime.TurnipUbwcPolicy(disableUbwc = false, enableTpUbwcFlagHint = false),
            GameRuntime.resolveTurnipUbwcPolicy(dxvk = false, sdkInt = 37, socModel = "UNKNOWN", gpuRenderer = "Adreno (TM) 810"),
        )
        // Older Adreno 6xx/7xx keep UBWC enabled.
        assertEquals(
            GameRuntime.TurnipUbwcPolicy(disableUbwc = false, enableTpUbwcFlagHint = false),
            GameRuntime.resolveTurnipUbwcPolicy(dxvk = false, sdkInt = 34, socModel = "SM8475", gpuRenderer = "Adreno (TM) 730"),
        )
    }

    @Test
    fun systemDxvkRequiresVulkan13WhileTurnipSuppliesItsOwnVulkan14() {
        assertTrue(GameRuntime.shouldBlockSystemDxvk("system", hasSystemVulkan13 = false))
        assertFalse(GameRuntime.shouldBlockSystemDxvk("system", hasSystemVulkan13 = true))
        assertFalse(GameRuntime.shouldBlockSystemDxvk("turnip", hasSystemVulkan13 = false))
    }
}
