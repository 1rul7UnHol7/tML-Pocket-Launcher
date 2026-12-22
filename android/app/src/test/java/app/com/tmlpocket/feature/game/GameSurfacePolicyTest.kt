package app.com.tmlpocket.feature.game

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSurfacePolicyTest {
    @Test fun useStandardSurfaceByDefault() {
        for (api in listOf(28, 29, 35, 36))
            assertFalse(GameSurfacePolicy.retainForLoading(api, false))
    }

    @Test fun backgroundLoadingRequiresAndroidTenAndOptIn() {
        assertFalse(GameSurfacePolicy.retainForLoading(28, true))
        assertTrue(GameSurfacePolicy.retainForLoading(29, true))
        assertTrue(GameSurfacePolicy.retainForLoading(36, true))
    }

    @Test fun computeFittedSurfaceSizeHandlesPillarboxLetterboxAndNearMatch() {
        assertEquals(960 to 720, GameSurfacePolicy.computeFittedSurfaceSize(1600, 720, 800, 600))
        assertEquals(1440 to 1080, GameSurfacePolicy.computeFittedSurfaceSize(2400, 1080, 800, 600))
        assertEquals(1920 to 1080, GameSurfacePolicy.computeFittedSurfaceSize(2400, 1080, 1280, 720))
        assertEquals(2048 to 922, GameSurfacePolicy.computeFittedSurfaceSize(2048, 1536, 1600, 720))
        // Rounded 20:9 (1066x480 -> 1599x720) snaps cleanly to 1600x720 instead of a 1px sliver.
        assertEquals(1600 to 720, GameSurfacePolicy.computeFittedSurfaceSize(1600, 720, 1066, 480))
        assertEquals(1600 to 720, GameSurfacePolicy.computeFittedSurfaceSize(1600, 720, 1600, 720))
    }

    @Test fun resolveAspectTargetRespectsOptInDecoupledAndModes() {
        val custom800 = JSONObject()
            .put("keepAspectRatio", true)
            .put("customResolutionEnabled", true)
            .put("customResolutionWidth", 800)
            .put("customResolutionHeight", 600)
        assertEquals(800 to 600, GameSurfacePolicy.resolveAspectTarget(custom800))

        assertNull(GameSurfacePolicy.resolveAspectTarget(JSONObject(custom800.toString()).put("keepAspectRatio", false)))
        assertNull(GameSurfacePolicy.resolveAspectTarget(JSONObject(custom800.toString()).put("decoupledWorldScale", true)))

        val fixed = JSONObject().put("keepAspectRatio", true).put("fixed1080p", true)
        assertEquals(2400 to 1080, GameSurfacePolicy.resolveAspectTarget(fixed))

        val percentOnly = JSONObject().put("keepAspectRatio", true).put("renderResolutionPercent", 70)
        assertNull(GameSurfacePolicy.resolveAspectTarget(percentOnly))
    }
}
