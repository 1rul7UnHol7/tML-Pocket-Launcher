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
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.feature.launcher.EngineEffectsConfig
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.FutureTask
import org.tukaani.xz.XZInputStream

internal class GpuTurboPolicy {
    var requested = false
        private set
    var activityResumed = false
        private set
    var thermallyThrottled = false
        private set

    val shouldBeActive: Boolean
        get() = requested && activityResumed && !thermallyThrottled

    fun request(enabled: Boolean) {
        requested = enabled
    }

    fun setActivityResumed(resumed: Boolean) {
        activityResumed = resumed
    }

    fun setThermallyThrottled(throttled: Boolean) {
        thermallyThrottled = throttled
    }
}

object TurnipDriver {
    private const val TAG = "tMLPocketTurnip"
    private const val DRIVER_TAG = "turnip-51359de9"

    @Volatile private var libraryLoaded = false
    private val turboLock = Any()
    private val turboPolicy = GpuTurboPolicy()
    private var turboActive = false
    @Volatile private var activeMarker: File? = null
    @Volatile var lastFallbackReason: String? = null
        private set

    private val pageSizeBytes: Long by lazy { Os.sysconf(OsConstants._SC_PAGESIZE) }

    // Allow custom Vulkan driver ZIP imports on all ARM64 4 KiB / 16 KiB devices (e.g. Turnip on Adreno,
    // PanVK/wrappers on Mali/Xclipse). Imported 16 KiB-aligned .so drivers are validated by ELF PT_LOAD alignment.
    val compatible: Boolean by lazy {
        Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a" &&
            (pageSizeBytes == 4096L || pageSizeBytes == 16384L)
    }

    // Bundled Freedreno Turnip, TU_DEBUG options, and KGSL GPU turbo are strictly Adreno-only.
    @Volatile private var adrenoCached: Boolean? = null

    val isAdrenoDevice: Boolean
        get() = isAdrenoDevice(null)

    fun isAdrenoDevice(context: Context?): Boolean {
        if (!compatible) return false
        adrenoCached?.let { return it }
        val knownRenderer = if (context != null) {
            EngineEffectsConfig.readCachedGpuRenderer(context)
        } else {
            EngineEffectsConfig.cachedGpuRenderer
        }
        if (knownRenderer.isNotEmpty()) {
            val result = knownRenderer.contains("Adreno", ignoreCase = true)
            adrenoCached = result
            return result
        }
        // Leave SDL's render thread and Compose's EGL context untouched.
        val probed = runCatching {
            val probe = FutureTask { probeRendererString() }
            Thread(probe, "Turnip GPU check").start()
            probe.get()
        }.getOrDefault("")
        if (probed.isEmpty()) return false
        val result = probed.contains("Adreno", ignoreCase = true)
        adrenoCached = result
        return result
    }

    internal fun isDriverSelectable(
        id: String,
        customVulkanSupported: Boolean,
        adrenoSupported: Boolean,
        installedDrivers: Set<String>,
    ): Boolean = when {
        id == "system" -> true
        id == "turnip" -> customVulkanSupported && adrenoSupported
        else -> customVulkanSupported && id in installedDrivers
    }

    private fun probeRendererString(): String {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) return ""
        var surface = EGL14.EGL_NO_SURFACE
        var context = EGL14.EGL_NO_CONTEXT
        try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val filter = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
            if (!EGL14.eglChooseConfig(display, filter, 0, configs, 0, 1, count, 0) || count[0] == 0) return ""
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (context == EGL14.EGL_NO_CONTEXT) return ""
            surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, context)) return ""
            return GLES20.glGetString(GLES20.GL_RENDERER).orEmpty().trim()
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

    private external fun clearHint()

    fun clearVulkanLibraryHint() {
        synchronized(turboLock) {
            if (libraryLoaded) {
                runCatching { clearHint() }
            }
        }
    }

    private fun pendingMarker(context: Context, id: String): File =
        if (id == "turnip") File(File(context.codeCacheDir, DRIVER_TAG), ".launch-pending")
        else File(context.codeCacheDir, "$id.launch-pending")

    internal fun buildPendingToken(fingerprint: String, versionCode: Int, lastUpdateTime: Long): String =
        "$fingerprint:vk11:vc$versionCode:$lastUpdateTime"

    private fun pendingToken(context: Context): String {
        val lastUpdateTime = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrDefault(0L)
        return buildPendingToken(Build.FINGERPRINT, BuildConfig.VERSION_CODE, lastUpdateTime)
    }

    fun clearPendingLaunch() {
        runCatching { activeMarker?.delete() }
        activeMarker = null
    }

    fun markFirstFrame() = clearPendingLaunch()

    fun clearCrashFallback(context: Context, id: String) {
        if (id == "turnip" || ImportedVulkanDrivers(context).find(id) != null) {
            runCatching { pendingMarker(context, id).delete() }
        }
    }

    private fun syncTurboLocked() {
        val wanted = libraryLoaded && turboPolicy.shouldBeActive
        if (wanted == turboActive) return
        val applied = runCatching { setTurbo(wanted) }.getOrDefault(false)
        if (applied) {
            turboActive = wanted
        } else {
            Log.w(TAG, "Could not ${if (wanted) "enable" else "disable"} Turnip GPU turbo")
        }
    }

    fun setGpuTurbo(enabled: Boolean) {
        synchronized(turboLock) {
            turboPolicy.request(enabled)
            syncTurboLocked()
        }
    }

    fun onActivityPaused() {
        synchronized(turboLock) {
            turboPolicy.setActivityResumed(false)
            syncTurboLocked()
        }
    }

    fun onActivityResumed() {
        synchronized(turboLock) {
            turboPolicy.setActivityResumed(true)
            syncTurboLocked()
        }
    }

    fun onThermalPressure(pressure: Int) {
        synchronized(turboLock) {
            turboPolicy.setThermallyThrottled(pressure >= 2)
            syncTurboLocked()
        }
    }

    fun onActivityDestroyed() {
        synchronized(turboLock) {
            turboPolicy.request(false)
            turboPolicy.setActivityResumed(false)
            syncTurboLocked()
        }
    }

    internal fun isElfAlignedForPageSize(file: File, pageSize: Long): Boolean {
        if (pageSize <= 4096L) return true
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(64)
                if (raf.read(header) < 64) return false
                // ELF64 little-endian magic check
                if (header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
                    header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte() ||
                    header[4] != 2.toByte() || header[5] != 1.toByte()) {
                    return false
                }
                val buf = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                val phoff = buf.getLong(32)
                val phentsize = buf.getShort(54).toInt() and 0xFFFF
                val phnum = buf.getShort(56).toInt() and 0xFFFF
                if (phoff <= 0 || phentsize < 56 || phnum <= 0 || phnum > 128) return false
                val ph = ByteArray(phentsize)
                val phBuf = java.nio.ByteBuffer.wrap(ph).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                var sawLoad = false
                for (i in 0 until phnum) {
                    raf.seek(phoff + i.toLong() * phentsize)
                    if (raf.read(ph) < 56) return false
                    val pType = phBuf.getInt(0)
                    if (pType == 1) { // PT_LOAD
                        sawLoad = true
                        val pOffset = phBuf.getLong(8)
                        val pVaddr = phBuf.getLong(16)
                        val pAlign = phBuf.getLong(48)
                        if (pAlign < pageSize || (pAlign and (pAlign - 1L)) != 0L) return false
                        if ((pOffset and (pageSize - 1L)) != (pVaddr and (pageSize - 1L))) return false
                    }
                }
                sawLoad
            }
        }.getOrDefault(false)
    }

    internal fun prepareWithMarker(pending: File, token: String, prepareDriver: () -> Boolean): Boolean {
        pending.parentFile?.mkdirs()
        runCatching { pending.writeText(token) }
        var ready = false
        try {
            ready = prepareDriver()
            return ready
        } finally {
            // A native process crash leaves the marker. A caught failure must allow another try.
            activeMarker = if (ready) pending else null
            if (!ready) runCatching { pending.delete() }
            synchronized(turboLock) {
                libraryLoaded = ready
                syncTurboLocked()
            }
        }
    }

    fun enable(context: Context, id: String): Boolean {
        lastFallbackReason = null
        if (!compatible || id == "system") return false
        if (id == "turnip" && !isAdrenoDevice(context)) {
            Log.w(TAG, "Bundled Turnip driver requires an Adreno GPU; falling back to system Vulkan")
            lastFallbackReason = "Bundled Turnip driver requires an Adreno GPU; using system Vulkan."
            return false
        }
        val imported = if (id == "turnip") null else ImportedVulkanDrivers(context).find(id)
        if (id != "turnip" && imported == null) {
            lastFallbackReason = "Selected custom Vulkan driver was not found; using system Vulkan."
            return false
        }
        val dir = imported?.library?.parentFile ?: File(context.codeCacheDir, DRIVER_TAG)
        val pending = pendingMarker(context, id)
        val token = pendingToken(context)
        if (pending.isFile && runCatching { pending.readText().trim() == token }.getOrDefault(false)) {
            Log.w(TAG, "Vulkan driver '$id' crashed before first frame on previous launch; falling back to system Vulkan")
            lastFallbackReason = "Custom Vulkan driver fell back to system Vulkan after an incomplete previous launch. Re-select it in Settings to retry."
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
            if (pageSizeBytes > 4096L && !isElfAlignedForPageSize(driver, pageSizeBytes)) {
                Log.w(TAG, "Vulkan driver '$id' is not ${pageSizeBytes / 1024} KiB ELF-aligned; falling back to system Vulkan")
                lastFallbackReason = "Custom Vulkan driver is not ${pageSizeBytes / 1024} KiB aligned; using system Vulkan."
                return false
            }
            // Turnip reads Mesa options during the Vulkan probe. Preserve explicit overrides.
            val safeId = id.ifBlank { "turnip" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val cacheDir = File(File(context.cacheDir, "turnip-shader-cache"), safeId).apply { mkdirs() }
            Os.setenv("MESA_SHADER_CACHE_DISABLE", "false", false)
            Os.setenv("MESA_DISK_CACHE_SINGLE_FILE", "1", false)
            Os.setenv("MESA_SHADER_CACHE_DIR", cacheDir.absolutePath, false)
            System.loadLibrary("tml_turnip")
            val ok = prepareWithMarker(pending, token) {
                prepare(context.applicationInfo.nativeLibraryDir + "/", dir.absolutePath + "/", driver.name)
            }
            if (!ok) lastFallbackReason = "Custom Vulkan driver failed to initialize; using system Vulkan."
            ok
        } catch (failure: LinkageError) {
            Log.w(TAG, "Turnip loader unavailable", failure)
            lastFallbackReason = "Custom Vulkan driver loader unavailable; using system Vulkan."
            false
        } catch (failure: Exception) {
            Log.w(TAG, "Turnip driver unavailable", failure)
            lastFallbackReason = "Custom Vulkan driver unavailable; using system Vulkan."
            false
        }
    }
}
