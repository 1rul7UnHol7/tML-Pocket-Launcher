package app.com.tmlpocket.feature.releases

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamCloudRegionTest {
    @Test fun networkTakesPrecedence() {
        assertTrue(isMainlandChina("cn", "US"))
        for (network in listOf("HK", "MO", "TW", "JP", "US")) {
            assertFalse(isMainlandChina(network, "CN"))
        }
    }

    @Test fun wifiOnlyUsesSystemRegion() {
        for (network in listOf(null, "", "unknown")) {
            assertTrue(isMainlandChina(network, "CN"))
            assertFalse(isMainlandChina(network, "HK"))
            assertFalse(isMainlandChina(network, ""))
        }
    }
}
