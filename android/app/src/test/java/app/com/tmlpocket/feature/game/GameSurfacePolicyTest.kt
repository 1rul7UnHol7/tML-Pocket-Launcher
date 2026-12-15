package app.com.tmlpocket.feature.game

import org.junit.Assert.assertFalse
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
}
