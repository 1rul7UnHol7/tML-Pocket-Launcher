package app.com.tmlpocket.feature.renderers

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.Log
import app.com.tmlpocket.feature.launcher.EngineEffectsConfig
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.FutureTask
import org.tukaani.xz.XZInputStream

object TurnipDriver {
    private const val TAG = "tMLPocketTurnip"
    private const val DRIVER_TAG = "turnip-51359de9"

    @Volatile private var libraryLoaded = false
    @Volatile private var turboRequested = false
    @Volatile private var activeMarker: File? = null

    // The custom loader is currently enabled on 4 KiB page-size devices.
    val compatible: Boolean by lazy {
        Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a" &&
            Os.sysconf(OsConstants._SC_PAGESIZE) == 4096L && runCatching {
                val knownRenderer = EngineEffectsConfig.cachedGpuRenderer
                if (knownRenderer.isNotEmpty()) {
                    knownRenderer.contains("Adreno", ignoreCase = true)
                } else {
                    // Leave SDL's render thread and Compose's EGL context untouched.
                    val probe = FutureTask { isAdreno() }
                    Thread(probe, "Turnip GPU check").start()
                    probe.get()
                }
            }.getOrDefault(false)
    }

    private fun isAdreno(): Boolean {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) return false
        var surface = EGL14.EGL_NO_SURFACE
        var context = EGL14.EGL_NO_CONTEXT
        try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val filter = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
            if (!EGL14.eglChooseConfig(display, filter, 0, configs, 0, 1, count, 0) || count[0] == 0) return false
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (context == EGL14.EGL_NO_CONTEXT) return false
            surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, context)) return false
            return GLES20.glGetString(GLES20.GL_RENDERER)?.contains("Adreno", ignoreCase = true) == true
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            // Never call eglTerminate on EGL_DEFAULT_DISPLAY: it is shared process-wide with HWUI/Compose.
            EGL14.eglReleaseThread()
        }
    }

    private external fun prepare(nativeDir: String, driverDir: String, libraryName: String): Boolean

    private external fun setTurbo(enabled: Boolean): Boolean

    private fun pendingMarker(context: Context, id: String): File =
        if (id == "turnip") File(File(context.codeCacheDir, DRIVER_TAG), ".launch-pending")
        else File(context.codeCacheDir, "$id.launch-pending")

    private fun pendingToken(): String = "${Build.FINGERPRINT}:vk11"

    fun markFirstFrame() {
        runCatching { activeMarker?.delete() }
        activeMarker = null
    }

    fun clearCrashFallback(context: Context, id: String) {
        if (id == "turnip" || ImportedVulkanDrivers(context).find(id) != null) {
            runCatching { pendingMarker(context, id).delete() }
        }
    }

    fun setGpuTurbo(enabled: Boolean) {
        turboRequested = enabled
        if (libraryLoaded) runCatching { setTurbo(enabled) }
    }

    fun onActivityPaused() {
        if (libraryLoaded && turboRequested) runCatching { setTurbo(false) }
    }

    fun onActivityResumed() {
        if (libraryLoaded && turboRequested) runCatching { setTurbo(true) }
    }

    fun onActivityDestroyed() {
        val wasActive = libraryLoaded && turboRequested
        turboRequested = false
        if (wasActive) runCatching { setTurbo(false) }
    }

    fun enable(context: Context, id: String): Boolean {
        if (!compatible || id == "system") return false
        val imported = if (id == "turnip") null else ImportedVulkanDrivers(context).find(id) ?: return false
        val dir = imported?.library?.parentFile ?: File(context.codeCacheDir, DRIVER_TAG)
        val pending = pendingMarker(context, id)
        val token = pendingToken()
        if (pending.isFile && runCatching { pending.readText().trim() == token }.getOrDefault(false)) {
            Log.w(TAG, "Vulkan driver '$id' crashed before first frame on previous launch; falling back to system Vulkan")
            return false
        }
        val driver = imported?.library ?: File(dir, "libvulkan_freedreno.so")
        return try {
            if (imported == null && !driver.isFile) {
                check(dir.isDirectory || dir.mkdirs())
                val tmp = File.createTempFile("driver", ".tmp", dir)
                try {
                    val compressed = runCatching { context.assets.open("turnip/${driver.name}.xz") }.getOrNull()
                    if (compressed != null) {
                        XZInputStream(BufferedInputStream(compressed)).use { input ->
                            tmp.outputStream().use { output -> input.copyTo(output) }
                        }
                    } else {
                        context.assets.open("turnip/" + driver.name).use { input ->
                            tmp.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    if (!tmp.setReadOnly() || !tmp.renameTo(driver)) throw IOException("Cannot stage Turnip")
                } finally { tmp.delete() }
            }
            // Turnip reads Mesa options during the Vulkan probe. Preserve explicit overrides.
            val safeId = id.ifBlank { "turnip" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val cacheDir = File(File(context.cacheDir, "turnip-shader-cache"), safeId).apply { mkdirs() }
            Os.setenv("MESA_SHADER_CACHE_DISABLE", "false", false)
            Os.setenv("MESA_DISK_CACHE_SINGLE_FILE", "1", false)
            Os.setenv("MESA_SHADER_CACHE_DIR", cacheDir.absolutePath, false)
            System.loadLibrary("tml_turnip")
            pending.parentFile?.mkdirs()
            runCatching { pending.writeText(token) }
            val ok = prepare(context.applicationInfo.nativeLibraryDir + "/", dir.absolutePath + "/", driver.name)
            libraryLoaded = ok
            if (ok) activeMarker = pending else runCatching { pending.delete() }
            ok
        } catch (failure: LinkageError) {
            Log.w(TAG, "Turnip loader unavailable", failure)
            false
        } catch (failure: Exception) {
            Log.w(TAG, "Turnip driver unavailable", failure)
            false
        }
    }
}
