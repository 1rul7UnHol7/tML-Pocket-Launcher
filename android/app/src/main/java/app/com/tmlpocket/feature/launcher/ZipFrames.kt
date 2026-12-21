package app.com.tmlpocket.feature.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal data class ZipFrameInfo(
    val frameCount: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    val entries: List<String>,
)

/**
 * Reads PNG frames from a ZIP archive without decoding the images. Frames are ordered
 * by natural filename (for example 0001_0.png … 0031_7.png), with the archive timestamp
 * as the tie-breaker for names that compare equal.
 */
internal object ZipFrameSequence {
    const val MAX_FRAMES = 600
    private const val MAX_TOTAL_UNCOMPRESSED = 256L * 1024 * 1024
    private const val MAX_FRAME_SIDE = 8192
    private const val MAX_FRAME_PIXELS = 33_554_432L
    private const val MAX_TEXTURE_SIDE = 4096
    private const val MAX_TEXTURE_PIXELS = 16_777_216L

    private data class CacheKey(val path: String, val length: Long, val modified: Long)
    private var cachedKey: CacheKey? = null
    private var cachedInfo: ZipFrameInfo? = null

    fun isZip(file: File): Boolean = runCatching {
        FileInputStream(file).use { input ->
            val header = ByteArray(4)
            if (!readFully(input, header)) return@use false
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
                ((header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                    (header[2] == 0x05.toByte() && header[3] == 0x06.toByte()))
        }
    }.getOrDefault(false)

    @Synchronized
    fun inspect(file: File): ZipFrameInfo {
        val key = CacheKey(file.absolutePath, file.length(), file.lastModified())
        if (cachedKey == key) cachedInfo?.let { return it }
        val info = inspectUncached(file)
        cachedKey = key
        cachedInfo = info
        return info
    }

    private fun inspectUncached(file: File): ZipFrameInfo {
        try {
            ZipFile(file).use { zip ->
                val candidates = zip.entries().asSequence()
                    .filter(::isPngEntry)
                    .toList()
                if (candidates.isEmpty()) throw LoadingArtwork.InvalidFile("ZIP 中没有 PNG 帧")
                if (candidates.size > MAX_FRAMES) throw LoadingArtwork.InvalidFile("ZIP 帧数过多")

                var totalBytes = 0L
                val frames = ArrayList<Pair<ZipEntry, Pair<Int, Int>>>(candidates.size)
                for (entry in candidates) {
                    val dimensions = pngDimensions(zip, entry) ?: continue
                    if (entry.size > 0) {
                        totalBytes += entry.size
                        if (totalBytes > MAX_TOTAL_UNCOMPRESSED) {
                            throw LoadingArtwork.InvalidFile("ZIP 文件过大")
                        }
                    }
                    frames += entry to dimensions
                }
                if (frames.isEmpty()) throw LoadingArtwork.InvalidFile("ZIP 中没有 PNG 帧")

                val sorted = frames.sortedWith(Comparator { a, b ->
                    val byName = naturalCompare(a.first.name, b.first.name)
                    if (byName != 0) byName else a.first.time.compareTo(b.first.time)
                })
                val first = sorted.first().second
                return ZipFrameInfo(
                    frameCount = sorted.size,
                    frameWidth = first.first,
                    frameHeight = first.second,
                    entries = sorted.map { it.first.name },
                )
            }
        } catch (error: LoadingArtwork.InvalidFile) {
            throw error
        } catch (_: Exception) {
            throw LoadingArtwork.InvalidFile("无法读取 ZIP 文件")
        }
    }

    private fun isPngEntry(entry: ZipEntry): Boolean {
        if (entry.isDirectory) return false
        val name = entry.name.replace('\\', '/')
        if (name.startsWith("__MACOSX/") || name.contains("/__MACOSX/")) return false
        val base = name.substringAfterLast('/')
        if (base.isEmpty() || base.startsWith(".")) return false
        return base.endsWith(".png", ignoreCase = true)
    }

    private fun pngDimensions(zip: ZipFile, entry: ZipEntry): Pair<Int, Int>? {
        return try {
            val input = zip.getInputStream(entry)
            try {
                val header = ByteArray(24)
                if (!readFully(input, header)) return null
                val signature = byteArrayOf(
                    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                )
                for (i in signature.indices) if (header[i] != signature[i]) return null
                if (header[12] != 'I'.code.toByte() || header[13] != 'H'.code.toByte() ||
                    header[14] != 'D'.code.toByte() || header[15] != 'R'.code.toByte()
                ) return null
                val width = readInt(header, 16)
                val height = readInt(header, 20)
                if (width !in 1..MAX_FRAME_SIDE || height !in 1..MAX_FRAME_SIDE ||
                    width.toLong() * height > MAX_FRAME_PIXELS
                ) return null
                width to height
            } finally {
                input.close()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readFully(input: java.io.InputStream, buffer: ByteArray): Boolean {
        var read = 0
        while (read < buffer.size) {
            val count = input.read(buffer, read, buffer.size - read)
            if (count <= 0) return false
            read += count
        }
        return true
    }

    internal fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = i
                while (i < a.length && a[i].isDigit()) i++
                val startB = j
                while (j < b.length && b[j].isDigit()) j++
                val numberA = a.substring(startA, i).trimStart('0')
                val numberB = b.substring(startB, j).trimStart('0')
                if (numberA.length != numberB.length) return numberA.length.compareTo(numberB.length)
                val numberCompare = numberA.compareTo(numberB)
                if (numberCompare != 0) return numberCompare
            } else {
                val charCompare = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (charCompare != 0) return charCompare
                i++
                j++
            }
        }
        return (a.length - i).compareTo(b.length - j)
    }

    internal fun sampleSize(width: Int, height: Int, cover: Boolean): Int {
        var sample = 1
        val maxSide = if (cover) 1600 else 512
        while (
            (width / sample) > maxSide ||
            (height / sample) > maxSide ||
            (width / sample) > MAX_TEXTURE_SIDE ||
            (height / sample) > MAX_TEXTURE_SIDE ||
            (width / sample).toLong() * (height / sample) > MAX_TEXTURE_PIXELS
        ) {
            sample *= 2
        }
        return sample
    }

    fun decodeFrame(file: File, entryName: String, sampleSize: Int): Bitmap? {
        return try {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry(entryName) ?: return null
                zip.getInputStream(entry).use { input ->
                    val options = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize.coerceAtLeast(1)
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeStream(input, null, options)
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}

internal class ZipFrameDrawable(
    private val file: File,
    private val info: ZipFrameInfo,
    rawSpec: SpritesheetSpec,
    private val animate: Boolean,
    cover: Boolean,
    firstFrame: Bitmap? = null,
) : Drawable(), Animatable {
    private companion object {
        const val MAX_CACHE_BYTES = 32L * 1024 * 1024
    }

    private val spec = rawSpec.normalized()
    private val totalFrames = info.frameCount.coerceAtLeast(1)
    private val frameDurationMs = (1000L / spec.fps).coerceAtLeast(16L)
    private val sampleSize = ZipFrameSequence.sampleSize(info.frameWidth, info.frameHeight, cover)
    private val frameBytes = (
        (info.frameWidth / sampleSize).coerceAtLeast(1).toLong() *
            (info.frameHeight / sampleSize).coerceAtLeast(1).toLong() * 4L
        ).coerceAtLeast(1L)
    private val maxCachedFrames = (MAX_CACHE_BYTES / frameBytes)
        .toInt().coerceAtLeast(2).coerceAtMost(totalFrames)
    private val cache = object : LinkedHashMap<Int, Bitmap>(maxCachedFrames + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bitmap>?): Boolean =
            size > maxCachedFrames
    }
    private val lock = Any()
    private val requested = HashSet<Int>()
    private val paint = Paint().apply {
        isFilterBitmap = !spec.crispPixels
        isAntiAlias = !spec.crispPixels
        isDither = false
    }

    private var executor: ExecutorService? = null
    private var running = false
    private var startTimeMs = 0L
    @Volatile private var released = false
    private var lastDrawn: Bitmap? = null

    init {
        if (firstFrame != null) {
            synchronized(lock) { cache[0] = firstFrame }
            lastDrawn = firstFrame
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running || released) return
            invalidateSelf()
            val now = SystemClock.uptimeMillis()
            val elapsed = (now - startTimeMs).coerceAtLeast(0L)
            val nextStep = ((elapsed / frameDurationMs) + 1L) * frameDurationMs
            scheduleSelf(this, startTimeMs + nextStep)
        }
    }

    private fun ensureFrame(index: Int) {
        if (index !in 0 until totalFrames || released) return
        synchronized(lock) {
            if (cache.containsKey(index) || !requested.add(index)) return
        }
        val worker = executor ?: synchronized(lock) {
            executor ?: Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "zip-frames").apply { isDaemon = true }
            }.also { executor = it }
        }
        try {
            worker.execute {
                try {
                    val bitmap = ZipFrameSequence.decodeFrame(file, info.entries[index], sampleSize)
                    synchronized(lock) {
                        if (bitmap != null) {
                            if (!released) cache[index] = bitmap else bitmap.recycle()
                        }
                        requested.remove(index)
                    }
                } catch (_: Exception) {
                    synchronized(lock) { requested.remove(index) }
                }
            }
        } catch (_: Exception) {
            synchronized(lock) { requested.remove(index) }
        }
    }

    override fun getIntrinsicWidth(): Int = info.frameWidth

    override fun getIntrinsicHeight(): Int = info.frameHeight

    override fun draw(canvas: Canvas) {
        if (released) return
        val frameIndex = if (animate && running && totalFrames > 1) {
            val elapsed = (SystemClock.uptimeMillis() - startTimeMs).coerceAtLeast(0L)
            ((elapsed / frameDurationMs) % totalFrames).toInt()
        } else 0
        val bitmap = synchronized(lock) { cache[frameIndex] } ?: lastDrawn
        if (bitmap != null && !bitmap.isRecycled) {
            canvas.drawBitmap(bitmap, null, bounds, paint)
            lastDrawn = bitmap
        }
        ensureFrame(frameIndex)
        if (animate && running && totalFrames > 1) {
            ensureFrame((frameIndex + 1) % totalFrames)
            ensureFrame((frameIndex + 2) % totalFrames)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun isRunning(): Boolean = running

    override fun start() {
        if (!animate || totalFrames <= 1 || running || released) return
        running = true
        startTimeMs = SystemClock.uptimeMillis()
        if (totalFrames.toLong() * frameBytes <= MAX_CACHE_BYTES) {
            for (index in 0 until totalFrames) ensureFrame(index)
        } else {
            ensureFrame(0)
            ensureFrame(1)
            ensureFrame(2)
        }
        invalidateSelf()
        scheduleSelf(tick, startTimeMs + frameDurationMs)
    }

    override fun stop() {
        if (!running) return
        running = false
        unscheduleSelf(tick)
    }

    fun release() {
        if (released) return
        released = true
        stop()
        synchronized(lock) {
            executor?.shutdownNow()
            executor = null
            requested.clear()
            cache.clear()
        }
        lastDrawn = null
    }
}
