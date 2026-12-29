package app.com.tmlpocket.core.localization

import android.content.res.Resources
import java.io.BufferedInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream

internal class LauncherStrings(resources: Resources) {
    private val catalog by lazy { loadCatalog(resources) }

    fun translate(language: String, source: String): String = catalog.translate(language, source)

    companion object {
        @Volatile private var cached: LauncherCatalog? = null

        private fun loadCatalog(resources: Resources): LauncherCatalog {
            cached?.let { return it }
            return synchronized(this) {
                cached ?: XZInputStream(BufferedInputStream(resources.assets.open("launcher-strings.xz")))
                    .bufferedReader(Charsets.UTF_8).use { LauncherCatalog(JSONObject(it.readText())) }
                    .also { cached = it }
            }
        }
    }
}
