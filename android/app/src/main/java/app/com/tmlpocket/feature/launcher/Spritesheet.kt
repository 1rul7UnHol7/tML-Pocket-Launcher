package app.com.tmlpocket.feature.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.ln

internal data class SpritesheetSpec(
    val columns: Int = 1,
    val rows: Int = 1,
    val frameCount: Int = 1,
    val fps: Int = DEFAULT_FPS,
    val crispPixels: Boolean = false,
    val autoDetected: Boolean = false,
) {
    fun normalized(): SpritesheetSpec {
        val cols = columns.coerceIn(1, MAX_GRID)
        val rws = rows.coerceIn(1, MAX_GRID)
        val count = frameCount.coerceIn(1, cols * rws)
        return copy(
            columns = cols,
            rows = rws,
            frameCount = count,
            fps = fps.coerceIn(MIN_FPS, MAX_FPS),
        )
    }

    val isSpritesheet: Boolean
        get() = columns * rows > 1 && frameCount > 1

    fun frameWidth(imageWidth: Int): Int = (imageWidth / columns.coerceAtLeast(1)).coerceAtLeast(1)

    fun frameHeight(imageHeight: Int): Int = (imageHeight / rows.coerceAtLeast(1)).coerceAtLeast(1)

    fun toJsonString(): String =
        """{"columns":$columns,"rows":$rows,"frameCount":$frameCount,"fps":$fps,"crispPixels":$crispPixels,"autoDetected":$autoDetected}"""

    companion object {
        const val DEFAULT_FPS = 8
        const val MIN_FPS = 1
        const val MAX_FPS = 60
        const val MAX_GRID = 64
        const val CRISP_MAX_SIDE = 128

        private val intField = Regex(""""(\w+)"\s*:\s*(-?\d+)""")
        private val boolField = Regex(""""(\w+)"\s*:\s*(true|false)""")

        fun fromJsonString(raw: String): SpritesheetSpec {
            val ints = intField.findAll(raw).associate { it.groupValues[1] to it.groupValues[2].toInt() }
            val bools = boolField.findAll(raw).associate { it.groupValues[1] to it.groupValues[2].toBoolean() }
            return SpritesheetSpec(
                columns = ints["columns"] ?: 1,
                rows = ints["rows"] ?: 1,
                frameCount = ints["frameCount"] ?: 1,
                fps = ints["fps"] ?: DEFAULT_FPS,
                crispPixels = bools["crispPixels"] ?: false,
                autoDetected = bools["autoDetected"] ?: false,
            ).normalized()
        }
    }
}

internal object AnimatedContainerDetector {
    fun isAnimated(file: File, mimeType: String?): Boolean = when (mimeType) {
        "image/gif" -> FileInputStream(file).use(::isAnimatedGif)
        "image/webp" -> FileInputStream(file).use(::isAnimatedWebp)
        else -> false
    }

    fun isAnimatedGif(input: InputStream): Boolean {
        val header = ByteArray(13)
        if (readFully(input, header) < 13) return false
        val sig = String(header, 0, 6, Charsets.US_ASCII)
        if (sig != "GIF87a" && sig != "GIF89a") return false
        val packed = header[10].toInt() and 0xFF
        if ((packed and 0x80) != 0) {
            val gctBytes = 3 * (1 shl ((packed and 0x07) + 1))
            if (!skipBytes(input, gctBytes.toLong())) return false
        }
        var frames = 0
        while (true) {
            val marker = input.read()
            if (marker < 0 || marker == 0x3B) break
            when (marker) {
                0x21 -> {
                    if (input.read() < 0) break
                    if (!skipSubBlocks(input)) break
                }
                0x2C -> {
                    frames++
                    if (frames >= 2) return true
                    val descriptor = ByteArray(9)
                    if (readFully(input, descriptor) < 9) break
                    val localPacked = descriptor[8].toInt() and 0xFF
                    if ((localPacked and 0x80) != 0) {
                        val lctBytes = 3 * (1 shl ((localPacked and 0x07) + 1))
                        if (!skipBytes(input, lctBytes.toLong())) break
                    }
                    if (input.read() < 0) break
                    if (!skipSubBlocks(input)) break
                }
                else -> break
            }
        }
        return false
    }

    fun isAnimatedWebp(input: InputStream): Boolean {
        val riff = ByteArray(12)
        if (readFully(input, riff) < 12) return false
        if (String(riff, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(riff, 8, 4, Charsets.US_ASCII) != "WEBP"
        ) return false
        val chunkHeader = ByteArray(8)
        while (readFully(input, chunkHeader) == 8) {
            val fourCc = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val size = (chunkHeader[4].toInt() and 0xFF) or
                ((chunkHeader[5].toInt() and 0xFF) shl 8) or
                ((chunkHeader[6].toInt() and 0xFF) shl 16) or
                ((chunkHeader[7].toInt() and 0xFF) shl 24)
            if (size < 0) break
            val paddedSize = size.toLong() + (size and 1)
            when (fourCc) {
                "ANIM", "ANMF" -> return true
                "VP8X" -> {
                    if (size < 4) return false
                    val flags = input.read()
                    if (flags < 0) return false
                    if ((flags and 0x02) != 0) return true
                    if (!skipBytes(input, paddedSize - 1)) break
                }
                else -> if (!skipBytes(input, paddedSize)) break
            }
        }
        return false
    }

    private fun skipSubBlocks(input: InputStream): Boolean {
        while (true) {
            val length = input.read()
            if (length < 0) return false
            if (length == 0) return true
            if (!skipBytes(input, length.toLong())) return false
        }
    }

    private fun readFully(input: InputStream, target: ByteArray): Int {
        var total = 0
        while (total < target.size) {
            val count = input.read(target, total, target.size - total)
            if (count < 0) break
            total += count
        }
        return total
    }

    private fun skipBytes(input: InputStream, count: Long): Boolean {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                if (input.read() < 0) return false
                remaining--
            }
        }
        return true
    }
}

internal object SpritesheetAnalyzer {
    private const val ALPHA_THRESHOLD = 16

    private data class Candidate(
        val cols: Int,
        val rows: Int,
        val frameW: Int,
        val frameH: Int,
        val activeCount: Int,
        val nearSquare: Boolean,
        val doubleClean: Boolean,
        val aspectPenalty: Double,
    )

    fun detect(bitmap: Bitmap, background: Boolean = false): SpritesheetSpec {
        val width = bitmap.width
        val height = bitmap.height
        val rowPixels = IntArray(width)
        return detect(
            width = width,
            height = height,
            readRowOpaque = { y, out ->
                bitmap.getPixels(rowPixels, 0, width, 0, y, width, 1)
                for (x in 0 until width) {
                    out[x] = ((rowPixels[x] ushr 24) and 0xFF) >= ALPHA_THRESHOLD
                }
            },
            background = background,
        )
    }

    fun detect(
        width: Int,
        height: Int,
        readRowOpaque: (y: Int, out: BooleanArray) -> Unit,
        background: Boolean = false,
    ): SpritesheetSpec {
        if (width < 8 || height < 8) return SpritesheetSpec()

        val colOpaque = IntArray(width)
        val rowOpaque = IntArray(height)
        val rowBuf = BooleanArray(width)
        var transparentPixels = 0L

        for (y in 0 until height) {
            readRowOpaque(y, rowBuf)
            var rowCount = 0
            for (x in 0 until width) {
                if (rowBuf[x]) {
                    colOpaque[x]++
                    rowCount++
                } else {
                    transparentPixels++
                }
            }
            rowOpaque[y] = rowCount
        }

        if (rowOpaque.all { it == 0 }) return SpritesheetSpec()

        if (transparentPixels == 0L) {
            if (width >= height * 3 && width % height == 0) {
                val cols = width / height
                if (cols in 3..SpritesheetSpec.MAX_GRID) {
                    return SpritesheetSpec(
                        columns = cols,
                        rows = 1,
                        frameCount = cols,
                        fps = SpritesheetSpec.DEFAULT_FPS,
                        crispPixels = height <= SpritesheetSpec.CRISP_MAX_SIDE,
                        autoDetected = true,
                    )
                }
            }
            if (height >= width * 3 && height % width == 0) {
                val rows = height / width
                if (rows in 3..SpritesheetSpec.MAX_GRID) {
                    return SpritesheetSpec(
                        columns = 1,
                        rows = rows,
                        frameCount = rows,
                        fps = SpritesheetSpec.DEFAULT_FPS,
                        crispPixels = width <= SpritesheetSpec.CRISP_MAX_SIDE,
                        autoDetected = true,
                    )
                }
            }
            return SpritesheetSpec()
        }

        val minCellSide = if (minOf(width, height) >= 32) 12 else 8
        val gutterCandidates = mutableListOf<Triple<Int, Int, Boolean>>()

        for (rows in 1..minOf(SpritesheetSpec.MAX_GRID, height / minCellSide)) {
            if (height % rows != 0) continue
            val frameH = height / rows
            if (!hasCleanGutters(rowOpaque, rows, frameH)) continue
            for (cols in 1..minOf(SpritesheetSpec.MAX_GRID, width / minCellSide)) {
                if (cols * rows < 2 || width % cols != 0) continue
                val frameW = width / cols
                val aspect = frameW.toFloat() / frameH.toFloat()
                if (aspect !in 0.25f..4.0f) continue
                if (!hasCleanGutters(colOpaque, cols, frameW)) continue
                val doubleClean = isDoubleClean(colOpaque, cols, frameW) &&
                    isDoubleClean(rowOpaque, rows, frameH)
                gutterCandidates += Triple(cols, rows, doubleClean)
            }
        }

        if (gutterCandidates.isEmpty()) return SpritesheetSpec()

        // Evaluate 2D occupancy in a single row scan only for surviving 2D grids.
        val grid2d = gutterCandidates.filter { it.first > 1 && it.second > 1 }
        val occupancy2d = if (grid2d.isEmpty()) emptyMap() else {
            val map = HashMap<Pair<Int, Int>, BooleanArray>(grid2d.size)
            for ((c, r, _) in grid2d) map[c to r] = BooleanArray(c * r)
            for (y in 0 until height) {
                if (rowOpaque[y] == 0) continue
                readRowOpaque(y, rowBuf)
                for ((cols, rows, _) in grid2d) {
                    val cellRow = y / (height / rows)
                    val frameW = width / cols
                    val cells = map.getValue(cols to rows)
                    for (col in 0 until cols) {
                        val idx = cellRow * cols + col
                        if (cells[idx]) continue
                        val startX = col * frameW
                        val endX = startX + frameW
                        for (x in startX until endX) {
                            if (rowBuf[x]) {
                                cells[idx] = true
                                break
                            }
                        }
                    }
                }
            }
            map
        }

        val valid = mutableListOf<Candidate>()
        for ((cols, rows, doubleClean) in gutterCandidates) {
            val frameW = width / cols
            val frameH = height / rows
            val cells = when {
                rows == 1 -> BooleanArray(cols) { col ->
                    val start = col * frameW
                    (start until start + frameW).any { colOpaque[it] > 0 }
                }
                cols == 1 -> BooleanArray(rows) { row ->
                    val start = row * frameH
                    (start until start + frameH).any { rowOpaque[it] > 0 }
                }
                else -> occupancy2d.getValue(cols to rows)
            }

            val lastActive = cells.indexOfLast { it }
            if (lastActive < 1) continue
            val activeCount = lastActive + 1
            if ((0 until activeCount).any { !cells[it] }) continue
            if (rows > 1 && lastActive < (rows - 1) * cols) continue
            if (background && (activeCount < 3 || (cols < 3 && rows < 3))) continue
            if (!background && activeCount == 2) {
                val aspect = frameW.toFloat() / frameH.toFloat()
                val isStrip = maxOf(width, height) >= minOf(width, height) * 2
                if (frameW != frameH && !(isStrip && aspect in 0.75f..1.35f)) continue
            }

            val aspect = frameW.toFloat() / frameH.toFloat()
            valid += Candidate(
                cols = cols,
                rows = rows,
                frameW = frameW,
                frameH = frameH,
                activeCount = activeCount,
                nearSquare = aspect in 0.45f..2.2f,
                doubleClean = doubleClean,
                aspectPenalty = abs(ln(aspect.toDouble())),
            )
        }

        val best = valid.maxWithOrNull(
            compareBy<Candidate> { it.nearSquare }
                .thenBy { it.doubleClean }
                .thenBy { it.activeCount }
                .thenBy { -it.aspectPenalty }
        ) ?: return SpritesheetSpec()

        return SpritesheetSpec(
            columns = best.cols,
            rows = best.rows,
            frameCount = best.activeCount,
            fps = SpritesheetSpec.DEFAULT_FPS,
            crispPixels = maxOf(best.frameW, best.frameH) <= SpritesheetSpec.CRISP_MAX_SIDE,
            autoDetected = true,
        )
    }

    private fun hasCleanGutters(counts: IntArray, segments: Int, step: Int): Boolean {
        for (i in 1 until segments) {
            val edge = i * step
            if (counts[edge - 1] > 0 && counts[edge] > 0) return false
        }
        return true
    }

    private fun isDoubleClean(counts: IntArray, segments: Int, step: Int): Boolean {
        for (i in 1 until segments) {
            val edge = i * step
            if (counts[edge - 1] > 0 || counts[edge] > 0) return false
        }
        return true
    }
}

/**
 * Pixel bounds of frame [index] in an image of the given size. Boundaries are proportional
 * (each edge is `part * total / parts`), so frames tile the whole image without gaps or
 * drift even when the image size is not divisible by the grid.
 */
internal fun spritesheetFrameBounds(imageWidth: Int, imageHeight: Int, columns: Int, rows: Int, index: Int): IntArray {
    val cols = columns.coerceAtLeast(1)
    val rws = rows.coerceAtLeast(1)
    val col = (index % cols).coerceAtLeast(0)
    val row = (index / cols).coerceAtLeast(0)
    fun edge(total: Int, parts: Int, part: Int) = (part.toLong() * total / parts).toInt()
    return intArrayOf(
        edge(imageWidth, cols, col),
        edge(imageHeight, rws, row),
        edge(imageWidth, cols, col + 1),
        edge(imageHeight, rws, row + 1),
    )
}

internal class SpritesheetDrawable(
    private val bitmap: Bitmap,
    rawSpec: SpritesheetSpec,
    private val animate: Boolean,
) : Drawable(), Animatable {
    private val spec = rawSpec.normalized()
    private val cols = spec.columns.coerceIn(1, bitmap.width.coerceAtLeast(1))
    private val rows = spec.rows.coerceIn(1, bitmap.height.coerceAtLeast(1))
    private val frameW = (bitmap.width / cols).coerceAtLeast(1)
    private val frameH = (bitmap.height / rows).coerceAtLeast(1)
    private val totalFrames = spec.frameCount.coerceIn(1, cols * rows)
    private val frameDurationMs = (1000L / spec.fps).coerceAtLeast(16L)

    private val srcRect = Rect()
    private val paint = Paint().apply {
        isFilterBitmap = !spec.crispPixels
        isAntiAlias = !spec.crispPixels
        isDither = false
    }

    private var running = false
    private var startTimeMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            invalidateSelf()
            val now = SystemClock.uptimeMillis()
            val elapsed = (now - startTimeMs).coerceAtLeast(0L)
            val nextStep = ((elapsed / frameDurationMs) + 1L) * frameDurationMs
            scheduleSelf(this, startTimeMs + nextStep)
        }
    }

    override fun getIntrinsicWidth(): Int = frameW

    override fun getIntrinsicHeight(): Int = frameH

    override fun draw(canvas: Canvas) {
        val frameIndex = if (animate && running && totalFrames > 1) {
            val elapsed = (SystemClock.uptimeMillis() - startTimeMs).coerceAtLeast(0L)
            ((elapsed / frameDurationMs) % totalFrames).toInt()
        } else 0
        val frame = spritesheetFrameBounds(bitmap.width, bitmap.height, cols, rows, frameIndex)
        srcRect.set(frame[0], frame[1], frame[2], frame[3])
        canvas.drawBitmap(bitmap, srcRect, bounds, paint)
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
        if (!animate || totalFrames <= 1 || running) return
        running = true
        startTimeMs = SystemClock.uptimeMillis()
        invalidateSelf()
        scheduleSelf(tick, startTimeMs + frameDurationMs)
    }

    override fun stop() {
        if (!running) return
        running = false
        unscheduleSelf(tick)
    }
}
