package app.com.tmlpocket.feature.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

/** RAL archives may put the manifest, layout and assets inside a common directory. */
internal object RalControlLayout {
    const val MAX_BYTES = 64 * 1024 * 1024

    fun read(file: File): ControlLayoutArchive.Pack = ZipFile(file).use { zip ->
        require(file.length() <= MAX_BYTES && zip.size() <= 1026) { "布局包文件过大或过多" }
        val entries = mutableMapOf<String, String>()
        var total = 0L
        for (entry in zip.entries()) {
            val path = entry.name.replace('\\', '/').removeSuffix("/")
            require(path.isNotEmpty() && path.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
                path.none { it == ':' || it.isISOControl() }) { "布局包文件路径无效" }
            require(entry.size in 0..16L * 1024 * 1024) { "布局包文件过大" }
            total += entry.size
            require(total <= MAX_BYTES && entries.put(path, entry.name) == null) { "布局包文件重复或过大" }
        }
        val manifestPath = entries.keys.singleOrNull { it.substringAfterLast('/') == "manifest.json" }
            ?: error("布局包需包含唯一的 manifest.json")
        val prefix = manifestPath.removeSuffix("manifest.json")
        fun json(path: String, limit: Int): JSONObject {
            val entry = entries[prefix + path] ?: error("布局包缺少文件：$path")
            return ControlLayoutArchive.readJson(ControlLayoutArchive.bytes(zip, entry, limit))
        }
        val manifest = json("manifest.json", 1024 * 1024)
        require(!manifest.has("format")) { "不支持的布局包格式" }
        val metadata = ControlLayoutArchive.metadata(manifest, "version")
        val layout = json("layout.json", 2_000_000)
        convert(layout, metadata) { path ->
            entries[prefix + "assets/" + path]?.let { pngTexture(zip, it) }
        }
    }

    fun readLayout(input: InputStream, filename: String): ControlLayoutArchive.Pack {
        val bytes = ByteArrayOutputStream().also { ControlLayoutArchive.copyBounded(input, it, 2_000_000) }
        val layout = ControlLayoutArchive.readJson(bytes.toByteArray())
        val name = layout.optString("name").ifBlank { filename.substringBeforeLast('.') }
        val metadata = ControlLayoutArchive.metadata(JSONObject().put("name", name))
        return convert(layout, metadata) { null }
    }

    private fun convert(
        layout: JSONObject,
        metadata: ControlLayoutArchive.Metadata,
        loadTexture: (String) -> String?,
    ): ControlLayoutArchive.Pack {
        require(layout.optInt("version", 1) in 1..3) { "不支持的布局包版本" }
        val raw = layout.getJSONArray("controls")
        require(raw.length() in 1..256) { "布局包需要 1 至 256 个控件" }
        val controls = JSONArray()
        val textures = mutableMapOf<String, String?>()
        var embeddedLength = 0
        for (i in 0 until raw.length()) {
            val data = raw.getJSONObject(i)
            val kind = when (data.getString("type")) {
                "button" -> "Button"
                "joystick" -> "Joystick"
                "radialmenu" -> "RadialMenu"
                "touchpad" -> "Touchpad"
                else -> continue
            }
            val mode = data.optString("mode", "KEYBOARD")
            if (mode != "KEYBOARD" && !(kind == "Joystick" && mode == "MOUSE")) continue
            val texture = data.remove("texture") as? JSONObject
            data.remove("useTextureAlphaHitTest")
            data.remove("isRightStick")
            if (data.optString("keycode").startsWith("XBOX_")) continue
            restoreLegacyOpacity(data)
            cleanBinding(data)
            data.optJSONArray("sectors")?.let { sectors ->
                for (s in 0 until sectors.length()) {
                    val sector = sectors.getJSONObject(s)
                    sector.remove("iconPath")
                    cleanBinding(sector)
                }
            }
            val width = data.optDouble("width", .16)
            val height = data.optDouble("height", .16)
            // Some published packs keep zero-size placeholder controls.
            if (width !in .005..3.0 || height !in .005..3.0) continue
            val x = data.optDouble("x", 0.0).coerceIn(0.0, 1.0)
            val y = data.optDouble("y", 0.0).coerceIn(0.0, 1.0)
            data.put("x", x).put("y", y)
            val control = JSONObject().put("Id", "ral-$i").put("Kind", kind)
                .put("X", x).put("Y", y).put("Size", 1).put("Action", "LauncherControl")
                .put("JoystickRole", "Unbound").put("Multitouch", data.optBoolean("multitouch", true))
                .put("Launcher", JSONObject().put("Data", data))
            val normal = texture?.optJSONObject("normal")
            if (kind == "Button" && normal?.optBoolean("enabled") == true) {
                val texturePath = normal.optString("path").removePrefix("assets/")
                if (texturePath.endsWith(".png", ignoreCase = true)) {
                    val uri = textures.getOrPut(texturePath) { loadTexture(texturePath) }
                    if (uri != null) {
                        embeddedLength += uri.length
                        require(embeddedLength <= MobileControlsSettings.MAX_BYTES) { "触控配置文件过大（上限 2 MiB）" }
                        control.put("CustomTexture", uri)
                    }
                }
            }
            controls.put(control)
        }
        require(controls.length() > 0) { "布局包中没有可用的键鼠控件" }
        val preset = JSONObject().put("Name", metadata.name).put("Controls", controls)
        val profile = JSONObject().put("ControlLayout", "Custom").put("ActiveCustomPresetIndex", 0)
            .put("CustomPresets", JSONArray().put(preset))
        return ControlLayoutArchive.Pack(metadata.copy(skippedControls = raw.length() - controls.length()), profile)
    }

    private fun restoreLegacyOpacity(data: JSONObject) {
        // Older RAL layouts encoded all three opacities in the ARGB colors.
        if (listOf("opacity", "borderOpacity", "textOpacity").any {
                data.has(it) && data.optDouble(it, 0.0) >= 0.02
            }) return
        fun restore(field: String, color: String, fallback: Double) {
            val alpha = (data.optLong(color).toInt() ushr 24) / 255.0
            data.put(field, if (alpha > 0.02) alpha else fallback)
        }
        restore("opacity", "bgColor", 0.35)
        restore("borderOpacity", "strokeColor", 0.5)
        restore("textOpacity", "textColor", 0.9)
    }

    private fun cleanBinding(data: JSONObject) {
        if (data.optString("keycode") in setOf("SPECIAL_TOUCHPAD_RIGHT_BUTTON"))
            data.put("keycode", "UNKNOWN")
    }

    private fun pngTexture(zip: ZipFile, path: String): String? {
        val bytes = ControlLayoutArchive.bytes(zip, path, 16 * 1024 * 1024)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outMimeType != "image/png" || options.outWidth <= 0 || options.outHeight <= 0) return null
        val largest = maxOf(options.outWidth, options.outHeight)
        if (largest <= 256 && bytes.size <= 128 * 1024)
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes)
        options.inJustDecodeBounds = false
        options.inSampleSize = Integer.highestOneBit((largest / 128).coerceAtLeast(1))
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        try {
            val scale = minOf(1.0, 128.0 / maxOf(bitmap.width, bitmap.height))
            val icon = Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * scale).toInt()),
                maxOf(1, (bitmap.height * scale).toInt()), true)
            try {
                val output = ByteArrayOutputStream()
                if (!icon.compress(Bitmap.CompressFormat.PNG, 100, output)) return null
                return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray())
            } finally { if (icon !== bitmap) icon.recycle() }
        } finally { bitmap.recycle() }
    }
}
