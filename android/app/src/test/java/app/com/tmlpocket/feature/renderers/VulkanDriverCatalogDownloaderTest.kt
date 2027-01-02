package app.com.tmlpocket.feature.renderers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VulkanDriverCatalogDownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun makeAlignedElf64Bytes(pAlign: Long = 16384L, tagByte: Byte = 0): ByteArray {
        val bytes = ByteArray(64 + 56 + 1)
        bytes[0] = 0x7f
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2 // ELFCLASS64
        bytes[5] = 1 // ELFDATA2LSB
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(16, 3)   // ET_DYN
        buf.putShort(18, 183) // EM_AARCH64
        buf.putLong(32, 64L)  // e_phoff
        buf.putShort(54, 56)  // e_phentsize
        buf.putShort(56, 1)   // e_phnum
        buf.putInt(64 + 0, 1) // PT_LOAD
        buf.putLong(64 + 8, pAlign)
        buf.putLong(64 + 16, pAlign)
        buf.putLong(64 + 48, pAlign)
        bytes[bytes.lastIndex] = tagByte
        return bytes
    }

    private fun createTurnipZip(file: File, metaName: String, tagByte: Byte): Pair<String, Long> {
        val elf = makeAlignedElf64Bytes(16384L, tagByte)
        val meta = """{"name":"$metaName","driverVersion":"Vulkan 1.4.370","libraryName":"libvulkan_freedreno.so","minApi":28}"""
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            zip.putNextEntry(ZipEntry("meta.json"))
            zip.write(meta.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("libvulkan_freedreno.so"))
            zip.write(elf)
            zip.closeEntry()
        }
        val data = file.readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return sha to data.size.toLong()
    }

    @Test
    fun fallbackCatalogContainsSevenOpenSource16KiBEntriesWithUniqueIdsAndHashes() {
        val catalog = VulkanDriverCatalogDownloader.fallbackCatalog()
        assertEquals(7, catalog.size)
        val shaRe = Regex("^[0-9a-f]{64}$")
        assertEquals(7, catalog.map { it.id }.toSet().size)
        assertEquals(7, catalog.map { it.sha256 }.toSet().size)
        assertEquals(7, catalog.map { it.name }.toSet().size)
        for (driver in catalog) {
            assertEquals("MIT", driver.license)
            assertTrue(driver.pageSizeAligned16k)
            assertTrue(driver.downloadUrl.startsWith("https://github.com/"))
            assertTrue(shaRe.matches(driver.sha256))
            assertEquals("custom-${driver.sha256}", driver.installedDriverId)
        }
    }

    @Test
    fun parseCatalogJsonFiltersInsecureNonOpenSourceAndNon16KiBEntries() {
        val validSha = "a".repeat(64)
        val raw = """
            {
              "schemaVersion": 1,
              "drivers": [
                {
                  "id": "good-turnip",
                  "name": "Good Turnip",
                  "tier": "Adreno",
                  "vulkanVersion": "1.4.370",
                  "minApi": 28,
                  "license": "MIT",
                  "pageSizeAligned16k": true,
                  "sizeBytes": 1234,
                  "sha256": "$validSha",
                  "downloadUrl": "https://github.com/example/good.zip",
                  "note": "ok"
                },
                {
                  "id": "closed-qualcomm",
                  "name": "Qualcomm Blob",
                  "minApi": 28,
                  "license": "Proprietary",
                  "pageSizeAligned16k": true,
                  "sha256": "${"b".repeat(64)}",
                  "downloadUrl": "https://github.com/example/qcom.zip"
                },
                {
                  "id": "http-insecure",
                  "name": "HTTP Turnip",
                  "minApi": 28,
                  "license": "MIT",
                  "pageSizeAligned16k": true,
                  "sha256": "${"c".repeat(64)}",
                  "downloadUrl": "http://example.com/turnip.zip"
                },
                {
                  "id": "align-4k",
                  "name": "4K Turnip",
                  "minApi": 28,
                  "license": "MIT",
                  "pageSizeAligned16k": false,
                  "sha256": "${"d".repeat(64)}",
                  "downloadUrl": "https://github.com/example/4k.zip"
                }
              ]
            }
        """.trimIndent()
        val parsed = VulkanDriverCatalogDownloader.parseCatalogJson(raw)
        assertEquals(listOf("good-turnip"), parsed.map { it.id })
    }

    @Test
    fun installVerifiedArchivePreservesCatalogDisplayNameForOneUiVsStandardAndEnforcesSha256() {
        val driversRoot = temp.newFolder("vulkan-drivers")
        val installer = ImportedVulkanDrivers(driversRoot, pageSizeBytes = 16384L, sdkInt = 35)
        val downloader = VulkanDriverCatalogDownloader(
            cacheFile = temp.newFile("turnip-cache.json"),
            tempDirectory = temp.newFolder("turnip-tmp"),
            sdkInt = 35,
        )

        val stdZip = temp.newFile("std.zip")
        val (stdSha, stdSize) = createTurnipZip(stdZip, metaName = "Turnip v27.0.0-R4", tagByte = 1)
        val oneUiZip = temp.newFile("oneui.zip")
        val (oneUiSha, oneUiSize) = createTurnipZip(oneUiZip, metaName = "Turnip v27.0.0-R4", tagByte = 2)

        val stdEntry = RemoteVulkanDriver(
            id = "turnip-v27-r4",
            name = "StevenMXZ Turnip v27.0.0-R4",
            tier = "Adreno 7xx",
            vulkanVersion = "1.4.370",
            minApi = 28,
            license = "MIT",
            pageSizeAligned16k = true,
            sizeBytes = stdSize,
            sha256 = stdSha,
            downloadUrl = "https://github.com/example/std.zip",
            note = "",
        )
        val oneUiEntry = stdEntry.copy(
            id = "turnip-v27-r4-oneui",
            name = "StevenMXZ Turnip v27.0.0-R4 OneUI",
            sizeBytes = oneUiSize,
            sha256 = oneUiSha,
            downloadUrl = "https://github.com/example/oneui.zip",
        )

        // Wrong SHA-256 must fail closed.
        try {
            downloader.installVerifiedArchive(stdZip, "0".repeat(64), stdSize, stdEntry, installer)
            fail("Expected SHA-256 mismatch to fail")
        } catch (_: IllegalStateException) {
            assertTrue(installer.list().isEmpty())
        }

        val installedStd = downloader.installVerifiedArchive(stdZip, stdSha, stdSize, stdEntry, installer)
        val installedOneUi = downloader.installVerifiedArchive(oneUiZip, oneUiSha, oneUiSize, oneUiEntry, installer)

        assertNotEquals(installedStd.id, installedOneUi.id)
        assertEquals("StevenMXZ Turnip v27.0.0-R4", installedStd.name)
        assertEquals("StevenMXZ Turnip v27.0.0-R4 OneUI", installedOneUi.name)
        assertEquals(2, installer.list().size)
        assertFalse(installedStd.name == installedOneUi.name)
    }

    @Test
    fun parseCatalogRejectsPathTraversalDriverIds() {
        val raw = """
            {
              "drivers": [
                {
                  "id": "../escape",
                  "name": "Bad Driver",
                  "license": "MIT",
                  "pageSizeAligned16k": true,
                  "sha256": "${"a".repeat(64)}",
                  "downloadUrl": "https://example.invalid/bad.zip"
                },
                {
                  "id": "safe-turnip_1.0",
                  "name": "Good Driver",
                  "license": "MIT",
                  "pageSizeAligned16k": true,
                  "sha256": "${"b".repeat(64)}",
                  "downloadUrl": "https://example.invalid/good.zip"
                }
              ]
            }
        """.trimIndent()
        val parsed = VulkanDriverCatalogDownloader.parseCatalogJson(raw)
        assertEquals(listOf("safe-turnip_1.0"), parsed.map { it.id })
    }
}
