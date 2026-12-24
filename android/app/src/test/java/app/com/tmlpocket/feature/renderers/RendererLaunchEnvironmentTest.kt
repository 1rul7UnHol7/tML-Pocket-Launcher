package app.com.tmlpocket.feature.renderers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RendererLaunchEnvironmentTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun dxvkLeavesFrameLatencyAndCompilerThreadsAtNativeDefaults() {
        val libDir = temp.newFolder("dxvk-libs")
        val cacheDir = temp.newFolder("cache")
        val staged = StagedRenderer("dev.tml:dxvk", RendererBackend.DXVK, libDir)

        val normal = RendererLaunchEnvironment.forRenderer(staged, cacheRoot = cacheDir, diagnostics = false)
        assertEquals("none", normal["DXVK_LOG_PATH"])
        assertEquals("warn", normal["DXVK_LOG_LEVEL"])
        assertFalse(normal.containsKey("DXVK_CONFIG"))

        val diag = RendererLaunchEnvironment.forRenderer(staged, cacheRoot = cacheDir, diagnostics = true)
        assertEquals("info", diag["DXVK_LOG_LEVEL"])
        assertFalse(diag.containsKey("DXVK_CONFIG"))

        assertEquals(
            "dxvk.numCompilerThreads = 2; dxvk.enableGraphicsPipelineLibrary = Auto",
            RendererLaunchEnvironment.dxvkConfig(useTurnip = false, cpuCores = 6),
        )
        assertEquals(
            "dxvk.numCompilerThreads = 3; dxvk.enableGraphicsPipelineLibrary = Auto",
            RendererLaunchEnvironment.dxvkConfig(useTurnip = false, cpuCores = 8),
        )
        assertEquals(
            "dxvk.numCompilerThreads = 3; dxvk.enableGraphicsPipelineLibrary = Auto; dxvk.tilerMode = False",
            RendererLaunchEnvironment.dxvkConfig(useTurnip = true, cpuCores = 8),
        )
        assertTrue(RendererLaunchEnvironment.dxvkTurnipConfig(cpuCores = 8).contains("dxvk.tilerMode = False"))

        val noCacheRoot = temp.newFolder("no-system-cache")
        val withoutDriver = RendererLaunchEnvironment.forRenderer(staged, cacheRoot = noCacheRoot, driverId = null)
        assertFalse(withoutDriver.containsKey("DXVK_STATE_CACHE_PATH"))
        assertFalse(File(noCacheRoot, "dxvk-state-cache").exists())
    }

    @Test
    fun gl4esUsesInternalPsaCacheAndDisablesErrorStallsOutsideDiagnostics() {
        val libDir = temp.newFolder("gl4es-libs")
        val cacheDir = temp.newFolder("cache")
        val staged = StagedRenderer("dev.tml:gl4es", RendererBackend.GL4ES, libDir)

        val normal = RendererLaunchEnvironment.forRenderer(staged, cacheRoot = cacheDir, diagnostics = false)
        assertEquals("1", normal["LIBGL_NOERROR"])
        val psaDir = File(cacheDir, "gl4es-psa")
        assertEquals(psaDir.absolutePath, normal["LIBGL_PSA_FOLDER"])
        assertTrue(psaDir.isDirectory)

        val diag = RendererLaunchEnvironment.forRenderer(staged, cacheRoot = cacheDir, diagnostics = true)
        assertFalse(diag.containsKey("LIBGL_NOERROR"))
    }

    @Test
    fun mobileGluesPersistsCacheInCacheDirAndSeedsConfigWithoutOverwriting() {
        val libDir = temp.newFolder("mg-libs")
        val cacheDir = temp.newFolder("cache")
        val staged = StagedRenderer("dev.tml:mg", RendererBackend.MOBILEGLUES, libDir)

        val env = RendererLaunchEnvironment.forRenderer(staged, cacheRoot = cacheDir)
        val mgDir = File(cacheDir, "mobileglues")
        assertEquals(mgDir.absolutePath, env["MG_DIR_PATH"])
        val configFile = File(mgDir, "config.json")
        assertTrue(configFile.isFile)
        assertEquals("""{"enableANGLE":0,"enableNoError":0,"maxGlslCacheSize":64}""", configFile.readText())

        configFile.writeText("""{"maxGlslCacheSize":128}""")
        RendererLaunchEnvironment.forRenderer(staged, cacheRoot = cacheDir)
        assertEquals("""{"maxGlslCacheSize":128}""", configFile.readText())
    }

    @Test
    fun angleDisablesMapBufferRangeAndConfiguresBlobCache() {
        val libDir = temp.newFolder("angle-libs")
        val cacheDir = temp.newFolder("angle-cache")
        val staged = StagedRenderer("dev.tml:angle", RendererBackend.ANGLE, libDir)

        val env = RendererLaunchEnvironment.forRenderer(staged, cacheRoot = cacheDir)
        assertEquals("0", env["FNA3D_OPENGL_USE_MAP_BUFFER_RANGE"])
        assertEquals(File(libDir, "libGLESv2_angle.so").absolutePath, env["FNA3D_OPENGL_LIBRARY"])
        assertEquals(File(File(cacheDir, "angle-blob-cache"), "system").absolutePath, env["TML_EGL_BLOB_CACHE_DIR"])
    }
}
