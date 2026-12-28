package app.com.tmlpocket.feature.launcher.requests

import app.com.tmlpocket.feature.installation.domain.InstalledGame
import app.com.tmlpocket.feature.installation.domain.TerrariaSource
import app.com.tmlpocket.feature.launcher.requests.DeckLaunchCheck.Blocked
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DeckRequestsTest {
    private val game = InstalledGame(File("tml"), File("terraria"), File("content"), "v1", TerrariaSource.ANDROID)

    @Test fun missingOrIncompatiblePackagesBlockTheAndroidLaunch() {
        assertEquals(Blocked.INSTANCE, checkDeckLaunch(false, { error("stale") }, { error("stale") }, { false }))
        for (tml in listOf(true, false)) {
            assertEquals(if (tml) Blocked.TERRARIA else Blocked.TML,
                checkDeckLaunch(true, { null }, { JSONObject().put("tml", if (tml) "v1" else JSONObject.NULL) },
                    { error("no installation") }))
        }
    }

    @Test fun androidAssetsCanBeInitializedAfterSteamExits() {
        val status = JSONObject().put("tml", "v1").put("androidNeedsInitialization", true)
        fun check() = checkDeckLaunch(true, { null }, { status }, { true })
        assertEquals(Blocked.TERRARIA, check())
        status.put("ready", true)
        assertEquals(DeckLaunchCheck.Ready("v1"), check())
    }

    @Test fun handoffRequiresRuntimeAndEligibleAssets() {
        fun check(installed: InstalledGame, runtime: Boolean) =
            checkDeckLaunch(true, { installed }, { error("already validated") }, { runtime })
        assertEquals(Blocked.VERIFICATION, check(game.copy(requiresSteamVerification = true), true))
        assertEquals(Blocked.RUNTIME, check(game, false))
        assertEquals(DeckLaunchCheck.Ready("v1"), check(game, true))
    }
}
