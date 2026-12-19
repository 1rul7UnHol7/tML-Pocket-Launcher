package app.com.tmlpocket.feature.renderers

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TurnipDriverElfAlignmentTest {
    @Test
    fun turboRequestedDuringPauseWaitsForResume() {
        val policy = GpuTurboPolicy()
        policy.request(true)
        assertFalse(policy.shouldBeActive)
        policy.setActivityResumed(true)
        assertTrue(policy.shouldBeActive)
        policy.setActivityResumed(false)
        assertFalse(policy.shouldBeActive)
        policy.setActivityResumed(true)
        assertTrue(policy.shouldBeActive)
    }

    @Test
    fun thermalThrottleOverridesTurboUntilPressureClears() {
        val policy = GpuTurboPolicy()
        policy.request(true)
        policy.setActivityResumed(true)
        assertTrue(policy.shouldBeActive)
        policy.setThermallyThrottled(true)
        assertFalse(policy.shouldBeActive)
        policy.setThermallyThrottled(false)
        assertTrue(policy.shouldBeActive)
    }

    @Test
    fun disablingRequestRemainsOffAcrossLifecycleChanges() {
        val policy = GpuTurboPolicy()
        policy.setActivityResumed(true)
        policy.request(false)
        assertFalse(policy.shouldBeActive)
        policy.setActivityResumed(false)
        policy.setActivityResumed(true)
        assertFalse(policy.shouldBeActive)
    }
    @get:Rule val temp = TemporaryFolder()

    private fun writeElf64(name: String, pOffset: Long, pVaddr: Long, pAlign: Long): File {
        val file = temp.newFile(name)
        val bytes = ByteArray(64 + 56)
        bytes[0] = 0x7f
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2 // ELFCLASS64
        bytes[5] = 1 // ELFDATA2LSB
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.putLong(32, 64L) // e_phoff
        buf.putShort(54, 56) // e_phentsize
        buf.putShort(56, 1)  // e_phnum
        // PT_LOAD program header at offset 64
        buf.putInt(64 + 0, 1) // p_type = PT_LOAD
        buf.putLong(64 + 8, pOffset)
        buf.putLong(64 + 16, pVaddr)
        buf.putLong(64 + 48, pAlign)
        file.writeBytes(bytes)
        return file
    }

    @Test
    fun acceptsProperlyAligned16KiBElfAndRejectsMisaligned() {
        val aligned = writeElf64("aligned16k.so", pOffset = 0x4000L, pVaddr = 0x8000L, pAlign = 16384L)
        assertTrue(TurnipDriver.isElfAlignedForPageSize(aligned, 16384L))
        assertTrue(TurnipDriver.isElfAlignedForPageSize(aligned, 4096L))

        val smallAlign = writeElf64("align4k.so", pOffset = 0x1000L, pVaddr = 0x1000L, pAlign = 4096L)
        assertFalse(TurnipDriver.isElfAlignedForPageSize(smallAlign, 16384L))
        assertTrue(TurnipDriver.isElfAlignedForPageSize(smallAlign, 4096L))

        val badModulo = writeElf64("badmod.so", pOffset = 0x1000L, pVaddr = 0x2000L, pAlign = 16384L)
        assertFalse(TurnipDriver.isElfAlignedForPageSize(badModulo, 16384L))

        val garbage = temp.newFile("garbage.so").apply { writeBytes(ByteArray(128)) }
        assertFalse(TurnipDriver.isElfAlignedForPageSize(garbage, 16384L))
    }

    @Test
    fun pendingTokenChangesAcrossApkVersionOrReinstall() {
        val base = TurnipDriver.buildPendingToken("HONOR/PGT-AN10:17", 1040438, 1_700_000_000_000L)
        val sameInstall = TurnipDriver.buildPendingToken("HONOR/PGT-AN10:17", 1040438, 1_700_000_000_000L)
        val newerVersion = TurnipDriver.buildPendingToken("HONOR/PGT-AN10:17", 1040439, 1_700_000_000_000L)
        val reinstalledPreview = TurnipDriver.buildPendingToken("HONOR/PGT-AN10:17", 1040438, 1_700_000_123_456L)

        assertEquals(base, sameInstall)
        assertNotEquals(base, newerVersion)
        assertNotEquals(base, reinstalledPreview)
        assertNotEquals("HONOR/PGT-AN10:17:vk11", base)
    }
}
