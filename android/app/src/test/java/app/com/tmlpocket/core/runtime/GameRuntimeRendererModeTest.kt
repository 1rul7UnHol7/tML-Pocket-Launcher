package app.com.tmlpocket.core.runtime

import app.com.tmlpocket.feature.launcher.LauncherController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GameRuntimeRendererModeTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun glesFastModeEnablesOptimizationsWhileKeepingAngleMapBufferRangeOff() {
        val nativeFast = GameRuntime.glesModeEnvironment(
            glesMode = "fast",
            isAngle = false,
            supportsAstc = true,
            glesDiscardTargetsPref = true,
        )
        assertEquals("1", nativeFast["TML_GLES_NO_ERROR"])
        assertEquals("1", nativeFast["FNA3D_OPENGL_USE_MAP_BUFFER_RANGE"])
        assertEquals("1", nativeFast["TML_GLES_TEXTURE_STORAGE"])
        assertEquals("1", nativeFast["TML_GLES_SAMPLER_OBJECTS"])
        assertEquals("0", nativeFast["TML_GLES_FORCE_30"])
        assertEquals("1", nativeFast["TML_GLES_DISCARD_TARGETS"])
        assertEquals("1", nativeFast["TML_GLES_DISCARD_DEPTH"])

        val angleFast = GameRuntime.glesModeEnvironment(
            glesMode = "fast",
            isAngle = true,
            supportsAstc = true,
            glesDiscardTargetsPref = true,
        )
        assertEquals("1", angleFast["TML_GLES_NO_ERROR"])
        assertEquals("0", angleFast["FNA3D_OPENGL_USE_MAP_BUFFER_RANGE"])
    }

    @Test
    fun glesCompatibleModeForcesSafeGles30AndDisablesNoErrorAndTbdrDiscard() {
        val compat = GameRuntime.glesModeEnvironment(
            glesMode = "compatible",
            isAngle = false,
            supportsAstc = true,
            glesDiscardTargetsPref = true,
        )
        assertEquals("0", compat["TML_GLES_NO_ERROR"])
        assertEquals("0", compat["FNA3D_OPENGL_USE_MAP_BUFFER_RANGE"])
        assertEquals("0", compat["TML_GLES_TEXTURE_STORAGE"])
        assertEquals("0", compat["TML_GLES_SAMPLER_OBJECTS"])
        assertEquals("1", compat["TML_GLES_FORCE_30"])
        assertEquals("0", compat["TML_GLES_DISCARD_TARGETS"])
        assertEquals("0", compat["TML_GLES_DISCARD_DEPTH"])
    }

    @Test
    fun vulkanModeEnvironmentSwitchesFastAndCompatibleHints() {
        val fast = GameRuntime.vulkanModeEnvironment("fast")
        assertEquals("1", fast["TML_VULKAN_UMA_BUFFERS"])
        assertEquals("1", fast["TML_VULKAN_BATCH_INIT_BARRIERS"])
        assertEquals("1", fast["TML_VULKAN_SINGLE_SUBMIT"])
        assertEquals("1", fast["TML_VULKAN_PREROTATE"])
        assertFalse(fast.containsKey("TML_VULKAN_MAILBOX"))

        val compat = GameRuntime.vulkanModeEnvironment("compatible")
        assertEquals("0", compat["TML_VULKAN_UMA_BUFFERS"])
        assertEquals("0", compat["TML_VULKAN_BATCH_INIT_BARRIERS"])
        assertEquals("0", compat["TML_VULKAN_SINGLE_SUBMIT"])
        assertEquals("0", compat["TML_VULKAN_PREROTATE"])
        assertEquals("0", compat["TML_VULKAN_MAILBOX"])
        assertEquals("0", compat["FNA3D_VULKAN_FORCE_MAILBOX_VSYNC"])
    }

    @Test
    fun clearShaderCachesRemovesOnlyShaderAndPipelineArtifacts() {
        val cacheDir = temp.newFolder("app-cache")
        val shaderDirs = listOf(
            "egl-blob-cache",
            "angle-blob-cache",
            "turnip-shader-cache",
            "dxvk-state-cache",
            "gl-program-cache",
            "dxbc-cache",
        )
        shaderDirs.forEach { dir ->
            File(File(cacheDir, dir), "nested/entry.bin").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(128))
            }
        }
        val legacyPipe = File(cacheDir, "vk_pipeline_cache.bin").apply { writeBytes(ByteArray(256)) }
        val keyedPipe = File(cacheDir, "vk_pipeline_5143_07500000_0001_00403000_abcd.bin").apply { writeBytes(ByteArray(512)) }
        val tmpPipe = File(cacheDir, "vk_pipeline_cache.bin.tmp").apply { writeBytes(ByteArray(64)) }

        // Unrelated data must never be deleted.
        val astcDir = File(cacheDir, "astc-cache").apply { mkdirs() }
        val astcEntry = File(astcDir, "tex.astc").apply { writeBytes(ByteArray(32)) }
        val otherFile = File(cacheDir, "important.json").apply { writeText("{}") }

        val (deleted, freedBytes) = LauncherController.clearShaderCaches(cacheDir)
        assertEquals(9, deleted)
        assertEquals(6L * 128L + 256L + 512L + 64L, freedBytes)
        shaderDirs.forEach { assertFalse("$it should be removed", File(cacheDir, it).exists()) }
        assertFalse(legacyPipe.exists())
        assertFalse(keyedPipe.exists())
        assertFalse(tmpPipe.exists())
        assertTrue(astcEntry.isFile)
        assertTrue(otherFile.isFile)
    }
}
