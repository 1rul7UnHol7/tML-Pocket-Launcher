package app.com.tmlpocket.feature.releases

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
}
