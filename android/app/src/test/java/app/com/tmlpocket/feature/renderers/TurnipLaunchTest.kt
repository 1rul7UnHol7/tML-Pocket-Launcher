package app.com.tmlpocket.feature.renderers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TurnipLaunchTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun failedPreparationLeavesNoFalseCrashMarker() {
        val marker = folder.root.resolve("pending")
        for (failure in listOf(UnsatisfiedLinkError(), IllegalStateException())) {
            val result = runCatching {
                TurnipDriver.prepareWithMarker(marker, "token") {
                    assertEquals("token", marker.readText())
                    throw failure
                }
            }
            assertSame(failure, result.exceptionOrNull())
            assertFalse(marker.exists())
        }
        assertFalse(TurnipDriver.prepareWithMarker(marker, "token") { false })
        assertFalse(marker.exists())
    }

    @Test fun successfulPreparationKeepsMarkerUntilFirstFrame() {
        val marker = folder.root.resolve("pending")
        try {
            assertTrue(TurnipDriver.prepareWithMarker(marker, "token") { true })
            assertEquals("token", marker.readText())
            TurnipDriver.markFirstFrame()
            assertFalse(marker.exists())
        } finally {
            TurnipDriver.prepareWithMarker(marker, "token") { false }
        }
    }

    @Test fun nonAdrenoAllowsImportedVulkanDriversButNotBundledTurnip() {
        val installed = setOf("panvk-custom-1")
        assertTrue(TurnipDriver.isDriverSelectable("system", customVulkanSupported = true, adrenoSupported = false, installed))
        assertTrue(TurnipDriver.isDriverSelectable("panvk-custom-1", customVulkanSupported = true, adrenoSupported = false, installed))
        assertFalse(TurnipDriver.isDriverSelectable("turnip", customVulkanSupported = true, adrenoSupported = false, installed))
        assertTrue(TurnipDriver.isDriverSelectable("turnip", customVulkanSupported = true, adrenoSupported = true, installed))
        assertFalse(TurnipDriver.isDriverSelectable("panvk-custom-1", customVulkanSupported = false, adrenoSupported = false, installed))
    }
}
