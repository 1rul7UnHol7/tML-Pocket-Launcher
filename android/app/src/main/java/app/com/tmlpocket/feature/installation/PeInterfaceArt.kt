package app.com.tmlpocket.feature.installation

import android.content.Context
import java.io.File
import org.json.JSONObject

/** The launcher preview and the game consume the same PE-only file index. */
internal object PeInterfaceArt {
    fun excluded(root: File): Set<String> {
        val report = File(root.parentFile, "conversion-report.json")
        if (!report.isFile) return emptySet()
        val data = JSONObject(report.readText())
        // Older converters wrote PC drawings into the import. Ignore those in place.
        return buildSet {
            for (key in listOf("drawn_control_sprites", "missing_control_sprites")) {
                val names = data.optJSONArray(key) ?: continue
                for (i in 0 until names.length()) add(names.getString(i))
            }
        }
    }

    fun resolve(context: Context, root: File): Map<String, File> {
        fun json(name: String) = context.assets.open("mobile-controls/$name.json")
            .bufferedReader().use { JSONObject(it.readText()) }
        val names = json("control-sprites").getJSONObject("assets").keys().asSequence().toList()
        val excluded = excluded(root)
        val files = mutableMapOf<String, File>()
        for (name in names) {
            if (name in excluded) continue
            val file = File(root, "$name.rawimg")
            if (file.length() > 12) files[name] = file
        }
        if (files.isEmpty()) return emptyMap()
        val extras = TouchDrawings.peExtras(context)
        val extraRoot = extras.prepareGame(context)
        for (name in extras.recipes.keys()) files.putIfAbsent(name, File(extraRoot, "$name.rawimg"))
        val aliases = json("asset-aliases")
        for (name in aliases.keys()) {
            files[aliases.getString(name)]?.let { files.putIfAbsent(name, it) }
        }
        // A different game version can lack individual atlas layers. Keep surfaces
        // usable without ever resolving a filename in the PC cache.
        for (name in names) {
            if (name in files) continue
            val leaf = name.substringAfter('/')
            val fallback = when {
                leaf.endsWith("Panel") || leaf.endsWith("Popup") -> "MobileHud/EmotePanel"
                leaf.contains("Slot") || leaf.startsWith("Tool") -> "MobileHud/EmoteSlot"
                leaf.endsWith("Button") || leaf.endsWith("Row") || leaf.endsWith("Title") -> "MobileHud/EmoteHeader"
                leaf.endsWith("Circle") || leaf == "JoystickPad" -> "MobileControls/PhoneTealCircle"
                else -> "MobileControls/PhoneUnboundGlyph"
            }
            files[name] = files[fallback] ?: files.getValue("MobileMenu/Missing")
        }
        for (name in aliases.keys()) files.putIfAbsent(name, files.getValue(aliases.getString(name)))
        return files
    }
}
