package app.com.tmlpocket.feature.launcher.ui

import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.withClip
import kotlin.math.roundToInt
import org.json.JSONObject

internal fun JSONObject.touchpadInk() =
    (num("opacity", .35f) / ControlLayoutRules.pad.number("fullInkAt")).coerceIn(0f, 1f)

// Match the game's cached touchpad surface. The theme glyph is a separate, square layer.
internal fun drawTouchpadSurface(canvas: Canvas, w: Float, h: Float, data: JSONObject) {
    val path = previewOutline(w, h, data)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    fun alpha(value: Float) = (value.coerceIn(0f, 1f) * 255).roundToInt()
    paint.color = data.optLong("bgColor", 0xff2a2a2a).toInt()
    paint.alpha = alpha(data.num("opacity", .35f))
    canvas.drawPath(path, paint)
    canvas.withClip(path) {
        paint.color = data.optLong("strokeColor", 0xffaaaaaa).toInt()
        val rules = ControlLayoutRules.pad
        val side = minOf(w, h)
        val pitch = side * rules.number("dotPitch")
        if (pitch >= 1f && data.optString("shape", "RECTANGLE") == "RECTANGLE" && data.optString("nativeTexture").isEmpty()) {
            val radius = pitch * rules.number("dotSize") / 2
            val clear = (side * rules.number("glyphSize") + pitch) / 2
            val cols = (w / (2 * pitch) - .5f).toInt()
            val rows = (h / (2 * pitch) - .5f).toInt()
            paint.alpha = alpha(rules.number("dotOpacity") * data.touchpadInk())
            for (row in -rows..rows) for (col in -cols..cols) {
                val dx = col * pitch
                val dy = row * pitch
                if (dx * dx + dy * dy <= clear * clear) continue
                val x = w / 2 + dx
                val y = h / 2 + dy
                canvas.drawRect(x - radius, y - radius, x + radius, y + radius, paint)
            }
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * data.num("strokeWidth", 1.5f).coerceIn(0f, 12f)
        paint.alpha = alpha(data.num("borderOpacity", .5f))
        if (paint.strokeWidth > 0) canvas.drawPath(path, paint)
    }
}
