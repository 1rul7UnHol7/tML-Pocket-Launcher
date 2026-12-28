package app.com.tmlpocket.feature.installation.conversion

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONArray
import org.json.JSONObject

internal object MobileControlArtPreview {
    fun read(context: Context, root: File?, source: String): JSONObject {
        val result = JSONObject()
        val manifest = context.assets.open("mobile-controls/control-textures.json").bufferedReader().use {
            JSONObject(it.readText())
        }
        val pe = root?.let { PeInterfaceArt.resolve(context, it) }
        val paths = mutableMapOf<String, String>()
        val textures = manifest.getJSONObject("textures")
        for (id in textures.keys()) {
            paths[id] = textures.getJSONObject(id).getString("file").replaceAfterLast('.', "rawimg")
        }
        val mappings = manifest.getJSONObject("mappings")
        for (name in mappings.keys()) {
            paths[name] = paths.getValue(mappings.getString(name))
        }
        val inventoryTextures = context.assets.open("mobile-controls/inventory-materials.json").bufferedReader().use {
            JSONArray(it.readText())
        }
        for (index in 0 until inventoryTextures.length()) {
            val name = inventoryTextures.getString(index)
            val path = "MobileInventory/$name"
            paths[path] = "$path.rawimg"
        }
        for (id in listOf(28, 110, 2349)) paths["Items/Item_$id"] = "Items/Item_$id.rawimg"
        // PE supplies complete buttons. Drawn themes put these glyphs on a separate plate.
        for (name in listOf("ZoomPair", "QuickPotions")) {
            if (pe != null) paths[name] = "MobileControls/$name.rawimg"
            else paths["ControlInsets/$name"] = "ControlInsets/$name.rawimg"
        }
        if (pe == null) for (name in listOf("Hub", "Dial", "Divider"))
            paths["Radial/$name"] = "Radial/$name.rawimg"
        val drawings by lazy { if (source == "calamity") TouchDrawings.calamity(context) else TouchDrawings.load(context) }
        result.put("theme", if (pe != null) "pe" else source)
        val images = paths.values.toSet().associateWith { path ->
            val name = path.removeSuffix(".rawimg")
            if (pe != null) pe[name]?.let { runCatching { encodePng(it) }.getOrNull() }
            else name.takeIf { drawings.recipes.has(it) }?.let { encodePng(drawings.render(it)) }
        }
        for ((name, path) in paths) images[path]?.let { result.put(name, it) }
        return result
    }

    private fun encodePng(file: File): String {
        require(file.isFile && file.length() in 13..(16L * 1024 * 1024))
        return encodePng(file.readBytes())
    }

    private fun encodePng(bytes: ByteArray): String {
        DataInputStream(bytes.inputStream()).use { input ->
            val header = ByteArray(12)
            input.readFully(header)
            val fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            require(fields.int == 1)
            val width = fields.int
            val height = fields.int
            require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 4_000_000)
            val rgba = ByteArray(width * height * 4)
            input.readFully(rgba)
            require(input.read() == -1)
            val pixels = IntArray(width * height) { index ->
                val offset = index * 4
                val alpha = rgba[offset + 3].toInt() and 0xff
                val red = unpremultiply(rgba[offset].toInt() and 0xff, alpha)
                val green = unpremultiply(rgba[offset + 1].toInt() and 0xff, alpha)
                val blue = unpremultiply(rgba[offset + 2].toInt() and 0xff, alpha)
                (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            }
            return encodePng(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888))
        }
    }

    private fun encodePng(bitmap: Bitmap): String {
        return try {
            val png = java.io.ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
            "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    private fun unpremultiply(channel: Int, alpha: Int): Int =
        if (alpha == 0) 0 else (channel * 255 / alpha).coerceAtMost(255)
}
