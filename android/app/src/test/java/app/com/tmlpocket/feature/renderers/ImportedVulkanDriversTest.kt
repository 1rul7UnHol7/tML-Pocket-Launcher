package app.com.tmlpocket.feature.renderers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportedVulkanDriversTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun makeElf64(pAlign: Long): ByteArray {
        val bytes = ByteArray(64 + 56)
        bytes[0] = 0x7f
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2
        bytes[5] = 1
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(16, 3)   // ET_DYN
        buf.putShort(18, 183) // EM_AARCH64
        buf.putLong(32, 64L)
        buf.putShort(54, 56)
        buf.putShort(56, 1)
        buf.putInt(64 + 0, 1) // PT_LOAD
        buf.putLong(64 + 8, pAlign)
        buf.putLong(64 + 16, pAlign)
        buf.putLong(64 + 48, pAlign)
        return bytes
    }

    @Test
    fun libraryPatternAllowsHidlAtVersionedCompanionNames() {
        assertTrue(ImportedVulkanDrivers.libraryPattern.matches("libvulkan_freedreno.so"))
        assertTrue(ImportedVulkanDrivers.libraryPattern.matches("vulkan.adreno.so"))
        assertTrue(ImportedVulkanDrivers.libraryPattern.matches("vk_dor.qti.hardware.display.mapper@2.0.so"))
        assertTrue(ImportedVulkanDrivers.libraryPattern.matches("android.hardware.graphics.mapper@4.0.so.1"))
    }

    @Test
    fun libraryPatternRejectsInvalidOrTraversalNames() {
        assertFalse(ImportedVulkanDrivers.libraryPattern.matches("../libvulkan.so"))
        assertFalse(ImportedVulkanDrivers.libraryPattern.matches("sub/libvulkan.so"))
        assertFalse(ImportedVulkanDrivers.libraryPattern.matches(".hidden.so"))
        assertFalse(ImportedVulkanDrivers.libraryPattern.matches("meta.json"))
    }

    @Test
    fun installRejectsUnalignedMainOrCompanionSoOn16KiBDevice() {
        val root = temp.newFolder("drivers-16k")
        val installer = ImportedVulkanDrivers(root, pageSizeBytes = 16384L, sdkInt = 35)

        val badCompanionZip = temp.newFile("bad-companion.zip")
        ZipOutputStream(FileOutputStream(badCompanionZip)).use { zip ->
            zip.putNextEntry(ZipEntry("meta.json"))
            zip.write("""{"name":"Turnip","driverVersion":"1.0","libraryName":"libvulkan_freedreno.so","minApi":28}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("libvulkan_freedreno.so"))
            zip.write(makeElf64(16384L))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("libcompanion.so"))
            zip.write(makeElf64(4096L))
            zip.closeEntry()
        }

        try {
            installer.install(badCompanionZip, cancelled = { false })
            fail("Expected 4 KiB companion .so to be rejected on 16 KiB device")
        } catch (err: IllegalArgumentException) {
            assertTrue("Expected 16 KiB rejection, got: ${err.message}", err.message.orEmpty().contains("16 KiB"))
            assertTrue(installer.list().isEmpty())
        }
    }

    @Test
    fun installHandlesJsonNullDriverVersionWithoutStringifyingNull() {
        val root = temp.newFolder("drivers-null-json")
        val installer = ImportedVulkanDrivers(root, pageSizeBytes = 4096L, sdkInt = 35)
        val zipFile = temp.newFile("null-version.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zip ->
            zip.putNextEntry(ZipEntry("meta.json"))
            zip.write("""{"name":"Mesa Turnip","driverVersion":null,"libraryName":"libvulkan_freedreno.so","minApi":28}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("libvulkan_freedreno.so"))
            zip.write(makeElf64(4096L))
            zip.closeEntry()
        }

        val installed = installer.install(zipFile, cancelled = { false })
        assertEquals("Mesa Turnip", installed.name)
        assertFalse(installed.name.contains("null"))
    }
}
