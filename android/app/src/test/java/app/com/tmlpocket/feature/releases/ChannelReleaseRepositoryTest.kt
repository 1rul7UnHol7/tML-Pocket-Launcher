package app.com.tmlpocket.feature.releases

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
}
