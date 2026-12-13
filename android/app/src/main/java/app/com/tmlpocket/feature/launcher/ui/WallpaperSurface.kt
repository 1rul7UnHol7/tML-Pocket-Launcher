package app.com.tmlpocket.feature.launcher.ui

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import java.io.File
import kotlin.math.max

internal class WallpaperSurface(
    context: Context,
    private val source: File,
    private val firstFrame: () -> Unit,
    private val failure: (Int, Int) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var output: Surface? = null
    private var prepared = false
    private var playingRequested = false
    private var audioEnabled = false
    private var videoWidth = 0
    private var videoHeight = 0

    // Fractions of the already aspect-filled texture, in display orientation.
    private var crop = android.graphics.RectF(0f, 0f, 1f, 1f)
    private var candidate: android.graphics.RectF? = null
    private var agreements = 0
    private var samples = 0
    private var sampleAfter = 0L

    init {
        surfaceTextureListener = this
    }

    private fun resetCrop() {
        crop.set(0f, 0f, 1f, 1f)
        candidate = null
        agreements = 0
        samples = 0
        sampleAfter = 0L
        fit()
    }

    private fun inspectEdges() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (
            !playingRequested ||
                !prepared ||
                samples >= 20 ||
                now < sampleAfter ||
                width < 1 ||
                height < 1
        )
            return
        sampleAfter = now + 350
        samples++
        val factor = 320.0 / max(width, height)
        val w = max(4, (width * factor).toInt())
        val h = max(4, (height * factor).toInt())
        val frame = getBitmap(w, h) ?: return
        val pixels = IntArray(w * h)
        try {
            frame.getPixels(pixels, 0, w, 0, 0, w, h)
        } finally {
            frame.recycle()
        }
        fun dark(c: Int) = (c shr 16 and 255) < 16 && (c shr 8 and 255) < 16 && (c and 255) < 16
        if (pixels.count { !dark(it) } < pixels.size / 3) return
        fun bar(horizontal: Boolean, reverse: Boolean): Int {
            val length = if (horizontal) h else w
            val span = if (horizontal) w else h
            for (n in 0 until length / 4) {
                val pos = if (reverse) length - 1 - n else n
                var count = 0
                for (k in 0 until span) if (
                    dark(pixels[if (horizontal) pos * w + k else k * w + pos])
                )
                    count++
                if (count < span * .98) return if (n >= 2) n else 0
            }
            return 0
        }
        val bounds =
            android.graphics.RectF(
                bar(false, false).toFloat() / w,
                bar(true, false).toFloat() / h,
                1f - bar(false, true).toFloat() / w,
                1f - bar(true, true).toFloat() / h,
            )
        if (bounds.width() == 1f && bounds.height() == 1f) {
            agreements = 0
            candidate = null
            return
        }
        val prev = candidate
        agreements =
            if (
                prev != null &&
                    kotlin.math.abs(prev.left - bounds.left) * w <= 1.1 &&
                    kotlin.math.abs(prev.right - bounds.right) * w <= 1.1 &&
                    kotlin.math.abs(prev.top - bounds.top) * h <= 1.1 &&
                    kotlin.math.abs(prev.bottom - bounds.bottom) * h <= 1.1
            )
                agreements + 1
            else 1
        candidate = bounds
        if (agreements >= 3) {
            crop.set(bounds)
            samples = 20
            fit()
        }
    }

    private fun fit() {
        if (videoWidth <= 0 || videoHeight <= 0 || width <= 0 || height <= 0) return
        val cover = max(width.toFloat() / videoWidth, height.toFloat() / videoHeight)
        setTransform(
            Matrix().apply {
                setScale(
                    videoWidth * cover / width,
                    videoHeight * cover / height,
                    width / 2f,
                    height / 2f,
                )
                val zoom = max(1f / crop.width(), 1f / crop.height())
                postScale(zoom, zoom, width / 2f, height / 2f)
                postTranslate(
                    (.5f - crop.centerX()) * width * zoom,
                    (.5f - crop.centerY()) * height * zoom,
                )
            }
        )
    }

    fun setAudioEnabled(enabled: Boolean) {
        audioEnabled = enabled
        if (prepared) {
            val v = if (audioEnabled) 1f else 0f
            runCatching { player?.setVolume(v, v) }
        }
    }

    fun start() {
        playingRequested = true
        if (prepared) {
            val v = if (audioEnabled) 1f else 0f
            runCatching { player?.setVolume(v, v) }
            player?.start()
        } else if (player == null) {
            surfaceTexture?.takeIf { isAvailable }?.let(::preparePlayer)
        }
    }

    fun pause() {
        playingRequested = false
        if (prepared && player?.isPlaying == true) player?.pause()
    }

    private var material: GlassFrame? = null
    private var opticalEffect: VideoGlassEffect? = null

    fun applyMaterial(settings: GlassFrame?) {
        material = settings
        if (Build.VERSION.SDK_INT < 33) return
        if (settings == null || settings.regions.isEmpty()) {
            setRenderEffect(null)
            return
        }
        if (width <= 0 || height <= 0) return
        try {
            val effect = opticalEffect ?: VideoGlassEffect().also { opticalEffect = it }
            setRenderEffect(
                effect.configure(settings, width, height, resources.displayMetrics.density)
            )
        } catch (_: IllegalArgumentException) {
            setRenderEffect(null)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyMaterial(material)
    }

    fun stopPlayback() {
        playingRequested = false
        releasePlayer()
    }

    private fun releasePlayer() {
        prepared = false
        player?.release()
        player = null
        output?.release()
        output = null
    }

    private fun preparePlayer(texture: SurfaceTexture) {
        releasePlayer()
        try {
            output = Surface(texture)
            val media = MediaPlayer()
            player = media
            media.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            media.setSurface(output)
            media.isLooping = true
            media.setOnVideoSizeChangedListener { _, vw, vh ->
                videoWidth = vw
                videoHeight = vh
                resetCrop()
            }
            media.setOnPreparedListener {
                if (player === it) {
                    prepared = true
                    val v = if (audioEnabled) 1f else 0f
                    runCatching { it.setVolume(v, v) }
                    videoWidth = it.videoWidth
                    videoHeight = it.videoHeight
                    fit()
                    if (playingRequested) it.start()
                }
            }
            media.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) firstFrame()
                false
            }
            media.setOnErrorListener { _, what, extra ->
                prepared = false
                failure(what, extra)
                true
            }
            media.setDataSource(source.absolutePath)
            media.prepareAsync()
        } catch (_: Exception) {
            failure(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
        }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
        preparePlayer(texture)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) = resetCrop()

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        stopPlayback()
        return true
    }

    // Older Android releases expose TextureView frames but lack RuntimeShader.
    // Keep only the latest low-resolution frame for the registered frosted surfaces.
    var onFallbackFrame: ((android.graphics.Bitmap) -> Unit)? = null
    var fallbackBlur = 18
    private var nextFallback = 0L

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        inspectEdges()
        val publish = onFallbackFrame ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!playingRequested || !prepared || width < 1 || height < 1 || now < nextFallback) return
        nextFallback = now + 100
        val divisor = max(5f, 1f + fallbackBlur * .8f)
        getBitmap(max(1, (width / divisor).toInt()), max(1, (height / divisor).toInt()))
            ?.let(publish)
    }
}
