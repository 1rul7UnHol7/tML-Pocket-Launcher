package app.com.tmlpocket.feature.installation.platform

import android.content.Context
import app.com.tmlpocket.R
import app.com.tmlpocket.feature.installation.domain.MobileContent
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

internal object MobileConversionProfile {
    fun profileDigest(context: Context): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (id in listOf(R.raw.pe_texture_layout, R.raw.pe_conversion_inventory)) {
            context.resources.openRawResource(id).use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun isCurrentProfile(context: Context, root: File, fingerprint: String): Boolean {
        val report = JSONObject(File(root, "conversion-report.json").readText())
        return MobileContent.matchesProfile(report, fingerprint) { profileDigest(context) }
    }

    fun needsProfileRefresh(context: Context, root: File, fingerprint: String): Boolean {
        val report = JSONObject(File(root, "conversion-report.json").readText())
        return report.has("texture_cache_schema") && !MobileContent.matchesProfile(report, fingerprint) { profileDigest(context) }
    }
}
