package app.com.tmlpocket.feature.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import app.com.tmlpocket.R
import java.io.File
import java.io.FileInputStream
import java.io.IOException

internal object LoadingArtwork {
    class InvalidFile(val messageKey: String) : IOException(messageKey)

    internal enum class ArtworkKind {
        DEFAULT,
        VIDEO,
        ANIMATED_IMAGE,
        STATIC_OR_SPRITESHEET,
        FRAME_SEQUENCE,
    }

    internal data class ArtworkInfo(
        val kind: ArtworkKind,
        val imageWidth: Int = 0,
        val imageHeight: Int = 0,
        val spec: SpritesheetSpec = SpritesheetSpec(),
        val frameCount: Int = 0,
    )

    private const val MAX_IMPORT_BYTES = 32L * 1024 * 1024
    private const val MAX_IMAGE_SIDE = 16384
    private const val MAX_IMAGE_PIXELS = 64_000_000L
    private const val MAX_DECODED_TEXTURE_SIDE = 4096
    private const val MAX_DECODED_TEXTURE_PIXELS = 16_777_216L
    private val IMAGE_MIME_TYPES = setOf("image/gif", "image/webp", "image/png", "image/jpeg")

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
            } else if (ZipFrameSequence.isZip(file)) {
                runCatching {
                    val info = ZipFrameSequence.inspect(file)
                    (info.frameWidth.toFloat() / info.frameHeight.toFloat()).coerceIn(0.55f, 2.2f)
                }.getOrDefault(1f)
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    val spec = readSpritesheetSpec(context, background)
                    val w = if (spec?.isSpritesheet == true) spec.frameWidth(bounds.outWidth) else bounds.outWidth
                    val h = if (spec?.isSpritesheet == true) spec.frameHeight(bounds.outHeight) else bounds.outHeight
                    if (w > 0 && h > 0) (w.toFloat() / h.toFloat()).coerceIn(0.55f, 2.2f) else 1f
                } else 1f
            }
        }.getOrDefault(1f)
    }

    private fun spritesheetSpecFile(context: Context, background: Boolean) =
        File(
            context.noBackupFilesDir,
            if (background) "launch-background.spritesheet.json" else "launch-animation.spritesheet.json",
        )

    fun clear(context: Context, background: Boolean = false): Boolean {
        spritesheetSpecFile(context, background).delete()
        val file = custom(context, background)
        return !file.exists() || file.delete()
    }

    fun inspect(context: Context, background: Boolean = false): ArtworkInfo {
        val file = custom(context, background).takeIf(File::isFile) ?: return ArtworkInfo(ArtworkKind.DEFAULT)
        if (runCatching { isVideo(file) }.getOrDefault(false)) return ArtworkInfo(ArtworkKind.VIDEO)
        if (ZipFrameSequence.isZip(file)) {
            return runCatching {
                val info = ZipFrameSequence.inspect(file)
                val spec = readSpritesheetSpec(context, background) ?: SpritesheetSpec()
                ArtworkInfo(
                    kind = ArtworkKind.FRAME_SEQUENCE,
                    imageWidth = info.frameWidth,
                    imageHeight = info.frameHeight,
                    spec = spec.copy(columns = 1, rows = 1, frameCount = 1, autoDetected = false),
                    frameCount = info.frameCount,
                )
            }.getOrElse { ArtworkInfo(ArtworkKind.DEFAULT) }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return ArtworkInfo(ArtworkKind.DEFAULT)
        if (runCatching { AnimatedContainerDetector.isAnimated(file, bounds.outMimeType) }.getOrDefault(false)) {
            return ArtworkInfo(ArtworkKind.ANIMATED_IMAGE, bounds.outWidth, bounds.outHeight)
        }
        val spec = readSpritesheetSpec(context, background) ?: SpritesheetSpec()
        return ArtworkInfo(ArtworkKind.STATIC_OR_SPRITESHEET, bounds.outWidth, bounds.outHeight, spec)
    }

    fun saveSpritesheetSpec(context: Context, background: Boolean, spec: SpritesheetSpec): SpritesheetSpec {
        val normalized = spec.normalized()
        val dest = spritesheetSpecFile(context, background)
        val temp = File.createTempFile("spritesheet-", ".tmp", dest.parentFile)
        try {
            temp.writeText(normalized.toJsonString(), Charsets.UTF_8)
            android.system.Os.rename(temp.path, dest.path)
        } finally {
            temp.delete()
        }
        return normalized
    }

    fun decodePreviewBitmap(context: Context, background: Boolean): Bitmap? {
        val file = custom(context, background).takeIf(File::isFile) ?: return null
        if (ZipFrameSequence.isZip(file)) {
            return runCatching {
                val info = ZipFrameSequence.inspect(file)
                ZipFrameSequence.decodeFrame(
                    file,
                    info.entries.first(),
                    ZipFrameSequence.sampleSize(info.frameWidth, info.frameHeight, background),
                )
            }.getOrNull()
        }
        return decodeRasterBitmap(file, cover = background, spec = null)
    }

    private class SpritesheetBinding(
        val bitmap: Bitmap,
        val spec: SpritesheetSpec,
        val animate: Boolean,
        val cover: Boolean,
        val drawable: SpritesheetDrawable?,
        val listener: View.OnAttachStateChangeListener?,
    )

    private class FrameSequenceBinding(
        val file: File,
        val info: ZipFrameInfo,
        val spec: SpritesheetSpec,
        val animate: Boolean,
        val cover: Boolean,
        val drawable: ZipFrameDrawable,
        val listener: View.OnAttachStateChangeListener?,
    )

    fun bindSpritesheetView(image: ImageView, bitmap: Bitmap, spec: SpritesheetSpec, animate: Boolean, cover: Boolean) {
        image.scaleType = if (cover) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        // Rebinding the same bitmap and spec (for example on every dialog recomposition)
        // must not restart the animation or replace the drawable.
        val existing = image.tag as? SpritesheetBinding
        if (
            existing != null && existing.bitmap === bitmap && existing.spec == spec &&
            existing.animate == animate && existing.cover == cover
        ) {
            if (animate && spec.isSpritesheet && image.isAttachedToWindow) existing.drawable?.start()
            return
        }
        releaseSpritesheetView(image)
        if (spec.isSpritesheet || spec.crispPixels) {
            val drawable = SpritesheetDrawable(bitmap, spec, animate)
            image.setImageDrawable(drawable)
            var listener: View.OnAttachStateChangeListener? = null
            if (animate && spec.isSpritesheet) {
                listener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = drawable.start()
                    override fun onViewDetachedFromWindow(v: View) = drawable.stop()
                }
                image.addOnAttachStateChangeListener(listener)
                if (image.isAttachedToWindow) drawable.start()
            }
            image.tag = SpritesheetBinding(bitmap, spec, animate, cover, drawable, listener)
        } else {
            image.setImageBitmap(bitmap)
            image.tag = SpritesheetBinding(bitmap, spec, animate, cover, null, null)
        }
    }

    fun bindFrameSequenceView(
        image: ImageView,
        file: File,
        info: ZipFrameInfo,
        spec: SpritesheetSpec,
        animate: Boolean,
        cover: Boolean,
        firstFrame: Bitmap?,
    ) {
        image.scaleType = if (cover) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        val existing = image.tag as? FrameSequenceBinding
        if (
            existing != null && existing.file == file && existing.info == info &&
            existing.spec == spec && existing.animate == animate && existing.cover == cover
        ) {
            if (animate && info.frameCount > 1 && image.isAttachedToWindow) existing.drawable.start()
            return
        }
        releaseSpritesheetView(image)
        val drawable = ZipFrameDrawable(file, info, spec, animate, cover, firstFrame)
        image.setImageDrawable(drawable)
        var listener: View.OnAttachStateChangeListener? = null
        if (animate && info.frameCount > 1) {
            listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = drawable.start()
                override fun onViewDetachedFromWindow(v: View) = drawable.stop()
            }
            image.addOnAttachStateChangeListener(listener)
            if (image.isAttachedToWindow) drawable.start()
        }
        image.tag = FrameSequenceBinding(file, info, spec, animate, cover, drawable, listener)
    }

    fun releaseSpritesheetView(image: ImageView) {
        when (val binding = image.tag) {
            is SpritesheetBinding -> {
                binding.drawable?.stop()
                binding.listener?.let { image.removeOnAttachStateChangeListener(it) }
            }
            is FrameSequenceBinding -> {
                binding.drawable.release()
                binding.listener?.let { image.removeOnAttachStateChangeListener(it) }
            }
            else -> return
        }
        image.tag = null
    }

    fun import(context: Context, uri: Uri, background: Boolean = false) {
        val dest = custom(context, background)
        val temp = File.createTempFile("launch-art-", ".tmp", dest.parentFile)
        var detectedSpec: SpritesheetSpec? = null
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use { src -> temp.outputStream().use { out ->
                val buffer = ByteArray(32768)
                var size = 0L
                while (true) {
                    val length = src.read(buffer)
                    if (length < 0) break
                    size += length
                    if (size > MAX_IMPORT_BYTES) throw InvalidFile("Choose a file of 32 MiB or less")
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
            } else if (ZipFrameSequence.isZip(temp)) {
                val info = ZipFrameSequence.inspect(temp)
                val sample = ZipFrameSequence.sampleSize(info.frameWidth, info.frameHeight, background)
                val firstFrame = ZipFrameSequence.decodeFrame(temp, info.entries.first(), sample)
                    ?: throw InvalidFile("无法读取 ZIP 帧序列")
                firstFrame.recycle()
                detectedSpec = SpritesheetSpec(fps = SpritesheetSpec.DEFAULT_FPS)
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temp.path, bounds)
                val supported = bounds.outMimeType in IMAGE_MIME_TYPES
                if (!supported ||
                    bounds.outWidth !in 1..MAX_IMAGE_SIDE ||
                    bounds.outHeight !in 1..MAX_IMAGE_SIDE ||
                    bounds.outWidth.toLong() * bounds.outHeight > MAX_IMAGE_PIXELS
                ) {
                    throw InvalidFile(if (background) "Choose a PNG, JPEG, GIF, WebP or MP4 file" else "Choose a GIF, WebP, PNG, JPEG or MP4 file")
                }
                if (AnimatedContainerDetector.isAnimated(temp, bounds.outMimeType)) {
                    if (Build.VERSION.SDK_INT >= 28) {
                        decode(ImageDecoder.createSource(temp), 256)
                    } else {
                        val sample = BitmapFactory.Options().apply {
                            inSampleSize = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / 256).coerceAtLeast(1))
                        }
                        requireNotNull(BitmapFactory.decodeFile(temp.path, sample)).recycle()
                    }
                } else {
                    val bitmap = decodeRasterBitmap(temp, cover = background, spec = null)
                        ?: throw InvalidFile("Could not read the image")
                    detectedSpec = try {
                        SpritesheetAnalyzer.detect(bitmap, background)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            android.system.Os.rename(temp.path, dest.path)
            if (detectedSpec != null) {
                saveSpritesheetSpec(context, background, detectedSpec)
            } else {
                spritesheetSpecFile(context, background).delete()
            }
        } finally {
            temp.delete()
        }
    }

    private fun readSpritesheetSpec(context: Context, background: Boolean): SpritesheetSpec? {
        val file = spritesheetSpecFile(context, background).takeIf(File::isFile) ?: return null
        return runCatching {
            SpritesheetSpec.fromJsonString(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    /**
     * Power-of-two decode sampling for a raster of the given size. Texture limits always
     * apply. Spritesheet frames stay large enough to draw (512px on the animation surface);
     * a single static photo is capped by its surface instead (1600px full-screen cover,
     * 1024px in the loading animation box) so it stays sharp without a full-size decode.
     */
    internal fun rasterSampleSize(width: Int, height: Int, spec: SpritesheetSpec?, cover: Boolean): Int {
        var sample = 1
        val isSheet = spec?.isSpritesheet == true
        val imageSideCap = if (cover) 1600 else if (isSheet) Int.MAX_VALUE else 1024
        val maxFrameSide = 512
        val targetFrameW = if (isSheet) spec.frameWidth(width) else 0
        val targetFrameH = if (isSheet) spec.frameHeight(height) else 0
        while (
            (width / sample) > MAX_DECODED_TEXTURE_SIDE ||
            (height / sample) > MAX_DECODED_TEXTURE_SIDE ||
            ((width / sample).toLong() * (height / sample)) > MAX_DECODED_TEXTURE_PIXELS ||
            (width / sample) > imageSideCap ||
            (height / sample) > imageSideCap ||
            (targetFrameW / sample) > maxFrameSide ||
            (targetFrameH / sample) > maxFrameSide
        ) {
            sample *= 2
        }
        return sample
    }

    private fun decodeRasterBitmap(file: File, cover: Boolean, spec: SpritesheetSpec?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null

        val sample = rasterSampleSize(width, height, spec, cover)

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.path, options)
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

    /**
     * @param cropFill fills the surface with custom art (center-crop) instead of letterboxing
     * it, so a wide custom image does not leave empty bands above and below on the loading
     * screen. Only the custom-file path honours it; theme defaults keep their own fit.
     */
    fun view(
        context: Context,
        theme: String,
        motion: Boolean,
        background: Boolean = false,
        cropFill: Boolean = false,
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
                if (isVideo(file)) return video(context, file, motion, background || cropFill, playAudio, volume)
                if (ZipFrameSequence.isZip(file)) {
                    return frameSequenceView(context, file, motion, background, background || cropFill)
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0 &&
                    !AnimatedContainerDetector.isAnimated(file, bounds.outMimeType)
                ) {
                    return rasterOrSpritesheet(context, file, motion, background, fill = cropFill)
                }
                return image(context, file, resource, motion, background, fill = cropFill)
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

    private fun frameSequenceView(context: Context, file: File, motion: Boolean, background: Boolean, cover: Boolean): View {
        val info = ZipFrameSequence.inspect(file)
        val spec = readSpritesheetSpec(context, background) ?: SpritesheetSpec()
        val sample = ZipFrameSequence.sampleSize(info.frameWidth, info.frameHeight, cover)
        val firstFrame = ZipFrameSequence.decodeFrame(file, info.entries.first(), sample)
            ?: throw IOException("Unable to decode the first frame")
        return ImageView(context).apply {
            bindFrameSequenceView(this, file, info, spec, animate = motion, cover = cover, firstFrame = firstFrame)
        }
    }

    private fun rasterOrSpritesheet(context: Context, file: File, motion: Boolean, cover: Boolean, fill: Boolean = false): View {
        // Import always saves a spec for static files, and this runs on the main thread in
        // an AndroidView factory, so a missing spec means "show one static frame" rather
        // than a full-image analysis pass that freezes the loading screen. The spritesheet
        // settings dialog can still auto-detect and save a spec for such files.
        val spec = readSpritesheetSpec(context, cover) ?: SpritesheetSpec()
        val bitmap = requireNotNull(decodeRasterBitmap(file, cover, spec))
        return ImageView(context).apply {
            bindSpritesheetView(this, bitmap, spec, animate = motion, cover = cover || fill)
        }
    }

    private fun image(context: Context, file: File?, resource: Int, motion: Boolean, cover: Boolean, fill: Boolean = false): View {
        val fillSurface = cover || fill
        if (Build.VERSION.SDK_INT < 28 && motion) {
            // The older platform drawable decoder only displays the first frame of animated WebP.
            val url = file?.let { Uri.fromFile(it).toString() } ?: "file:///android_res/raw/${context.resources.getResourceEntryName(resource)}.webp"
            return WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.allowFileAccess = true
                settings.blockNetworkLoads = true
                isFocusable = false
                loadDataWithBaseURL("file:///", "<meta name='viewport' content='width=device-width'><style>*{margin:0}img{width:100%;height:100%;object-fit:${if (fillSurface) "cover" else "contain"}}</style><img src='$url'>", "text/html", "utf-8", null)
            }
        }
        val image = ImageView(context).apply { scaleType = if (fillSurface) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER }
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
