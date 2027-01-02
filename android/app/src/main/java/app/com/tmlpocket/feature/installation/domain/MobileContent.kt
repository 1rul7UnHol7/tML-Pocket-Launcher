package app.com.tmlpocket.feature.installation.domain

import java.io.File
import org.json.JSONObject

internal data class MobilePackage(val packageName: String, val version: String, val fingerprint: String)

/** File and metadata checks shared by installation and PE conversion. */
internal object MobileContent {
    const val CACHE_SCHEMA = "rawimg-lz4-1"
    private val assetPath = Regex("""(?:Images|Sounds|Fonts)/(?:[\w. -]+/)*[\w. -]+\.xnb""")
    private val shaders = listOf("PixelShader.xnb", "ScreenShader.xnb", "TileShader.xnb")
    const val CONTROL_ART_DIRECTORY = "mobile-controls"
    const val CONTROL_ART_REVISION = "1"

    fun convertedControlArt(terrariaRoot: File): File? {
        val art = File(terrariaRoot, CONTROL_ART_DIRECTORY)
        val revision = File(art, "revision")
        return art.takeIf { revision.isFile && revision.readText() == CONTROL_ART_REVISION }
    }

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

    fun hasTmlTextures(terrariaRoot: File, tmlContent: File): Boolean {
        if (shaders.any { !hasTexture(tmlContent, it) }) return false
        val report = JSONObject(File(terrariaRoot, "conversion-report.json").readText())
        val textures = report.optJSONArray("tml_textures") ?: return true
        return (0 until textures.length()).all { index ->
            val name = textures.getString(index)
            checkPath(name, "Images/")
            hasTexture(tmlContent, name)
        }
    }

    fun hasTexture(content: File, name: String): Boolean =
        File(content, name).let { it.isFile && it.length() > 10 }

    fun checkPath(name: String, prefix: String) {
        require(name.startsWith(prefix) && assetPath.matches(name) &&
            name.split('/').none { it == "." || it == ".." }) { "Invalid asset path: $name" }
    }

    fun matchesProfile(report: JSONObject, fingerprint: String, digest: () -> String): Boolean =
        report.optString("source_apk") == fingerprint &&
            report.optString("texture_cache_schema") == CACHE_SCHEMA &&
            report.optString("texture_profile") == digest()
}
