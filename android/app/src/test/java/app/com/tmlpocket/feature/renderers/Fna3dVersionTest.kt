package app.com.tmlpocket.feature.renderers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Fna3dVersionTest {
    @Test
    fun builtInRenderersUseOnlyBundledLibraries() {
        for (renderer in listOf("native", "vulkan")) {
            fun library(id: String?) = Fna3dVersion.forLaunch(id, renderer, emptyList()).library
            assertEquals("FNA3D_sdl3", library(null))
            assertEquals("FNA3D_sdl3", library("unknown"))
            assertEquals("FNA3D_sdl3", library("current"))
            assertEquals("FNA3D_017", library("0.1.17"))
            assertEquals("FNA3D_016", library("0.1.16"))
        }
        assertFalse(Fna3dVersion.V016.supportsVulkanAstc)
        assertTrue(Fna3dVersion.V017.supportsVulkanAstc)
    }

    @Test
    fun pluginCompatibilityUsesTheDeclaredBackend() {
        val plugin = RendererPluginOption("dev.test:custom", "dev.test", null, "custom", "Test", "", RendererBackend.DXVK)
        fun select(option: RendererPluginOption) = Fna3dVersion.forLaunch("0.1.16", option.identity, listOf(option))
        assertEquals(Fna3dVersion.CURRENT, select(plugin))
        assertEquals(Fna3dVersion.V016, select(plugin.copy(backend = RendererBackend.ANGLE)))
        assertEquals(Fna3dVersion.CURRENT, Fna3dVersion.forLaunch("0.1.16", plugin.identity, emptyList()))
    }
}
