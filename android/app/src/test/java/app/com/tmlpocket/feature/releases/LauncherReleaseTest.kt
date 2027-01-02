package app.com.tmlpocket.feature.releases

import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LauncherReleaseTest {
    @Test fun routesStableAndPreviewToExpectedRepositoriesAndEndpoints() {
        assertEquals("FireworkSky/tML-Pocket-Launcher", LauncherRelease.repositoryFor(isPreview = false))
        assertEquals(
            "https://github.com/FireworkSky/tML-Pocket-Launcher/releases/latest",
            LauncherRelease.releasesPageFor(isPreview = false),
        )
        assertEquals(
            "https://api.github.com/repos/FireworkSky/tML-Pocket-Launcher/releases/latest",
            LauncherRelease.releaseApiUrl(isPreview = false),
        )

        assertEquals("Khuraie/tML-Pocket-Launcher", LauncherRelease.repositoryFor(isPreview = true))
        assertEquals(
            "https://github.com/Khuraie/tML-Pocket-Launcher/releases",
            LauncherRelease.releasesPageFor(isPreview = true),
        )
        assertEquals(
            "https://api.github.com/repos/Khuraie/tML-Pocket-Launcher/releases?per_page=25",
            LauncherRelease.releaseApiUrl(isPreview = true),
        )
    }

    @Test fun parsesStableLatestReleaseAndMatchesFlavorApk() {
        val assets = JSONArray()
            .put(JSONObject().put("name", "SHA256SUMS.txt").put("browser_download_url", "https://example.invalid/SHA256SUMS.txt").put("size", 128))
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-antutu-arm64-v8a.apk").put("browser_download_url", "https://example.invalid/antutu-arm64.apk").put("size", 20000000))
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-arm64-v8a.apk").put("browser_download_url", "https://example.invalid/arm64.apk").put("size", 19000000))
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-armeabi-v7a.apk").put("browser_download_url", "https://example.invalid/arm32.apk").put("size", 18000000))
        val payload = JSONObject()
            .put("tag_name", "v0.2.1")
            .put("name", "tML Pocket Launcher v0.2.1")
            .put("body", "Stable release notes")
            .put("published_at", "2026-12-15T15:23:15Z")
            .put("draft", false)
            .put("prerelease", false)
            .put("assets", assets)

        val standard = LauncherRelease.parseReleaseResponse(
            body = payload.toString(),
            isPreview = false,
            abis = listOf("arm64-v8a", "armeabi-v7a"),
            isInferFlavor = false,
            isAntutuFlavor = false,
        )
        assertEquals("v0.2.1", standard.getString("tag"))
        assertFalse(standard.getBoolean("prerelease"))
        assertEquals("https://github.com/FireworkSky/tML-Pocket-Launcher/releases/tag/v0.2.1", standard.getString("htmlUrl"))
        assertEquals("tMLPocketLauncher-v0.2.1-arm64-v8a.apk", standard.getString("apkName"))

        val antutu = LauncherRelease.parseReleaseResponse(
            body = payload.toString(),
            isPreview = false,
            abis = listOf("arm64-v8a"),
            isInferFlavor = false,
            isAntutuFlavor = true,
        )
        assertEquals("tMLPocketLauncher-v0.2.1-antutu-arm64-v8a.apk", antutu.getString("apkName"))
    }

    @Test fun rejectsPrereleaseWhenCheckingStableChannel() {
        val payload = JSONObject()
            .put("tag_name", "0.2.1.47-preview")
            .put("draft", false)
            .put("prerelease", true)
            .put("assets", JSONArray())
        try {
            LauncherRelease.parseReleaseResponse(
                body = payload.toString(),
                isPreview = false,
                abis = listOf("arm64-v8a"),
                isInferFlavor = false,
            )
            fail("Expected stable channel to reject prerelease")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }

    @Test fun selectsLatestNonDraftPrereleaseOnPreviewChannel() {
        val previewAssets = JSONArray()
            .put(JSONObject().put("name", "tML-Pocket-v0.2.1.47-preview-arm32.apk").put("browser_download_url", "https://example.invalid/47-arm32.apk").put("size", 38000000))
            .put(JSONObject().put("name", "tML-Pocket-v0.2.1.47-preview-arm64.apk").put("browser_download_url", "https://example.invalid/47-arm64.apk").put("size", 17000000))
        val releases = JSONArray()
            .put(JSONObject().put("tag_name", "0.2.1.48-preview").put("draft", true).put("prerelease", true).put("assets", JSONArray()))
            .put(JSONObject().put("tag_name", "v0.2.2").put("draft", false).put("prerelease", false).put("assets", JSONArray()))
            .put(
                JSONObject()
                    .put("tag_name", "0.2.1.47-preview")
                    .put("name", "tML Pocket Launcher 0.2.1.47 preview")
                    .put("body", "Preview notes")
                    .put("published_at", "2026-12-23T01:00:00Z")
                    .put("html_url", "https://github.com/Khuraie/tML-Pocket-Launcher/releases/tag/0.2.1.47-preview")
                    .put("draft", false)
                    .put("prerelease", true)
                    .put("assets", previewAssets),
            )
            .put(JSONObject().put("tag_name", "0.2.1.46-preview").put("draft", false).put("prerelease", true).put("assets", JSONArray()))

        val arm64 = LauncherRelease.parseReleaseResponse(
            body = releases.toString(),
            isPreview = true,
            abis = listOf("arm64-v8a", "armeabi-v7a"),
            isInferFlavor = false,
        )
        assertEquals("0.2.1.47-preview", arm64.getString("tag"))
        assertTrue(arm64.getBoolean("prerelease"))
        assertEquals("https://github.com/Khuraie/tML-Pocket-Launcher/releases/tag/0.2.1.47-preview", arm64.getString("htmlUrl"))
        assertEquals("tML-Pocket-v0.2.1.47-preview-arm64.apk", arm64.getString("apkName"))

        val arm32 = LauncherRelease.parseReleaseResponse(
            body = releases.toString(),
            isPreview = true,
            abis = listOf("armeabi-v7a", "armeabi"),
            isInferFlavor = false,
        )
        assertEquals("tML-Pocket-v0.2.1.47-preview-arm32.apk", arm32.getString("apkName"))
    }

    @Test fun fallsBackCleanlyWhenGitHubTitleAndBodyAreNull() {
        val releases = JSONArray().put(
            JSONObject()
                .put("tag_name", "0.2.1.47-preview")
                .put("name", JSONObject.NULL)
                .put("body", JSONObject.NULL)
                .put("html_url", JSONObject.NULL)
                .put("published_at", JSONObject.NULL)
                .put("draft", false)
                .put("prerelease", true)
                .put("assets", JSONArray()),
        )
        val parsed = LauncherRelease.parseReleaseResponse(
            body = releases.toString(),
            isPreview = true,
            abis = listOf("arm64-v8a"),
            isInferFlavor = false,
        )
        assertEquals("0.2.1.47-preview", parsed.getString("title"))
        assertEquals("", parsed.getString("notes"))
        assertEquals("https://github.com/Khuraie/tML-Pocket-Launcher/releases/tag/0.2.1.47-preview", parsed.getString("htmlUrl"))
    }

    @Test fun throwsWhenPreviewFeedHasNoPrerelease() {
        val releases = JSONArray()
            .put(JSONObject().put("tag_name", "v0.2.1").put("draft", false).put("prerelease", false))
            .put(JSONObject().put("tag_name", "0.2.1.47-preview").put("draft", true).put("prerelease", true))
        try {
            LauncherRelease.parseReleaseResponse(
                body = releases.toString(),
                isPreview = true,
                abis = listOf("arm64-v8a"),
                isInferFlavor = false,
            )
            fail("Expected failure when no published prerelease exists")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }

    @Test fun comparesPreviewAndStableVersionsAccurately() {
        assertTrue(LauncherRelease.isNewerRelease("0.2.1.47-preview", "0.2.1.46", isPrerelease = true, installedIsPreview = true))
        assertFalse(LauncherRelease.isNewerRelease("0.2.1.46-preview", "0.2.1.46", isPrerelease = true, installedIsPreview = true))
        assertFalse(LauncherRelease.isNewerRelease("0.2.1.45-preview", "0.2.1.46", isPrerelease = true, installedIsPreview = true))
        assertTrue(LauncherRelease.isNewerRelease("0.2.1.46-preview.2", "0.2.1.46-preview.1", isPrerelease = true, installedIsPreview = true))
        assertTrue(LauncherRelease.isNewerRelease("0.2.1.46-preview.1", "0.2.1.46", isPrerelease = true, installedIsPreview = true))

        assertTrue(LauncherRelease.isNewerRelease("v0.2.2", "0.2.1.5", isPrerelease = false, installedIsPreview = false))
        assertFalse(LauncherRelease.isNewerRelease("v0.2.1.5", "0.2.1.5", isPrerelease = false, installedIsPreview = false))
        assertFalse(LauncherRelease.isNewerRelease("v0.2.1", "0.2.1.5", isPrerelease = false, installedIsPreview = false))
    }

    @Test fun selectsHighestSemverPrereleaseRegardlessOfApiOrder() {
        val releases = JSONArray()
            .put(JSONObject().put("tag_name", "0.2.1.46-preview").put("draft", false).put("prerelease", true).put("assets", JSONArray()))
            .put(JSONObject().put("tag_name", "0.2.1.48-preview").put("draft", true).put("prerelease", true).put("assets", JSONArray()))
            .put(JSONObject().put("tag_name", "0.2.1.47-preview.1").put("draft", false).put("prerelease", true).put("assets", JSONArray()))
            .put(JSONObject().put("tag_name", "0.2.1.47-preview.2+abc").put("draft", false).put("prerelease", true).put("assets", JSONArray()))
            .put(JSONObject().put("tag_name", "0.2.1.47-preview").put("draft", false).put("prerelease", true).put("assets", JSONArray()))

        val parsed = LauncherRelease.parseReleaseResponse(
            body = releases.toString(),
            isPreview = true,
            abis = listOf("arm64-v8a"),
            isInferFlavor = false,
        )
        assertEquals("0.2.1.47-preview.2+abc", parsed.getString("tag"))

        assertTrue(LauncherRelease.isNewerRelease("0.2.1.47-alpha.10.0", "0.2.1.47-alpha.2.1", isPrerelease = true, installedIsPreview = true))
        assertFalse(LauncherRelease.isNewerRelease("0.2.1.47-alpha.2.1", "0.2.1.47-alpha.10.0", isPrerelease = true, installedIsPreview = true))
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
