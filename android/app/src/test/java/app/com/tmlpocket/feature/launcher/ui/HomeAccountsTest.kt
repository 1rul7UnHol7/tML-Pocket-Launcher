package app.com.tmlpocket.feature.launcher.ui

import org.junit.Assert.*
import org.junit.Test

class HomeAccountsTest {
    private val steam = HomeAccount("steam", "ready", "76561198012345678", "Player")
    private val gog = HomeAccount("gog", "ready", "9876543210123456789", "GOG Player")

    @Test fun showsSignedInPlatformEvenIfGameSourceDiffers() {
        val guest = steam.copy(phase = "signedOut")
        assertSame(gog, listOf(guest, gog).primaryAccount("steam"))
        assertSame(steam, listOf(steam, gog.copy(phase = "signedOut")).primaryAccount("android"))
    }

    @Test fun steamLaunchActionNeverClaimsALocalAccount() {
        val external = HomeAccount("steam", "external")
        assertEquals("Launch Steam client", external.status)
        assertFalse(external.ready)
        assertNull(listOf(external).primaryAccount("steam"))
    }

    @Test fun bothReadyPreferGameSourceThenSteam() {
        val both = listOf(steam, gog)
        assertSame(gog, both.primaryAccount("gog"))
        assertSame(steam, both.primaryAccount("steam"))
        assertSame(steam, both.primaryAccount("android"))
    }

    @Test fun inactiveSessionsNeverShowOldIdentity() {
        for (phase in listOf("signedOut", "error", "disconnected", "reconnecting", "guard", "unknown")) {
            assertNull(listOf(steam.copy(phase = phase), gog.copy(phase = "signedOut")).primaryAccount("steam"))
        }
    }

    @Test fun missingAvatarDoesNotHideIdOrChangeSignInState() {
        assertEquals("", gog.avatar)
        assertTrue(gog.ready)
        assertEquals("9876543210123456789", listOf(gog).primaryAccount("")?.id)
    }

    @Test fun acceptsOfficialAvatarHostsOnlyOverHttps() {
        assertTrue(SteamWorkshopPreview.isAllowed("https://images.gog-statics.com/abc_avm2.jpg"))
        assertTrue(SteamWorkshopPreview.isAllowed("https://avatars.steamstatic.com/abc_medium.jpg"))
        assertFalse(SteamWorkshopPreview.isAllowed("http://images.gog-statics.com/abc.jpg"))
        assertFalse(SteamWorkshopPreview.isAllowed("https://images.gog-statics.com.invalid/abc.jpg"))
    }
}
