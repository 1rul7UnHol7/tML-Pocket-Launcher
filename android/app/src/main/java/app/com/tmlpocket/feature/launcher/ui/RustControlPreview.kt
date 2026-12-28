package app.com.tmlpocket.feature.launcher.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Base64
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class ControlThumbnail(val id: Long, val rgba: ByteArray, val width: Int, val height: Int)

// Rasterize inside the same rotated envelope that the picker sends to the renderer.
internal class ThumbnailFrame(val width: Float, val height: Float, val rotation: Float) {
    private val radians = Math.toRadians(rotation.toDouble())
    private val c = abs(cos(radians)).toFloat()
    private val s = abs(sin(radians)).toFloat()
    val spanX = width * c + height * s
    val spanY = width * s + height * c
    private val scale = minOf(1f, 256f / maxOf(spanX, spanY))
    val pixelsWide = (spanX * scale).roundToInt().coerceAtLeast(1)
    val pixelsHigh = (spanY * scale).roundToInt().coerceAtLeast(1)
}

internal fun ControlBounds.thumbnailFrame(pad: JSONObject?) =
    ThumbnailFrame((width * 1920).coerceAtLeast(1f), (height * 1080).coerceAtLeast(1f), pad?.num("rotation", 0f) ?: 0f)

internal fun previewOutline(w: Float, h: Float, data: JSONObject): Path {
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
        data.optString("shape") == "CIRCLE" -> {
            if (data.optString("type") == "touchpad") path.addCircle(w / 2, h / 2, minOf(w, h) / 2, Path.Direction.CW)
            else path.addOval(bounds, Path.Direction.CW)
        }
        else -> {
            val side = data.optString("cornerSide", "ALL")
            val radius = data.num("cornerRadius", 8f).coerceIn(0f, minOf(w, h) / 2)
            fun corner(x: String, y: String) = if (side == "ALL" || side == x || side == y) radius else 0f
            val corners = floatArrayOf(corner("LEFT", "TOP"), corner("RIGHT", "TOP"),
                corner("RIGHT", "BOTTOM"), corner("LEFT", "BOTTOM"))
            path.addRoundRect(bounds, FloatArray(8) { corners[it / 2] }, Path.Direction.CW)
        }
    }
    return path
}

// The Compose editor and native layout picker share the same inset and outline.
internal fun drawPreviewPlate(canvas: Canvas, w: Float, h: Float, src: Bitmap, data: JSONObject, gilt: Boolean) {
    val bounds = RectF(0f, 0f, w, h)
    val path = previewOutline(w, h, data)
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
    val scale = previewHudRatio
    return visibleControls(this, 16f / 9f, scale).filter { it.launcherData?.optBoolean("isVisible", true) != false }
}

// Match the game's independent fill, outline, label and knob opacities.
internal fun drawCompactFace(canvas: Canvas, w: Float, h: Float, data: JSONObject, label: String) {
    val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    fun color(key: String, opacity: String, multiplier: Float = 1f) {
        brush.color = data.optInt(key, android.graphics.Color.WHITE)
        brush.alpha = (255 * data.num(opacity, 1f).coerceIn(0f, 1f) * multiplier).roundToInt()
    }
    val stick = data.optString("type") == "joystick"
    val path = previewOutline(w, h, data)
    color("bgColor", "opacity", if (stick) .8f else 1f)
    canvas.drawPath(path, brush)
    brush.style = Paint.Style.STROKE
    brush.strokeWidth = data.num("strokeWidth", 1.5f)
    color("strokeColor", "borderOpacity")
    if (brush.strokeWidth > 0) canvas.drawPath(path, brush)
    brush.style = Paint.Style.FILL
    if (stick) {
        val radius = minOf(w, h) * data.num("stickKnobSize", .36f) / 2
        brush.color = 0xff7d7d7d.toInt()
        brush.alpha = (255 * data.num("stickOpacity", .75f).coerceIn(0f, 1f)).roundToInt()
        canvas.drawCircle(w / 2, h / 2, radius, brush)
        brush.color = android.graphics.Color.WHITE
        brush.alpha = (102 * data.num("stickOpacity", .75f).coerceIn(0f, 1f)).roundToInt()
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = 1f
        canvas.drawCircle(w / 2, h / 2, radius * .8f, brush)
    } else if (label.isNotBlank()) {
        color("textColor", "textOpacity")
        brush.textAlign = Paint.Align.CENTER
        brush.textSize = h * .32f
        brush.textSize *= minOf(1f, w * .87f / brush.measureText(label).coerceAtLeast(1f))
        canvas.drawText(label, w / 2, (h - brush.ascent() - brush.descent()) / 2, brush)
    }
}

// Rasterize only the controls in the selected layout, off the render and main threads.
internal suspend fun renderControlThumbnails(profile: JSONObject, textures: JSONObject, key: String,
                                             labels: List<String> = emptyList()): Map<Int, ControlThumbnail> {
    val result = mutableMapOf<Int, ControlThumbnail>()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val scale = profile.previewHudRatio
    for ((index, control) in profile.previewControls().withIndex()) {
        currentCoroutineContext().ensureActive()
        val art = controlArtwork(control, textures)
        val compact = art.compact
        val data = control.paint ?: compact
        val base = art.source ?: textures.optString(art.base)
        val overlay = when {
            compact != null -> textures.optString(art.glyph)
            art.source != null -> ""
            art.wheelGlyph != null -> textures.optString(art.wheelGlyph)
            data == null || art.pixelArt -> textures.optString(art.glyph)
            else -> ""
        }
        val pad = data?.takeIf { it.optString("type") == "touchpad" }
        if (base.isBlank() && overlay.isBlank() && pad == null && compact == null) continue
        val bounds = controlBounds(control, profile, 16f / 9f, scale)
        val frame = bounds.thumbnailFrame(pad)
        val w = frame.width
        val h = frame.height
        val bitmap = Bitmap.createBitmap(frame.pixelsWide, frame.pixelsHigh, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.translate(bitmap.width / 2f, bitmap.height / 2f)
            canvas.scale(bitmap.width / frame.spanX, bitmap.height / frame.spanY)
            canvas.rotate(frame.rotation)
            canvas.translate(-w / 2, -h / 2)
            val rect = RectF(0f, 0f, w, h)
            if (pad != null && art.source == null) drawTouchpadSurface(canvas, w, h, pad)
            if (compact != null) drawCompactFace(canvas, w, h, compact,
                if (overlay.isBlank()) labels.getOrNull(index).orEmpty() else "")
            val toolbar = control.kind == 1 && control.index("Action", gameActions) in listOf(13, 14, 16, 37, 48)
            val defaultShape = if (toolbar || control.kind == 4) "RECTANGLE" else "CIRCLE"
            val shape = data?.optString("shape", defaultShape) ?: defaultShape
            val themed = compact != null || art.pixelArt || art.source != null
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
                    val ratio = minOf(w / src.width, h / src.height) * factor
                    val dst = RectF(rect).apply { inset((w - src.width * ratio) / 2, (h - src.height * ratio) / 2) }
                    if (plate && data != null) drawPreviewPlate(canvas, rect.width(), rect.height(), src, data,
                        textures.ornateControls())
                    else canvas.drawBitmap(src, null, dst, paint)
                } finally { src.recycle() }
                return true
            }
            art.pad?.let {
                paint.colorFilter = LightingColorFilter(GRAPPLE_PAD_TINT, 0)
                try { layer(textures.optString(it), 1f) } finally { paint.colorFilter = null }
            }
            paint.alpha = if (pad != null && art.source != null)
                (255 * pad.num("textureOpacity", 1f).coerceIn(0f, 1f)).roundToInt() else 255
            val hasBase = layer(base, art.faceScale, art.shaped)
            paint.alpha = (255 * art.glyphOpacity).roundToInt()
            val hasGlyph = layer(overlay, art.inset)
            paint.alpha = 255
            if (!hasBase && !hasGlyph && pad == null && compact == null) continue
            val id = RustLibraryState.thumbHash("control:$key:$index")
            result[index] = ControlThumbnail(id, RustUiBridge.bitmapToStraightRgba(bitmap, false), bitmap.width, bitmap.height)
        } finally { bitmap.recycle() }
    }
    return result
}
