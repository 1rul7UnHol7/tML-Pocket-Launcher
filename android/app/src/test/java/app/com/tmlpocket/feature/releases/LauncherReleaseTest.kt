package app.com.tmlpocket.feature.releases

import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LauncherReleaseTest {
    private fun assets(vararg names: String) = JSONArray(names.map {
        JSONObject().put("name", it).put("browser_download_url", "https://example.org/" + it)
    })

    @Test fun picksMatchingArchitectureAndFlavorIndependentlyOfListingOrder() {
        val files = assets("universal.apk", "armv7-release.apk", "arm64-infer.apk", "arm64-release.apk")
        fun choose(abis: List<String>, infer: Boolean = false) =
            LauncherRelease.selectApkAsset(files, abis, infer)?.getString("name")

        assertEquals("arm64-release.apk", choose(listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("arm64-infer.apk", choose(listOf("arm64-v8a"), infer = true))
        assertEquals("armv7-release.apk", choose(listOf("armeabi-v7a")))
        assertEquals("universal.apk", choose(emptyList()))
    }

    @Test fun ignoresNonApkAndInsecureAssets() {
        val files = assets("notes.txt", "arm64.apk")
        files.getJSONObject(1).put("browser_download_url", "http://example.org/arm64.apk")
        assertNull(LauncherRelease.selectApkAsset(files, listOf("arm64-v8a"), false))
    }

    @Test fun verifiesCompleteApkAndRejectsTruncatedOrInvalidArchives() {
        val dir = Files.createTempDirectory("launcher-release-apk-test-").toFile()
        try {
            val rng = Random(1L)
            val validApk = File(dir, "valid.apk")
            ZipOutputStream(validApk.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write(ByteArray(2048).also(rng::nextBytes))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write(ByteArray(2048).also(rng::nextBytes))
                zip.closeEntry()
            }
            assertTrue(validApk.length() > 2048L)
            LauncherRelease.verifyDownloadedApk(validApk)
            LauncherRelease.verifyDownloadedApk(validApk, expectedBytes = validApk.length())

            // Truncated APK still starts with PK\x03\x04 and exceeds 1 KiB, but misses ZIP EOCD.
            val fullBytes = validApk.readBytes()
            val truncatedApk = File(dir, "truncated.apk").apply {
                writeBytes(fullBytes.copyOf(fullBytes.size - 64))
            }
            assertTrue(truncatedApk.length() > 1024L)
            try {
                LauncherRelease.verifyDownloadedApk(truncatedApk, expectedBytes = fullBytes.size.toLong())
                fail("Expected truncated APK with mismatched size to fail verification")
            } catch (_: IllegalStateException) {
                // Expected
            }
            try {
                LauncherRelease.verifyDownloadedApk(truncatedApk, expectedBytes = -1L)
                fail("Expected truncated APK without Content-Length to fail ZIP verification")
            } catch (_: IllegalStateException) {
                // Expected
            }

            // Valid ZIP without AndroidManifest.xml must not pass APK verification.
            val notAnApk = File(dir, "not-apk.zip")
            ZipOutputStream(notAnApk.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("README.txt"))
                zip.write(ByteArray(2048).also(rng::nextBytes))
                zip.closeEntry()
            }
            assertTrue(notAnApk.length() > 2048L)
            try {
                LauncherRelease.verifyDownloadedApk(notAnApk, expectedBytes = notAnApk.length())
                fail("Expected non-APK ZIP without AndroidManifest.xml to fail verification")
            } catch (_: IllegalStateException) {
                // Expected
            }

            // Complete APK with wrong expectedBytes must fail.
            try {
                LauncherRelease.verifyDownloadedApk(validApk, expectedBytes = validApk.length() + 1L)
                fail("Expected size mismatch to fail verification")
            } catch (_: IllegalStateException) {
                // Expected
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
