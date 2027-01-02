package app.com.tmlpocket.feature.launcher.ui

import kotlin.math.max
import kotlin.math.min
import org.json.JSONObject

// The game embeds this same resource. Never infer a template from the active texture source.
internal object ControlLayoutRules {
    private val rules = requireNotNull(javaClass.getResourceAsStream("/control-layout.json"))
        .bufferedReader().use { JSONObject(it.readText()) }
    val clusterHalfWidth = rules.number("clusterHalfWidth")
    val buttonDiameter = rules.number("buttonDiameter")
    val stickDiameter = rules.number("stickDiameter")
    val grappleFace = rules.number("grappleFace")
    val hotbarFace = rules.number("hotbarFace")
    val pitch = rules.number("pitch")
    val freeScale = rules.number("freeScale")
    val automaticScale = rules.number("automaticScale")
    val hudRatio = rules.number("hudRatio")
    val hudScale = rules.number("hudScale")
    val hotbar = rules.getJSONObject("hotbar")
    val toolbarSize = rules.number("toolbarSize")
    val toolbarInset = rules.number("toolbarInset")
    val toolbar = rules.getJSONArray("toolbar").let { row -> List(row.length()) { row.getString(it) } }
    val pad = rules.getJSONObject("touchpad")
    val bottoms = pad.fractions("bottoms")
    val heights = pad.fractions("heights")
    private val textures = rules.getJSONObject("textures")
    private val simple = rules.getJSONObject("simple")
    private val advanced = rules.getJSONObject("advanced")

    fun texture(binding: String) = textures.getString(binding)
    fun unit(scale: Float) = scale * (buttonDiameter / pitch)
    fun template(mirrored: Boolean) = if (mirrored) advanced else simple

    fun anchor(
        profile: JSONObject, left: Boolean, mirrored: Boolean, width: Float, resolution: Float, scale: Float,
    ): StickAnchor {
        val spec = template(mirrored).getJSONObject(if (left) "move" else "aim")
        val unit = if (mirrored) unit(scale) else scale
        val padding = profile.num("EdgePadding", 18f) * scale / 2 - if (mirrored) 9 * scale else 0f
        val inset = max(width * spec.num("minWidth", 0f), spec.number("x") * unit + padding)
        val bottom = spec.number("y") * unit + padding
        val margin = min(width * .25f, clusterHalfWidth * scale)
        val outer = min(margin, rules.number("outerMargin") * scale)
        val prefix = if (left) "LeftStickOffset" else "RightStickOffset"
        val x = (if (left) inset else width - inset) + profile.num(prefix + "X", 0f) * resolution
        val y = 1080 - bottom + profile.num(prefix + "Y", 0f) * resolution
        return StickAnchor(
            x.coerceIn(if (!left) width / 2 + margin else if (mirrored) outer else margin,
                if (left) width / 2 - margin else width - outer),
            y.coerceIn(min(540f, spec.number("top") * scale), 1080 - min(540f, spec.number("bottom") * scale)),
            spec.number("radius") * unit, spec.number("clearance") * scale,
        )
    }
}

internal data class StickAnchor(val x: Float, val y: Float, val radius: Float, val clearance: Float)

internal fun JSONObject.number(key: String) = getDouble(key).toFloat()

private fun JSONObject.fractions(key: String) = getJSONArray(key).let { values ->
    List(values.length()) { values.getDouble(it).toFloat() }
}
