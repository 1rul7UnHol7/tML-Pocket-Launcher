package app.com.tmlpocket.feature.renderers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RendererPluginDownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun createAngleApk(file: File, libBytes: ByteArray = "elf-bytes".toByteArray(), corruptHash: Boolean = false): Pair<String, Long> {
        val libSha = if (corruptHash) "0".repeat(64) else sha256(libBytes)
        val manifest = """
            {
              "protocolVersion": 1,
              "renderers": [
                {
                  "id": "angle",
                  "displayName": "ANGLE",
                  "description": "ANGLE GLES to Vulkan",
                  "backend": "angle",
                  "minAndroidApi": 28,
                  "abis": ["arm64-v8a"],
                  "libraries": [
                    {
                      "fileName": "libEGL_angle.so",
                      "assetPath": "tml-renderer/arm64-v8a/libEGL_angle.so",
                      "sha256": "$libSha"
                    },
                    {
                      "fileName": "libGLESv2_angle.so",
                      "assetPath": "tml-renderer/arm64-v8a/libGLESv2_angle.so",
                      "sha256": "$libSha"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            zip.putNextEntry(ZipEntry("assets/tml-renderer/manifest.json"))
            zip.write(manifest.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("assets/tml-renderer/arm64-v8a/libEGL_angle.so"))
            zip.write(libBytes)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("assets/tml-renderer/arm64-v8a/libGLESv2_angle.so"))
            zip.write(libBytes)
            zip.closeEntry()
        }
        val bytes = file.readBytes()
        return sha256(bytes) to bytes.size.toLong()
    }

    private fun dirPackageSource(packagesDir: File): RendererPluginPackageSource = object : RendererPluginPackageSource {
        override fun queryInstalled(): List<InstalledRendererPackage> =
            packagesDir.listFiles { f -> f.isFile && f.name.endsWith(".apk") && !f.name.startsWith(".") }
                .orEmpty()
                .map { apk ->
                    InstalledRendererPackage(
                        packageName = "dev.tml.renderer.angle",
                        versionName = "1.0.0",
                        versionCode = 1L,
                        openAsset = { path -> DownloadedRendererPluginPackageSource.openZipAsset(apk, path) },
                    )
                }
    }

    @Test
    fun openZipAssetReadsPrefixedAndUnprefixedPathsAndClosesZipCleanly() {
        val apk = temp.newFile("tml-angle-arm64.apk")
        ZipOutputStream(FileOutputStream(apk)).use { zip ->
            zip.putNextEntry(ZipEntry("assets/tml-renderer/manifest.json"))
            zip.write("""{"protocolVersion":1,"renderers":[]}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("assets/tml-renderer/arm64-v8a/libGLESv2_angle.so"))
            zip.write("elf-bytes".toByteArray())
            zip.closeEntry()
        }

        val manifest = DownloadedRendererPluginPackageSource.openZipAsset(
            apk,
            "assets/tml-renderer/manifest.json",
        ).bufferedReader().use { it.readText() }
        assertTrue(manifest.contains("\"protocolVersion\":1"))

        val lib = DownloadedRendererPluginPackageSource.openZipAsset(
            apk,
            "tml-renderer/arm64-v8a/libGLESv2_angle.so",
        ).bufferedReader().use { it.readText() }
        assertEquals("elf-bytes", lib)
    }

    @Test
    fun fallbackCatalogOnlyExposesDxvkAndAngleWithValidHttpsUrlsAndSha256() {
        val catalog = RendererPluginDownloader.fallbackCatalog()
        assertEquals(listOf("dxvk", "angle"), catalog.map { it.id })
        val shaRe = Regex("^[0-9a-f]{64}$")
        for (plugin in catalog) {
            assertTrue(plugin.downloadUrl.startsWith("https://github.com/"))
            assertTrue(plugin.sha256 != null && shaRe.matches(plugin.sha256))
            assertTrue(plugin.sizeBytes > 0L)
        }
    }

    @Test
    fun parseRendererIdHandlesVersionedAndUnversionedFilenames() {
        assertEquals("dxvk", RendererPluginDownloader.parseRendererId("tml-dxvk-3.2.1-arm64.apk"))
        assertEquals("dxvk", RendererPluginDownloader.parseRendererId("tml-dxvk-3.2.1-1-arm64-v8a.apk"))
        assertEquals("dxvk", RendererPluginDownloader.parseRendererId("tml-dxvk-v3.2.1-rc1-arm64.apk"))
        assertEquals("dxvk", RendererPluginDownloader.parseRendererId("tml-dxvk-v1.2.0-preview-1-arm64.apk"))
        assertEquals("dxvk", RendererPluginDownloader.parseRendererId("tml-dxvk-arm64-v2.6.1.apk"))
        assertEquals("dxvk", RendererPluginDownloader.parseRendererId("tml-dxvk-arm64.apk"))
        assertEquals("angle", RendererPluginDownloader.parseRendererId("tml-angle-arm64.apk"))
        assertEquals("angle", RendererPluginDownloader.parseRendererId("tml-angle-2.1.1-arm64.apk"))
        assertNull(RendererPluginDownloader.parseRendererId("SHA256SUMS"))
    }

    @Test
    fun parseReleaseObjectSkipsAssetsWithoutValidSha256AndCacheIgnoresUnverifiedEntries() {
        val cache = temp.newFile("cache-unverified.json")
        cache.writeText(
            """
            {
              "savedAt": ${System.currentTimeMillis()},
              "items": [
                {
                  "id": "dxvk",
                  "name": "DXVK",
                  "packageName": "dev.tml.renderer.dxvk",
                  "assetName": "tml-dxvk-3.2.1-arm64.apk",
                  "tag": "v1.2.0-preview",
                  "sizeBytes": 14362777,
                  "downloadUrl": "https://example.invalid/tml-dxvk-3.2.1-arm64.apk",
                  "sha256": "",
                  "note": ""
                }
              ]
            }
            """.trimIndent(),
        )
        val downloader = RendererPluginDownloader(
            packagesDirectory = temp.newFolder("pkgs-unverified"),
            cacheFile = cache,
            sdkInt = 34,
            supportedAbisProvider = { listOf("arm64-v8a") },
        )
        val unverifiedRelease = org.json.JSONObject(
            """
            {
              "tag_name": "v1.2.0-preview",
              "assets": [
                {
                  "name": "tml-dxvk-3.2.1-arm64.apk",
                  "size": 14362777,
                  "browser_download_url": "https://example.invalid/tml-dxvk-3.2.1-arm64.apk"
                }
              ]
            }
            """.trimIndent(),
        )
        assertTrue(downloader.parseReleaseObject(unverifiedRelease, cancelled = { false }, checksumsOverride = emptyMap()).isEmpty())

        val validSha = "a".repeat(64)
        val verified = downloader.parseReleaseObject(
            unverifiedRelease,
            cancelled = { false },
            checksumsOverride = mapOf("tml-dxvk-3.2.1-arm64.apk" to validSha),
        )
        assertEquals(listOf("dxvk"), verified.map { it.id })
        assertEquals(validSha, verified.single().sha256)

        // Cached entry with empty sha256 must be ignored so fallback catalog is used instead.
        val cachedOrFallback = downloader.cachedOrDefaultCatalog()
        assertEquals(listOf("dxvk", "angle"), cachedOrFallback.map { it.id })
        assertTrue(cachedOrFallback.all { !it.sha256.isNullOrBlank() })
    }

    @Test
    fun verifyAndPublishFailsClosedOnMissingSha256AndPreservesExistingApk() {
        val packagesDir = temp.newFolder("pkgs-missing-sha")
        val existing = File(packagesDir, "tml-angle-arm64.apk")
        createAngleApk(existing, "working-v1".toByteArray())
        val existingBytes = existing.readBytes()

        val tempApk = File(packagesDir, ".download.tmp")
        val (sha, size) = createAngleApk(tempApk, "candidate-v2".toByteArray())
        val downloader = RendererPluginDownloader(
            packagesDirectory = packagesDir,
            cacheFile = temp.newFile("cache-missing-sha.json"),
            sdkInt = 34,
            supportedAbisProvider = { listOf("arm64-v8a") },
        )
        val repo = RendererPluginRepository(
            source = dirPackageSource(packagesDir),
            stager = RendererPluginAssetStager(temp.newFolder("stage-missing-sha")),
            sdkInt = 34,
            supportedAbis = listOf("arm64-v8a"),
        )
        val missingShaPlugin = RemoteRendererPlugin(
            id = "angle",
            name = "ANGLE",
            packageName = "dev.tml.renderer.angle",
            assetName = "tml-angle-arm64.apk",
            tag = "v1.2.0",
            sizeBytes = size,
            downloadUrl = "https://example.invalid/tml-angle-arm64.apk",
            sha256 = null,
            note = "",
        )
        try {
            downloader.verifyAndPublishTempApk(tempApk, sha, size, missingShaPlugin, repo)
            fail("Expected missing SHA-256 to fail closed")
        } catch (_: IllegalStateException) {
            assertTrue(existing.readBytes().contentEquals(existingBytes))
        }
    }

    @Test
    fun verifyAndPublishValidatesBeforeReplaceAndCleansSupersededVariant() {
        val packagesDir = temp.newFolder("pkgs-validate")
        val oldVariant = File(packagesDir, "tml-angle-arm64.apk")
        createAngleApk(oldVariant, "working-v1".toByteArray())
        val oldBytes = oldVariant.readBytes()

        val downloader = RendererPluginDownloader(
            packagesDirectory = packagesDir,
            cacheFile = temp.newFile("cache-validate.json"),
            sdkInt = 34,
            supportedAbisProvider = { listOf("arm64-v8a") },
        )
        val repo = RendererPluginRepository(
            source = dirPackageSource(packagesDir),
            stager = RendererPluginAssetStager(temp.newFolder("stage-validate")),
            sdkInt = 34,
            supportedAbis = listOf("arm64-v8a"),
        )

        // Corrupt embedded .so SHA-256 must fail validation BEFORE touching existing working APK.
        val badTemp = File(packagesDir, ".bad.tmp")
        val (badSha, badSize) = createAngleApk(badTemp, "corrupt".toByteArray(), corruptHash = true)
        val badPlugin = RemoteRendererPlugin(
            id = "angle",
            name = "ANGLE",
            packageName = "dev.tml.renderer.angle",
            assetName = "tml-angle-arm64.apk",
            tag = "v1.2.0",
            sizeBytes = badSize,
            downloadUrl = "https://example.invalid/tml-angle-arm64.apk",
            sha256 = badSha,
            note = "",
        )
        try {
            downloader.verifyAndPublishTempApk(badTemp, badSha, badSize, badPlugin, repo)
            fail("Expected corrupted embedded library hash to fail before replacing")
        } catch (_: IllegalStateException) {
            assertTrue(oldVariant.exists())
            assertTrue(oldVariant.readBytes().contentEquals(oldBytes))
        }

        // Valid versioned APK replaces superseded filename variant cleanly.
        assertFalse(RendererPluginDownloader.isSafeAssetName("../evil.apk"))
        assertFalse(RendererPluginDownloader.isSafeAssetName("sub/evil.apk"))
        assertFalse(RendererPluginDownloader.isSafeAssetName("sub\\evil.apk"))
        assertTrue(RendererPluginDownloader.isSafeAssetName("tml-angle-2.1.1-arm64.apk"))
        val goodTemp = File(packagesDir, ".good.tmp")
        val (goodSha, goodSize) = createAngleApk(goodTemp, "valid-v2".toByteArray(), corruptHash = false)
        val versionedPlugin = badPlugin.copy(
            assetName = "tml-angle-2.1.1-arm64.apk",
            sizeBytes = goodSize,
            sha256 = goodSha,
        )
        val option = downloader.verifyAndPublishTempApk(goodTemp, goodSha, goodSize, versionedPlugin, repo)
        assertEquals("angle", option.rendererId)
        assertTrue(File(packagesDir, "tml-angle-2.1.1-arm64.apk").isFile)
        assertFalse("Superseded APK filename variant should be removed", oldVariant.exists())
    }
}
