package app.com.tmlpocket.feature.launcher

import app.com.tmlpocket.core.localization.LocalizedInputs
import org.json.JSONObject

// Only drawing data is shared. The active layout owns all positions and bindings.
internal object CompactArtwork {
    private val art = requireNotNull(javaClass.getResourceAsStream("/compact-art.json"))
        .bufferedReader().use { JSONObject(it.readText()) }
    private val styles = art.getJSONObject("styles")
    private val buttons = art.getJSONObject("buttons")
    private val sticks = art.getJSONObject("sticks")

    fun style(binding: String, stick: Boolean): JSONObject? =
        styles.optJSONObject((if (stick) sticks else buttons).optString(binding))

    // Strip only identical factory paint. Edited controls and custom images belong to the player.
    fun upgrade(profile: JSONObject): JSONObject {
        for (layout in listOf(profile.optJSONObject("InterfaceLayout"),
            profile.optJSONObject("InterfaceLayouts")?.optJSONObject("Custom1"))) {
            if (layout?.optString("Style") == "calamity") layout.remove("Style")
        }
        val layout = profile.optJSONObject("InterfaceLayout")
        if (layout != null && layout.length() == 2 && layout.optInt("FormatVersion") == 1
            && layout.optJSONObject("Regions")?.length() == 0) profile.remove("InterfaceLayout")
        val presets = profile.optJSONArray("CustomPresets") ?: return profile
        val preset = presets.optJSONObject(0) ?: return profile
        val title = ClassicLayout.COMPACT.title
        if (preset.optString("Name") in setOf(LocalizedInputs.compactLayoutName, "Compact Calamity layout"))
            preset.put("Name", title)
        val controls = preset.optJSONArray("Controls") ?: return profile
        val defaults = mutableSetOf<String>()
        for (i in 0 until controls.length()) {
            val control = controls.optJSONObject(i) ?: continue
            val id = control.optString("Id")
            if (!id.startsWith("button-") && !id.startsWith("joystick-")) continue
            val stick = id.startsWith("joystick-")
            val binding = if (stick) id.substringAfter('-').replaceFirstChar { it.uppercase() }
                else id.removePrefix("button-")
            val face = style(binding, stick) ?: continue
            val appearance = control.optJSONObject("Appearance") ?: continue
            val data = appearance.optJSONObject("Data") ?: continue
            if (appearance.length() != 1 || data.length() != face.length() || !face.keys().asSequence().all { key ->
                val a = data.opt(key)
                val b = face.get(key)
                if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b
            }) continue
            control.remove("Appearance")
            val field = if (stick) "JoystickRole" else "Action"
            if (control.optString(field) == binding && control.optString("Kind") == (if (stick) "Joystick" else "Button")
                && control.keys().asSequence().all { it in setOf("Id", "Kind", field, "X", "Y", "Size") })
                defaults += id
        }
        // The stock automatic preset never used its saved coordinates.
        if (presets.length() == 1 && preset.optBoolean("UseMobileLayoutPositions") && preset.optString("Name") == title
            && preset.length() == 3 && defaults.size == sticks.length() + buttons.length() && controls.length() == defaults.size
            && profile.optString("ControlLayout") in setOf("2", "Custom") && profile.isNull("EditedAdvanced")) {
            profile.remove("CustomPresets")
            profile.remove("ActiveCustomPresetIndex")
            profile.put("ControlLayout", 1)
        }
        return profile
    }
}
