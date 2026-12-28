package app.com.tmlpocket.feature.stores.deck

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamOnlineInstallTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyUseAndroidLibrariesFromTheDedicatedArchive() {
        assertTrue(SteamOnlineInstall.includes("androidarm64/libsteamclient.so"))
        assertTrue(SteamOnlineInstall.includes("androidarm64/libsteamnetworkingsockets.so"))
        for (name in listOf("linuxarm64/steamclient.so", "androidarm64/steamservice.so",
            "androidarm64/../libsteamclient.so", "androidarm64/libsteam_api.so", "libsteamclient.so"))
            assertFalse(SteamOnlineInstall.includes(name))
    }

    @Test fun rejectMissingOrDamagedClientAndMissingSdk() {
        val storage = folder.newFolder()
        val dir = SteamOnlineInstall.directory(storage)
        assertFalse(SteamOnlineInstall.ready(dir))
        dir.mkdir()
        dir.resolve("libsteamclient.so").writeText("bad")
        assertFalse(SteamOnlineInstall.ready(dir))
        assertFalse(SteamOnlineInstall.supported(storage.path))
    }
}
