package app.com.tmlpocket.feature.installation.conversion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Base64
import androidx.core.graphics.PathParser
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** Rasterizes the launcher's own geometric drawings, on device. */
internal class TouchDrawings private constructor(val recipes: JSONObject, private val revision: String, private val cache: String) {
    companion object {
        @Volatile private var instance: TouchDrawings? = null

        fun load(context: Context): TouchDrawings = instance ?: synchronized(this) {
            instance ?: read(context, "launcher/touch-drawings.json", "drawn-touch-v1").also { instance = it }
        }

        fun peExtras(context: Context) = read(context, "mobile-controls/pe-extras.json", "pe-touch-v1")

        fun forSource(context: Context, source: String) = when (source) {
            "calamity", "fargo" -> read(context, "launcher/$source-drawings.json", "$source-touch-v1")
            else -> load(context)
        }

        private fun read(context: Context, path: String, cache: String) =
            context.assets.open(path).use { stream ->
                val bytes = stream.readBytes()
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                TouchDrawings(JSONObject(bytes.toString(Charsets.UTF_8)), digest.take(12).joinToString("") { "%02x".format(it) }, cache)
            }
    }

    fun render(name: String): Bitmap {
        val recipe = recipes.getJSONArray(name)
        val size = recipe.getJSONArray(0)
        val viewport = recipe.getJSONArray(1)
        val bitmap = Bitmap.createBitmap(size.getInt(0), size.getInt(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(bitmap.width / viewport.number(0), bitmap.height / viewport.number(1))
        draw(canvas, recipe.getJSONArray(2), viewport)
        return bitmap
    }

    fun writeRaw(name: String, destination: File) {
        val parent = checkNotNull(destination.parentFile)
        check(parent.isDirectory || parent.mkdirs())
        val temp = File.createTempFile(".draw-", ".tmp", parent)
        try {
            val bitmap = render(name)
            try {
                val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(1).putInt(bitmap.width).putInt(bitmap.height)
                header.flip()
                // Use a zero-position direct buffer: Android 9's Bitmap_copyPixelsToBuffer passes
                // (base + position) to ReleasePrimitiveArrayCritical for heap buffers, aborting in free().
                val pixels = ByteBuffer.allocateDirect(bitmap.byteCount)
                bitmap.copyPixelsToBuffer(pixels) // Android stores premultiplied RGBA in native memory.
                pixels.clear()
                temp.outputStream().channel.use { channel ->
                    while (header.hasRemaining()) channel.write(header)
                    while (pixels.hasRemaining()) channel.write(pixels)
                }
            } finally {
                bitmap.recycle()
            }
            Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    // The managed texture loader consumes rawimg files. A cache entry is published only
    // after its complete contents have been written. Original files stay in their own root.
    fun prepareGame(context: Context): File {
        val root = File(context.cacheDir, "$cache/$revision")
        check(root.isDirectory || root.mkdirs())
        for (name in recipes.keys()) {
            val destination = File(root, "$name.rawimg")
            val size = recipes.getJSONArray(name).getJSONArray(0)
            if (destination.length() == 12L + size.getInt(0) * size.getInt(1) * 4) continue
            writeRaw(name, destination)
        }
        return root
    }

    private fun JSONArray.number(index: Int) = getDouble(index).toFloat()

    private fun draw(canvas: Canvas, paths: JSONArray, viewport: JSONArray) {
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (index in 0 until paths.length()) {
            val op = paths.getJSONArray(index)
            if (op.getString(0) == "pixels") {
                val w = op.getInt(1)
                val h = op.getInt(2)
                val colors = op.getJSONArray(3)
                val palette = IntArray(colors.length()) { Color.parseColor(colors.getString(it)) }
                val indices = Base64.decode(op.getString(4), Base64.NO_WRAP)
                require(indices.size == w * h)
                val rgba = IntArray(indices.size) { palette[indices[it].toInt() and 255] }
                val tile = Bitmap.createBitmap(rgba, w, h, Bitmap.Config.ARGB_8888)
                try {
                    val bounds = RectF(0f, 0f, viewport.number(0), viewport.number(1))
                    canvas.drawBitmap(tile, null, bounds, Paint().apply { isFilterBitmap = false })
                } finally { tile.recycle() }
                continue
            }
            val path = PathParser.createPathFromPathData(op.getString(1))
            if (!op.isNull(2)) {
                brush.style = Paint.Style.FILL
                brush.color = Color.parseColor(op.getString(2))
                canvas.drawPath(path, brush)
            }
            if (!op.isNull(3)) {
                brush.style = Paint.Style.STROKE
                brush.color = Color.parseColor(op.getString(3))
                brush.strokeWidth = op.number(4)
                canvas.drawPath(path, brush)
            }
        }
    }
}
