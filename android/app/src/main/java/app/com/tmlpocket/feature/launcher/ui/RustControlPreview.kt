package app.com.tmlpocket.feature.launcher.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Base64
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class ControlThumbnail(val id: Long, val rgba: ByteArray, val width: Int, val height: Int)

// The Compose editor and native layout picker share the same inset and
// outline. Sample the actual theme so switching packs keeps the chosen shape.
internal fun drawPreviewPlate(canvas: Canvas, w: Float, h: Float, src: Bitmap, data: JSONObject, gilt: Boolean) {
    val bounds = RectF(0f, 0f, w, h)
    val path = Path()
    val points = data.optJSONArray("polygonPoints").objects()
    when {
        data.optString("shape") == "POLYGON" && points.size >= 3 -> {
            for ((i, p) in points.withIndex()) {
                val x = p.num("x", .5f) * w
                val y = p.num("y", .5f) * h
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        data.optString("shape") == "CIRCLE" -> path.addOval(bounds, Path.Direction.CW)
        else -> {
            val side = data.optString("cornerSide", "ALL")
            val radius = data.num("cornerRadius", 8f).coerceIn(0f, minOf(w, h) / 2)
            fun corner(x: String, y: String) = if (side == "ALL" || side == x || side == y) radius else 0f
            val corners = floatArrayOf(corner("LEFT", "TOP"), corner("RIGHT", "TOP"),
                corner("RIGHT", "BOTTOM"), corner("LEFT", "BOTTOM"))
            path.addRoundRect(bounds, FloatArray(8) { corners[it / 2] }, Path.Direction.CW)
        }
    }
    fun sample(x: Int, y: Int) = src.getPixel((x * 2 + 1) * src.width / 60, (y * 2 + 1) * src.height / 60)
    val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    val unit = minOf(w, h) / 30f
    val save = canvas.save()
    canvas.clipPath(path)
    ink.color = sample(15, 15)
    canvas.drawRect(bounds, ink)
    ink.color = sample(15, 22)
    canvas.drawRect(0f, h * .7f, w, h, ink)
    ink.style = Paint.Style.STROKE
    ink.strokeJoin = Paint.Join.ROUND
    for (band in (if (gilt) 3 else 2) downTo 0) {
        ink.color = if (gilt) sample(1 + band, 12) else sample(14, band)
        ink.strokeWidth = (band + 1) * unit * 2
        canvas.drawPath(path, ink)
    }
    canvas.restoreToCount(save)
}

internal fun JSONObject.previewControls(): List<JSONObject> {
    if (optBoolean("HideGameControls")) return emptyList()
    val scale = 1.05f * num("UIScale", 1f).coerceIn(.5f, 1f)
    return visibleControls(this, 16f / 9f, scale).filter { it.launcherData?.optBoolean("isVisible", true) != false }
}

// Rasterize only the controls in the selected layout, off the render and main threads.
internal suspend fun renderControlThumbnails(profile: JSONObject, textures: JSONObject, key: String): Map<Int, ControlThumbnail> {
    val result = mutableMapOf<Int, ControlThumbnail>()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val scale = 1.05f * profile.num("UIScale", 1f).coerceIn(.5f, 1f)
    for ((index, control) in profile.previewControls().withIndex()) {
        currentCoroutineContext().ensureActive()
        val art = controlArtwork(control, textures)
        val data = control.paint
        val base = art.source ?: textures.optString(art.base)
        val overlay = when {
            art.source != null -> ""
            art.wheelGlyph != null -> textures.optString(art.wheelGlyph)
            data == null || art.pixelArt -> textures.optString(art.glyph)
            else -> ""
        }
        if (base.isBlank() && overlay.isBlank()) continue
        val bounds = controlBounds(control, profile, 16f / 9f, scale)
        val w = (bounds.width * 1920).toInt().coerceIn(16, 256)
        val h = (bounds.height * 1080).toInt().coerceIn(16, 256)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val toolbar = control.kind == 1 && control.index("Action", gameActions) in listOf(13, 14, 16, 37, 48)
            val defaultShape = if (toolbar || control.kind == 4) "RECTANGLE" else "CIRCLE"
            val shape = data?.optString("shape", defaultShape) ?: defaultShape
            val themed = art.pixelArt || art.source != null
            if (!themed && shape == "RECTANGLE") {
                val side = data?.optString("cornerSide", "ALL") ?: "ALL"
                val radius = data?.num("cornerRadius", 8f)?.coerceIn(0f, 80f) ?: if (toolbar) 0f else 8f
                fun corner(x: String, y: String) = if (side == "ALL" || side == x || side == y) radius else 0f
                val corners = floatArrayOf(corner("LEFT", "TOP"), corner("RIGHT", "TOP"),
                    corner("RIGHT", "BOTTOM"), corner("LEFT", "BOTTOM"))
                canvas.clipPath(Path().apply { addRoundRect(rect, FloatArray(8) { corners[it / 2] }, Path.Direction.CW) })
            } else if (!themed && shape == "CIRCLE") {
                canvas.clipPath(Path().apply { addRoundRect(rect, minOf(w, h) * .5f, minOf(w, h) * .5f, Path.Direction.CW) })
            }
            fun layer(encoded: String, factor: Float, plate: Boolean = false): Boolean {
                if (encoded.isBlank()) return false
                val src = runCatching {
                    val bytes = Base64.decode(encoded.substringAfter(','), Base64.DEFAULT)
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 512) options.inSampleSize *= 2
                    options.inJustDecodeBounds = false
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                }.getOrNull() ?: return false
                try {
                    val ratio = minOf(w.toFloat() / src.width, h.toFloat() / src.height) * factor
                    val dst = RectF(rect).apply { inset((w - src.width * ratio) / 2, (h - src.height * ratio) / 2) }
                    if (plate && data != null) drawPreviewPlate(canvas, rect.width(), rect.height(), src, data,
                        textures.optString("theme") == "calamity")
                    else canvas.drawBitmap(src, null, dst, paint)
                } finally { src.recycle() }
                return true
            }
            val hasBase = layer(base, 1f, art.shaped)
            val hasGlyph = layer(overlay, art.inset)
            if (!hasBase && !hasGlyph) continue
            val id = RustLibraryState.thumbHash("control:$key:$index")
            result[index] = ControlThumbnail(id, RustUiBridge.bitmapToStraightRgba(bitmap, false), w, h)
        } finally { bitmap.recycle() }
    }
    return result
}
