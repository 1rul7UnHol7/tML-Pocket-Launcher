package app.com.tmlpocket.feature.renderers

import java.io.File

object RendererLaunchEnvironment {
    private const val TURNIP_DXVK_CONFIG = "dxvk.tilerMode = False"
    // Verified against MobileGlues settings.h: enableANGLE=0 (DisableIfPossible),
    // enableNoError=0 (Auto), maxGlslCacheSize=64 (MiB; missing config.json forces 0).
    private const val DEFAULT_MOBILEGLUES_CONFIG =
        """{"enableANGLE":0,"enableNoError":0,"maxGlslCacheSize":64}"""

    fun dxvkConfig(
        useTurnip: Boolean,
        cpuCores: Int = Runtime.getRuntime().availableProcessors(),
    ): String = buildList {
        val compilerThreads = if (cpuCores <= 6) 2 else 3
        add("dxvk.numCompilerThreads = $compilerThreads")
        add("dxvk.enableGraphicsPipelineLibrary = Auto")
        if (useTurnip) {
            add(TURNIP_DXVK_CONFIG)
        }
    }.joinToString("; ")

    fun dxvkTurnipConfig(cpuCores: Int = Runtime.getRuntime().availableProcessors()): String =
        dxvkConfig(useTurnip = true, cpuCores = cpuCores)

    fun forRenderer(
        renderer: StagedRenderer?,
        cacheRoot: File? = null,
        diagnostics: Boolean = false,
        driverId: String? = "system",
    ): Map<String, String> =
        if (renderer == null) emptyMap()
        else buildMap {
            if (renderer.backend == RendererBackend.DXVK) {
                put("DXVK_DXGI_PATH", File(renderer.libraryDirectory, "libdxvk_dxgi.so").absolutePath)
                put("DXVK_D3D11_PATH", File(renderer.libraryDirectory, "libdxvk_d3d11.so").absolutePath)
                put("DXVK_LOG_PATH", "none")
                put("DXVK_LOG_LEVEL", if (diagnostics) "info" else "warn")
                if (cacheRoot != null && !driverId.isNullOrBlank()) {
                    val stateCache = File(File(cacheRoot, "dxvk-state-cache"), driverId)
                    if (stateCache.isDirectory || stateCache.mkdirs()) {
                        put("DXVK_STATE_CACHE_PATH", stateCache.absolutePath)
                    }
                }
                put("TML_VULKAN_GLES_FALLBACK", "1")
                put("FNA3D_FORCE_DRIVER", "D3D11")
                return@buildMap
            }
            put("FNA3D_OPENGL_DRIVER", renderer.backend.id)
            put("RALCORE_NATIVEDIR", renderer.libraryDirectory.absolutePath)
            when (renderer.backend) {
                RendererBackend.GL4ES -> {
                    put("FNA3D_OPENGL_LIBRARY", File(renderer.libraryDirectory, "libGL_gl4es.so").absolutePath)
                    // GL4ES exposes desktop GL to FNA3D and selects its GLES backend at library load.
                    put("FNA3D_OPENGL_FORCE_ES3", "0")
                    put("LIBGL_ES", "3")
                    put("FNA3D_MOJOSHADER_PROFILE", "glsl120")
                    if (!diagnostics) put("LIBGL_NOERROR", "1")
                    if (cacheRoot != null) {
                        val psaDir = File(cacheRoot, "gl4es-psa")
                        if (psaDir.isDirectory || psaDir.mkdirs()) {
                            put("LIBGL_PSA_FOLDER", psaDir.absolutePath)
                        }
                    }
                }
                RendererBackend.MOBILEGL -> {
                    put("FNA3D_OPENGL_LIBRARY", File(renderer.libraryDirectory, "libMobileGL.so").absolutePath)
                    put("FNA3D_OPENGL_FORCE_ES3", "0")
                    put("FNA3D_OPENGL_FORCE_CORE_PROFILE", "1")
                    // DirectGLES needs explicit varyings for texture coordinates.
                    put("FNA3D_MOJOSHADER_PROFILE", "glsles3")
                    put("MOBILEGL_BACKEND_TYPE", "DirectGLES")
                }
                RendererBackend.MOBILEGLUES -> {
                    put("FNA3D_OPENGL_LIBRARY", File(renderer.libraryDirectory, "libmobileglues.so").absolutePath)
                    put("FNA3D_OPENGL_FORCE_ES3", "0")
                    put("FNA3D_MOJOSHADER_PROFILE", "glsles3")
                    val mgDir = (if (cacheRoot != null) File(cacheRoot, "mobileglues") else File(renderer.libraryDirectory, "mg-data"))
                        .apply { mkdirs() }
                    val configFile = File(mgDir, "config.json")
                    if (!configFile.exists()) {
                        runCatching { configFile.writeText(DEFAULT_MOBILEGLUES_CONFIG) }
                    }
                    put("MG_DIR_PATH", mgDir.absolutePath)
                }
                RendererBackend.ANGLE -> {
                    put("FNA3D_OPENGL_LIBRARY", File(renderer.libraryDirectory, "libGLESv2_angle.so").absolutePath)
                    // Keep glMapBufferRange disabled on Vulkan-translated ANGLE to prevent
                    // unsynchronized dynamic buffer hazards / Adreno KGSL GPU faults on NOOVERWRITE.
                    put("FNA3D_OPENGL_USE_MAP_BUFFER_RANGE", "0")
                    if (cacheRoot != null && !driverId.isNullOrBlank()) {
                        val blobDir = File(File(cacheRoot, "angle-blob-cache"), driverId)
                        if (blobDir.isDirectory || blobDir.mkdirs()) {
                            put("TML_EGL_BLOB_CACHE_DIR", blobDir.absolutePath)
                        }
                    }
                }
                RendererBackend.DXVK -> Unit
            }
        }
}
