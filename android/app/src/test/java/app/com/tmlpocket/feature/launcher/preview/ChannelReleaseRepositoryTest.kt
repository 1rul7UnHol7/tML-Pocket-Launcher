package app.com.tmlpocket.feature.launcher.preview

import app.com.tmlpocket.feature.releases.ReleaseRelation
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelReleaseRepositoryTest {
    @Test fun comparesPreviewRevisionsOnSameBaseVersion() {
        assertEquals(
            ReleaseRelation.NEWER,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.1.33-preview.2",
                isPrerelease = true,
                installedVersion = "0.1.33-preview.1",
                installedIsPreview = true,
            ),
        )
        assertEquals(
            ReleaseRelation.OLDER,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.1.33-preview.1",
                isPrerelease = true,
                installedVersion = "0.1.33-preview.2",
                installedIsPreview = true,
            ),
        )
        assertEquals(
            ReleaseRelation.CURRENT,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.1.33-preview.2",
                isPrerelease = true,
                installedVersion = "0.1.33-preview.2",
                installedIsPreview = true,
            ),
        )
        assertEquals(
            ReleaseRelation.NEWER,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.1.33-preview.10",
                isPrerelease = true,
                installedVersion = "0.1.33-preview.2",
                installedIsPreview = true,
            ),
        )
    }

    @Test fun handlesUnnumberedPreviewTagAndChannelDifferences() {
        assertEquals(
            ReleaseRelation.CURRENT,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.2.0-preview",
                isPrerelease = true,
                installedVersion = "0.2.0",
                installedIsPreview = true,
            ),
        )
        assertEquals(
            ReleaseRelation.NEWER,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.2.0-preview.1",
                isPrerelease = true,
                installedVersion = "0.2.0",
                installedIsPreview = true,
            ),
        )
        assertEquals(
            ReleaseRelation.NEWER,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.2.0",
                isPrerelease = false,
                installedVersion = "0.2.0",
                installedIsPreview = true,
            ),
        )
        assertEquals(
            ReleaseRelation.OLDER,
            ChannelReleaseRepository.relationToInstalled(
                releaseTag = "v0.1.99-preview.5",
                isPrerelease = true,
                installedVersion = "0.2.0",
                installedIsPreview = true,
            ),
        )
    }

    @Test fun selectsPreviewApkMatchingDeviceAbi() {
        val assets = JSONArray()
            .put(JSONObject().put("name", "tML-Pocket-v0.2.1.41-preview-arm64.apk").put("browser_download_url", "https://example.invalid/arm64.apk").put("size", 17088428))
            .put(JSONObject().put("name", "tML-Pocket-v0.2.1.41-preview-arm32.apk").put("browser_download_url", "https://example.invalid/arm32.apk").put("size", 38264167))
        val releases = JSONArray().put(
            JSONObject()
                .put("tag_name", "0.2.1.41-preview")
                .put("prerelease", true)
                .put("assets", assets),
        )

        val arm64 = ChannelReleaseRepository.parseReleasesArray(releases, false, 0L, listOf("arm64-v8a", "armeabi-v7a")).preview.single()
        val arm32 = ChannelReleaseRepository.parseReleasesArray(releases, false, 0L, listOf("armeabi-v7a", "armeabi")).preview.single()

        assertEquals("tML-Pocket-v0.2.1.41-preview-arm64.apk", arm64.apkName)
        assertEquals("tML-Pocket-v0.2.1.41-preview-arm32.apk", arm32.apkName)
    }

    @Test fun parsesStableAndPreviewFromSeparateRepositoriesAndMatchesFlavor() {
        val stableAssets = JSONArray()
            .put(JSONObject().put("name", "SHA256SUMS.txt").put("browser_download_url", "https://example.invalid/SHA256SUMS.txt").put("size", 339))
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-antutu-arm64-v8a.apk").put("browser_download_url", "https://example.invalid/antutu.apk").put("size", 12809619))
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-arm64-v8a.apk").put("browser_download_url", "https://example.invalid/standard.apk").put("size", 12809423))
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-armeabi-v7a.apk").put("browser_download_url", "https://example.invalid/arm32.apk").put("size", 34584570))
        val stableFeed = JSONArray()
            .put(JSONObject().put("tag_name", "v0.2.1").put("name", JSONObject.NULL).put("body", JSONObject.NULL).put("draft", false).put("prerelease", false).put("assets", stableAssets))
            .put(JSONObject().put("tag_name", "v0.1.17-renderers.2").put("draft", false).put("prerelease", true).put("assets", JSONArray()))
            .put(JSONObject().put("tag_name", "v0.2.2").put("draft", true).put("prerelease", false).put("assets", JSONArray()))

        val previewAssets = JSONArray()
            .put(JSONObject().put("name", "tML-Pocket-v0.2.1.50-preview-arm32.apk").put("browser_download_url", "https://example.invalid/p50-arm32.apk").put("size", 38000000))
            .put(JSONObject().put("name", "tML-Pocket-v0.2.1.50-preview-arm64.apk").put("browser_download_url", "https://example.invalid/p50-arm64.apk").put("size", 17000000))
        val previewFeed = JSONArray()
            .put(JSONObject().put("tag_name", "0.2.1.50-preview").put("draft", false).put("prerelease", true).put("assets", previewAssets))
            .put(JSONObject().put("tag_name", "v0.2.0").put("draft", false).put("prerelease", false).put("assets", JSONArray()))

        val standard = ChannelReleaseRepository.parseChannelCatalog(
            stableArray = stableFeed,
            previewArray = previewFeed,
            fromCache = false,
            fetchedAtMs = 1L,
            abis = listOf("arm64-v8a", "armeabi-v7a"),
            isAntutuFlavor = false,
        )
        assertEquals(1, standard.stable.size)
        assertEquals("v0.2.1", standard.stable.single().tag)
        assertEquals("v0.2.1", standard.stable.single().title)
        assertEquals("", standard.stable.single().body)
        assertEquals("https://github.com/FireworkSky/tML-Pocket-Launcher/releases/tag/v0.2.1", standard.stable.single().htmlUrl)
        assertEquals("tMLPocketLauncher-v0.2.1-arm64-v8a.apk", standard.stable.single().apkName)

        assertEquals(1, standard.preview.size)
        assertEquals("0.2.1.50-preview", standard.preview.single().tag)
        assertEquals("https://github.com/Khuraie/tML-Pocket-Launcher/releases/tag/0.2.1.50-preview", standard.preview.single().htmlUrl)
        assertEquals("tML-Pocket-v0.2.1.50-preview-arm64.apk", standard.preview.single().apkName)

        val antutu = ChannelReleaseRepository.parseChannelCatalog(
            stableArray = stableFeed,
            previewArray = previewFeed,
            fromCache = false,
            fetchedAtMs = 1L,
            abis = listOf("arm64-v8a"),
            isAntutuFlavor = true,
        )
        assertEquals("tMLPocketLauncher-v0.2.1-antutu-arm64-v8a.apk", antutu.stable.single().apkName)

        val inferAssets = JSONArray()
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-arm64-v8a.apk").put("browser_download_url", "https://example.invalid/std.apk").put("size", 12809423))
            .put(JSONObject().put("name", "tMLPocketLauncher-v0.2.1-infer-arm64-v8a.apk").put("browser_download_url", "https://example.invalid/infer.apk").put("size", 12809500))
        val inferFeed = JSONArray()
            .put(JSONObject().put("tag_name", "v0.2.1").put("draft", false).put("prerelease", false).put("assets", inferAssets))
        val infer = ChannelReleaseRepository.parseChannelCatalog(
            stableArray = inferFeed,
            previewArray = JSONArray(),
            fromCache = false,
            fetchedAtMs = 1L,
            abis = listOf("arm64-v8a"),
            isAntutuFlavor = false,
            isInferFlavor = true,
        )
        assertEquals("tMLPocketLauncher-v0.2.1-infer-arm64-v8a.apk", infer.stable.single().apkName)
    }
}
