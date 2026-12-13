package app.com.tmlpocket.feature.launcher

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import java.io.FileInputStream
import android.net.Uri
import android.os.Build
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import app.com.tmlpocket.R
import java.io.File
import java.io.IOException

internal object LoadingArtwork {
    class InvalidFile(val messageKey: String) : IOException(messageKey)

    fun custom(context: Context, background: Boolean = false) =
        File(context.noBackupFilesDir, if (background) "launch-background" else "launch-animation")

    fun isCustomVideo(context: Context, background: Boolean = false): Boolean {
        val file = custom(context, background).takeIf(File::isFile) ?: return false
        return runCatching { isVideo(file) }.getOrDefault(false)
    }

    fun aspectRatio(context: Context, background: Boolean = false): Float {
        val file = custom(context, background).takeIf(File::isFile) ?: return 1f
        return runCatching {
            if (isVideo(file)) {
                val metadata = MediaMetadataRetriever()
                try {
                    FileInputStream(file).use { metadata.setDataSource(it.fd) }
                    val rawW = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val rawH = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    val w = if (rot == 90 || rot == 270) rawH else rawW
                    val h = if (rot == 90 || rot == 270) rawW else rawH
                    if (w > 0 && h > 0) (w.toFloat() / h.toFloat()).coerceIn(0.55f, 2.2f) else 1f
                } finally {
                    metadata.release()
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    (bounds.outWidth.toFloat() / bounds.outHeight.toFloat()).coerceIn(0.55f, 2.2f)
                } else 1f
            }
        }.getOrDefault(1f)
    }

    fun import(context: Context, uri: Uri, background: Boolean = false) {
        val dest = custom(context, background)
        val temp = File.createTempFile("launch-art-", ".tmp", dest.parentFile)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use { src -> temp.outputStream().use { out ->
                val buffer = ByteArray(32768)
                var size = 0L
                while (true) {
                    val length = src.read(buffer)
                    if (length < 0) break
                    size += length
                    if (size > 32L * 1024 * 1024) throw InvalidFile("文件不能超过 32 MiB")
                    out.write(buffer, 0, length)
                }
            } }
            if (isVideo(temp)) {
                requireNotNull(videoFrame(temp)).recycle()
                MediaPlayer().let { player ->
                    try {
                        FileInputStream(temp).use { player.setDataSource(it.fd) }
                        player.prepare()
                    } finally { player.release() }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temp.path, bounds)
                val supported = bounds.outMimeType in setOf("image/gif", "image/webp") ||
                    (background && bounds.outMimeType in setOf("image/jpeg", "image/png"))
                if (!supported || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    throw InvalidFile(if (background) "请选择支持的背景文件" else "请选择 GIF、WebP 或 MP4 文件")
                }
                if (Build.VERSION.SDK_INT >= 28) {
                    decode(ImageDecoder.createSource(temp), 256)
                } else {
                    val sample = BitmapFactory.Options().apply {
                        inSampleSize = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / 256).coerceAtLeast(1))
                    }
                    requireNotNull(BitmapFactory.decodeFile(temp.path, sample)).recycle()
                }
            }
            android.system.Os.rename(temp.path, dest.path)
        } finally {
            temp.delete()
        }
    }

    private fun isVideo(file: File): Boolean = FileInputStream(file).use { input ->
        val header = ByteArray(12)
        input.read(header) == header.size && String(header, 4, 4, Charsets.US_ASCII) == "ftyp"
    }

    private fun videoFrame(file: File): android.graphics.Bitmap? {
        val metadata = MediaMetadataRetriever()
        try {
            FileInputStream(file).use { metadata.setDataSource(it.fd) }
            val width = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            require(width > 0 && height > 0)
            return if (Build.VERSION.SDK_INT >= 27)
                metadata.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
            else metadata.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } finally { metadata.release() }
    }

    private fun video(
        context: Context,
        file: File,
        motion: Boolean,
        cover: Boolean,
        playAudio: Boolean = false,
        volume: Float = 1f,
    ): View {
        val poster = ImageView(context).apply {
            scaleType = if (cover) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            setImageBitmap(requireNotNull(videoFrame(file)))
        }
        if (!motion) return poster
        val targetVolume = if (playAudio) volume.coerceIn(0f, 1f) else 0f
        return object : FrameLayout(context) {
            var player: MediaPlayer? = null
            var prepared = false
            var windowVisible = true
            val texture = TextureView(context)

            init {
                addView(texture)
                addView(poster)
                texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    fun fit() {
                        val w = player?.videoWidth ?: return
                        val h = player?.videoHeight ?: return
                        if (w <= 0 || h <= 0 || texture.width <= 0 || texture.height <= 0) return
                        val sx = texture.width.toFloat() / w
                        val sy = texture.height.toFloat() / h
                        val scale = if (cover) maxOf(sx, sy) else minOf(sx, sy)
                        texture.setTransform(Matrix().apply { setScale(w * scale / texture.width,
                            h * scale / texture.height, texture.width / 2f, texture.height / 2f) })
                    }
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        val media = MediaPlayer()
                        player = media
                        prepared = false
                        try {
                            if (playAudio) {
                                media.setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_GAME)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                        .build()
                                )
                            }
                            FileInputStream(file).use { media.setDataSource(it.fd) }
                            val surface = Surface(st)
                            try { media.setSurface(surface) } finally { surface.release() }
                            media.isLooping = true
                            media.setOnPreparedListener {
                                if (player !== it) return@setOnPreparedListener
                                prepared = true
                                runCatching { it.setVolume(targetVolume, targetVolume) }
                                fit()
                                if (windowVisible) {
                                    runCatching { it.start() }
                                }
                            }
                            media.setOnVideoSizeChangedListener { _, _, _ -> fit() }
                            media.setOnInfoListener { _, what, _ ->
                                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) poster.visibility = View.INVISIBLE
                                false
                            }
                            media.setOnErrorListener { _, _, _ -> poster.visibility = View.VISIBLE; true }
                            media.prepareAsync()
                        } catch (_: Exception) {
                            runCatching { media.release() }
                            player = null
                            prepared = false
                        }
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = fit()
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        releaseMedia()
                        poster.visibility = View.VISIBLE
                        return true
                    }
                }
            }

            private fun releaseMedia() {
                val mp = player
                player = null
                val wasPrepared = prepared
                prepared = false
                if (mp != null) {
                    if (wasPrepared) runCatching { if (mp.isPlaying) mp.stop() }
                    runCatching { mp.release() }
                }
            }

            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(visibility)
                windowVisible = visibility == View.VISIBLE
                if (!prepared) return
                if (windowVisible) {
                    runCatching {
                        player?.setVolume(targetVolume, targetVolume)
                        if (player?.isPlaying == false) player?.start()
                    }
                } else {
                    runCatching { if (player?.isPlaying == true) player?.pause() }
                }
            }

            override fun onDetachedFromWindow() {
                releaseMedia()
                super.onDetachedFromWindow()
            }
        }
    }

    @androidx.annotation.RequiresApi(28)
    private fun decode(source: ImageDecoder.Source, maxSide: Int): Drawable {
        return ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
            val side = maxOf(info.size.width, info.size.height)
            if (side > maxSide) decoder.setTargetSize(
                (info.size.width.toLong() * maxSide / side).toInt().coerceAtLeast(1),
                (info.size.height.toLong() * maxSide / side).toInt().coerceAtLeast(1))
        }
    }

    fun view(
        context: Context,
        theme: String,
        motion: Boolean,
        background: Boolean = false,
        playAudio: Boolean = false,
        volume: Float = 1f,
    ): View {
        val file = custom(context, background).takeIf(File::isFile)
        val resource = if (background) when (theme) {
            "tml" -> R.drawable.loading_scene_tml
            "default" -> R.drawable.loading_scene_glass
            else -> R.drawable.loading_scene_liquid
        } else when (theme) {
            "tml" -> R.raw.loading_dance_tml
            "default" -> R.raw.loading_dance_glass
            else -> R.raw.loading_anime_dance
        }
        if (file != null) {
            try {
                return if (isVideo(file)) video(context, file, motion, background, playAudio, volume) else image(context, file, resource, motion, background)
            } catch (_: Exception) {
                // An unreadable override falls back to the active theme.
            }
        }
        if (background) return ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(resource)
        }
        return image(context, null, resource, motion, false)
    }

    private fun image(context: Context, file: File?, resource: Int, motion: Boolean, cover: Boolean): View {
        if (Build.VERSION.SDK_INT < 28 && motion) {
            // The older platform drawable decoder only displays the first frame of animated WebP.
            val url = file?.let { Uri.fromFile(it).toString() } ?: "file:///android_res/raw/${context.resources.getResourceEntryName(resource)}.webp"
            return WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.allowFileAccess = true
                settings.blockNetworkLoads = true
                isFocusable = false
                loadDataWithBaseURL("file:///", "<meta name='viewport' content='width=device-width'><style>*{margin:0}img{width:100%;height:100%;object-fit:${if (cover) "cover" else "contain"}}</style><img src='$url'>", "text/html", "utf-8", null)
            }
        }
        val image = ImageView(context).apply { scaleType = if (cover) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER }
        if (Build.VERSION.SDK_INT >= 28) {
            val source = if (file != null) ImageDecoder.createSource(file) else ImageDecoder.createSource(context.resources, resource)
            val drawable = decode(source, if (cover) 1600 else 512)
            image.setImageDrawable(drawable)
            if (drawable is AnimatedImageDrawable && motion) {
                drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                image.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = drawable.start()
                    override fun onViewDetachedFromWindow(v: View) = drawable.stop()
                })
            }
        } else {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            fun bitmap() = if (file != null) BitmapFactory.decodeFile(file.path, opts)
                else context.resources.openRawResource(resource).use { BitmapFactory.decodeStream(it, null, opts) }
            bitmap()
            opts.inJustDecodeBounds = false
            opts.inSampleSize = Integer.highestOneBit((maxOf(opts.outWidth, opts.outHeight) / (if (cover) 1600 else 512)).coerceAtLeast(1))
            image.setImageBitmap(requireNotNull(bitmap()))
        }
        return image
    }
}
