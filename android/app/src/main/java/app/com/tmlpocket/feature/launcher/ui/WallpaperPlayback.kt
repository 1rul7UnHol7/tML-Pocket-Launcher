package app.com.tmlpocket.feature.launcher.ui

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20
import android.os.Handler
import android.util.Log
import android.view.Surface
import java.io.File
import java.util.concurrent.Executors

/** All callbacks and GL calls run on the launcher's EGL thread. No per-frame bitmap copies. */
internal class WallpaperPlayback(
    private val handler: Handler,
    private val onFailure: (File) -> Unit,
) {
    private var file: File? = null
    private var player: MediaPlayer? = null
    private var output: SurfaceTexture? = null
    private val texture = IntArray(1)
    private val transform = FloatArray(16)
    private var engine = 0L
    private var prepared = false
    private var running = false
    private var activeRequested = false
    private var framePending = false
    private var failed = false
    private var audio = false
    @Volatile private var aspect = 0f
    private var resumeAt = 0

    fun select(next: File?, sound: Boolean) {
        if (next != file) {
            closeSurface()
            file = next
            resumeAt = 0
            failed = false
        }
        if (audio != sound) {
            audio = sound
            if (prepared) guard { player?.let(::setVolume) }
        }
    }

    fun setActive(handle: Long, active: Boolean) {
        activeRequested = active
        if (file == null || failed || handle == 0L) return
        guard {
            if (!active) {
                if (running) player?.pause()
                running = false
                return@guard
            }
            if (player == null) open(handle, checkNotNull(file))
            if (prepared && !running) {
                player?.start()
                running = true
            }
        }
    }

    private fun open(handle: Long, source: File) {
        engine = handle
        GLES20.glGenTextures(1, texture, 0)
        check(texture[0] != 0)
        GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture[0])
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val st = SurfaceTexture(texture[0])
        output = st
        st.setOnFrameAvailableListener({ if (it === output) framePending = true }, handler)
        val media = MediaPlayer()
        player = media
        source.inputStream().use { media.setDataSource(it.fd, 0, source.length()) }
        val surface = Surface(st)
        try { media.setSurface(surface) } finally { surface.release() }
        media.isLooping = true
        media.setOnVideoSizeChangedListener { current, w, h ->
            if (current === player && w > 0 && h > 0) aspect = w.toFloat() / h
        }
        media.setOnErrorListener { current, what, extra ->
            if (current === player) fail(IllegalStateException("MediaPlayer $what/$extra"))
            true
        }
        media.setOnPreparedListener { current ->
            if (current !== player) return@setOnPreparedListener
            guard {
                prepared = true
                if (current.videoWidth > 0 && current.videoHeight > 0)
                    aspect = current.videoWidth.toFloat() / current.videoHeight
                setVolume(current)
                if (resumeAt > 0) current.seekTo(resumeAt)
                if (activeRequested) setActive(handle, true)
            }
        }
        media.prepareAsync()
    }

    private fun setVolume(media: MediaPlayer) {
        val volume = if (audio) 1f else 0f
        media.setVolume(volume, volume)
    }

    fun updateFrame() {
        if (!framePending || aspect <= 0f) return
        val st = output ?: return
        framePending = false
        guard {
            st.updateTexImage()
            st.getTransformMatrix(transform)
            check(RustUiBridge.nativeSetWallpaper(engine, texture[0], aspect, transform)) {
                "External video textures are unavailable"
            }
        }
    }

    // Clear the borrowed texture before EGL detaches. Keep the selection for the next surface.
    fun closeSurface() {
        val old = player
        player = null
        if (old != null) {
            if (prepared) resumeAt = runCatching { old.currentPosition }.getOrDefault(0)
            old.setOnPreparedListener(null)
            old.setOnErrorListener(null)
            old.setOnVideoSizeChangedListener(null)
            releaseExecutor.execute { runCatching { old.release() } }
        }
        if (engine != 0L) RustUiBridge.nativeSetWallpaper(engine, 0, 0f, null)
        engine = 0L
        output?.setOnFrameAvailableListener(null)
        output?.release()
        output = null
        if (texture[0] != 0) GLES20.glDeleteTextures(1, texture, 0)
        texture[0] = 0
        aspect = 0f
        prepared = false
        framePending = false
        running = false
        activeRequested = false
    }

    private inline fun guard(action: () -> Unit) {
        try { action() } catch (e: Exception) { fail(e) }
    }

    private fun fail(error: Exception) {
        Log.w("tMLRustUI", "Unable to play launcher wallpaper", error)
        failed = true
        closeSurface()
        file?.let(onFailure)
    }

    private companion object {
        val releaseExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "wallpaper-release").apply { isDaemon = true }
        }
    }
}
