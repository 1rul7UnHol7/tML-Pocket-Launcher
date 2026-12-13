package app.com.tmlpocket.feature.launcher

import android.content.res.Resources
import java.io.BufferedInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream

internal class LauncherStrings(private val resources: Resources) {
    private val bundle: Bundle by lazy { loadBundle(resources) }
    private val fields = Regex("\\{\\w+\\}")

    private class Bundle(
        val english: Map<String, String>,
        val russian: Map<String, String>,
        val spanish: Map<String, String>,
        val portuguese: Map<String, String>,
    )

    private class MessageTemplate(val key: String, fields: Regex) {
        val names = fields.findAll(key).map { it.value }.toList()
        val prefix = key.substringBefore('{')
        val pattern = Regex(fields.split(key).joinToString("(.+?)") { Regex.escape(it) })
    }

    private val nativeMessages by lazy {
        val progressMessages = setOf(
            "{source} 请求失败（HTTP {code}），请重试", "正在从 {source} 下载 {release}…",
            "正在下载工坊内容 · {size}", "正在下载 {release} · {size}", "正在读取文件 {current} / {total}…",
            "正在准备字体和音效（{current}/{total}）…", "正在准备音乐（{current}/{total}）…",
            "正在转换音乐（{current}/{total}）…", "正在转换贴图、字体和音效（{current}/{total}）…",
        )
        bundle.english.keys.asSequence().filter { "{detail}" in it || it in progressMessages }
            .map { MessageTemplate(it, fields) }.sortedByDescending { it.prefix.length }.toList()
    }

    fun translate(language: String, source: String): String {
        if (language == "zh") return source
        val b = bundle
        val catalog = when (language) {
            "ru" -> b.russian
            "es" -> b.spanish
            "pt" -> b.portuguese
            else -> b.english
        }
        catalog[source]?.let { return it }
        b.english[source]?.let { return it }
        if (source.any { it in '\u3400'..'\u9fff' }) {
            for (template in nativeMessages) {
                if (!source.startsWith(template.prefix)) continue
                val match = template.pattern.matchEntire(source) ?: continue
                val translated = catalog[template.key] ?: b.english[template.key] ?: continue
                return fields.replace(translated) { match.groupValues[template.names.indexOf(it.value) + 1] }
            }
        }
        return source
    }

    companion object {
        @Volatile private var cached: Bundle? = null

        private fun loadBundle(resources: Resources): Bundle {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val text = XZInputStream(BufferedInputStream(resources.assets.open("launcher-strings.xz")))
                    .bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(text)
                val keys = root.getJSONArray("k")
                val count = keys.length()
                fun buildMap(lang: String): Map<String, String> {
                    val values = root.getJSONArray(lang)
                    val map = HashMap<String, String>(count * 4 / 3 + 1)
                    for (i in 0 until count) {
                        val value = values.optString(i)
                        if (value.isNotEmpty()) map[keys.getString(i)] = value
                    }
                    return map
                }
                return Bundle(
                    english = buildMap("en"),
                    russian = buildMap("ru"),
                    spanish = buildMap("es"),
                    portuguese = buildMap("pt"),
                ).also { cached = it }
            }
        }
    }
}
