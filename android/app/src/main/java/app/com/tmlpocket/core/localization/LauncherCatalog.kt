package app.com.tmlpocket.core.localization

import org.json.JSONObject

/** The English source is also the fallback. Older events can still carry localized source text. */
internal class LauncherCatalog(root: JSONObject) {
    private val sourceKeys = root.getJSONArray("k")
    private val localized = listOf("zh", "es", "pt", "ru").associateWith { root.getJSONArray(it) }
    private val indices = buildMap {
        for (i in 0 until sourceKeys.length()) {
            put(localized.getValue("zh").getString(i), i)
            put(sourceKeys.getString(i), i)
        }
    }
    private val fields = Regex("""\{\w+\}""")
    private val dynamic = root.getJSONArray("templates")
    private val templates by lazy {
        buildList {
            for (i in 0 until dynamic.length()) {
                val index = dynamic.getInt(i)
                add(MessageTemplate(index, sourceKeys.getString(index)))
                add(MessageTemplate(index, localized.getValue("zh").getString(index)))
            }
        }.sortedByDescending { it.prefix.length }
    }

    private inner class MessageTemplate(val index: Int, key: String) {
        val names = fields.findAll(key).map { it.value }.toList()
        val prefix = key.substringBefore('{')
        val pattern = Regex(fields.split(key).joinToString("(.+?)") { Regex.escape(it) })
    }

    fun translate(language: String, source: String): String {
        val values = localized[language.substringBefore('-')]
        fun text(index: Int) = values?.optString(index)?.takeIf { it.isNotBlank() } ?: sourceKeys.getString(index)
        indices[source]?.let { return text(it) }
        // Interpolate only registered runtime messages. Leave filenames, mod names and logs intact.
        if (source.isBlank() || source.length > 4096) return source
        for (template in templates) {
            if (!source.startsWith(template.prefix)) continue
            val match = template.pattern.matchEntire(source) ?: continue
            return fields.replace(text(template.index)) { match.groupValues[template.names.indexOf(it.value) + 1] }
        }
        return source
    }
}
