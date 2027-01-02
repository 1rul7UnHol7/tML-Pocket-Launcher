package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.feature.launcher.activeInterfaceLayout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import org.json.JSONObject

private val padRules = ControlLayoutRules.pad
private val bottoms = ControlLayoutRules.bottoms
private val heights = ControlLayoutRules.heights

internal data class PadArea(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right get() = left + width
    val bottom get() = top + height
    fun intersects(other: PadArea) = left < other.right && right > other.left && top < other.bottom && bottom > other.top
}

private fun PadArea.placed(region: JSONObject?, screenWidth: Float): PadArea {
    if (region == null || !region.has("CenterX") || !region.has("CenterY")) return this
    val scale = region.num("Scale", 1f).coerceIn(.5f, minOf(2f, screenWidth / width, 1080 / height))
    val w = min(screenWidth, width * scale)
    val h = min(1080f, height * scale)
    val x = (region.num("CenterX", .5f) * screenWidth - w / 2).coerceIn(0f, screenWidth - w)
    val y = (region.num("CenterY", .5f) * 1080 - h / 2).coerceIn(0f, 1080 - h)
    return PadArea(round(x), round(y), round(w), round(h))
}

// Match MobileTouchpadLayout on the 1080-high preview canvas.
internal fun withTouchpadDefaults(
    keys: List<JSONObject>, profile: JSONObject, aspect: Float, uiScale: Float, pitch: Float, inset: Float, scale: Float,
    hotbar: PadArea, edited: Boolean,
): List<JSONObject> {
    val pad = keys.none { it.launcherData?.optString("type") == "touchpad" }
    if (!pad && keys.none { key ->
            key.launcherData?.let { it.optString("type") == "touchpad" && it.optBoolean("isVisible", true) } == true
        }) return keys
    val toggle = keys.none { it.buttonBinding() == "ToggleTouchpad" }
    if (pad && edited) return keys
    val width = aspect * 1080
    val unit = min(1080f, width * 9 / 16)
    val gap = padRules.number("gap") * unit
    val side = if (toggle) padRules.number("toggle") * unit else 0f
    val extra = side + if (pad && toggle) gap else 0f
    val regions = profile.activeInterfaceLayout()?.optJSONObject("Regions")
    val panels = listOf(
        hotbar,
        PadArea(inset, 0f, round(pitch * 13.4f), round(pitch * 7.1f))
            .placed(regions?.optJSONObject("InventoryLeftPanel"), width),
        PadArea(width - inset - round(pitch * 9.2f), 0f, round(pitch * 9.2f), pitch * 8)
            .placed(regions?.optJSONObject("InventoryRightPanel"), width),
    )
    val areas = keys.map { key ->
        if (key.launcherData?.optBoolean("isVisible", true) == false) return@map null
        val b = controlBounds(key, profile, aspect, uiScale)
        val angle = Math.toRadians((key.launcherData?.num("rotation", 0f) ?: 0f).toDouble())
        val c = abs(cos(angle)).toFloat()
        val s = abs(sin(angle)).toFloat()
        val w = b.width * width * c + b.height * 1080 * s
        val h = b.width * width * s + b.height * 1080 * c
        // Native buttons use integer hit rectangles. Sticks and rotated imports enclose both edges.
        if (key.launcherData == null && key.kind != 0) {
            return@map PadArea((b.x * width - w / 2).toInt().toFloat(), (b.y * 1080 - h / 2).toInt().toFloat(),
                w.toInt().toFloat(), h.toInt().toFloat())
        }
        val x = floor(b.x * width - w / 2)
        val y = floor(b.y * 1080 - h / 2)
        PadArea(x, y, ceil(b.x * width + w / 2) - x, ceil(b.y * 1080 + h / 2) - y)
    }.toMutableList()
    val fitted = if (pad) keys else keys.mapIndexed { i, key ->
        val data = key.launcherData
        val bounds = areas[i]
        if (data?.optString("type") != "touchpad" || bounds == null || data.num("rotation", 0f) != 0f ||
            !key.optBoolean("ShowInInventory", true) || panels.none(bounds::intersects)) return@mapIndexed key
        var top = bounds.top
        var bottom = 1080 * bottoms.first()
        for (area in panels + areas.filterNotNull()) {
            if (area === bounds || area.left >= bounds.right || area.right <= bounds.left || area.bottom <= bounds.top) continue
            if (area.top < bounds.bottom) top = max(top, area.bottom + gap)
            else bottom = min(bottom, area.top - gap)
        }
        val original = controlBounds(key, profile, aspect, uiScale).height * 1080
        val h = min(original, bottom - top)
        if (h < min(original, padRules.number("minimumHeight") * unit)) return@mapIndexed key
        areas[i] = bounds.copy(top = top, height = h)
        val resized = data.merged("height" to data.num("height", .2f) * h / original)
        key.merged("Y" to top / 1080, "Launcher" to key.getJSONObject("Launcher").merged("Data" to resized))
    }
    if (edited || !pad && !toggle) return fitted
    val occupied = panels + areas.filterNotNull()
    val box = findPadArea(occupied.sortedBy { it.left }, width, unit, gap, pad, extra)
    return buildList {
        addAll(fitted)
        if (pad) {
            val dimensionUnit = 1080f / ControlLayoutRules.freeScale * scale
            val data = params("type" to "touchpad", "shape" to "RECTANGLE", "cornerRadius" to 14,
                "opacity" to .18, "borderOpacity" to .55, "multitouch" to true, "name" to "",
                "width" to (box.width - extra) / dimensionUnit, "height" to box.height / dimensionUnit)
            add(params("Id" to "touchpad-default", "Kind" to 4, "Action" to 32, "ShowInInventory" to true,
                "Launcher" to params("Data" to data), "X" to box.left / width, "Y" to box.top / 1080))
        }
        if (toggle) add(params("Id" to "button-ToggleTouchpad", "Kind" to 1, "Action" to 49, "ShowInInventory" to true,
            "X" to (box.right - side / 2) / width, "Y" to (box.top + box.height / 2) / 1080, "Size" to side / (ControlLayoutRules.buttonDiameter * scale)))
    }
}

private fun findPadArea(
    occupied: List<PadArea>, width: Float, unit: Float, gap: Float, pad: Boolean, extra: Float,
): PadArea {
    val desired = (if (pad) padRules.number("width") * unit else 0f) + extra
    var result = PadArea((width - desired) / 2, 1080 * padRules.number("fallbackTop"), desired, heights[1] * unit)
    var best = Float.NEGATIVE_INFINITY
    for (bottom in bottoms) {
        for (fraction in heights) {
            val h = if (pad) fraction * unit else extra
            val y = bottom * 1080 - h
            var left = gap
            fun consider(end: Float) {
                val w = min(desired, end - left)
                if (w < extra + (if (pad) unit * padRules.number("minimumWidth") else 0f)) return
                val x = ((width - w) / 2).coerceIn(left, max(left, end - w))
                val score = w + h - abs(x + w / 2 - width / 2) * padRules.number("centerPenalty") - abs(bottom - bottoms.first()) * unit
                if (score > best) {
                    best = score
                    result = PadArea(x, y, w, h)
                }
            }
            for (r in occupied) {
                if (r.bottom + gap <= y || r.top - gap >= y + h) continue
                consider(r.left - gap)
                left = max(left, r.right + gap)
            }
            consider(width - gap)
            if (!pad) break
        }
    }
    return result
}
