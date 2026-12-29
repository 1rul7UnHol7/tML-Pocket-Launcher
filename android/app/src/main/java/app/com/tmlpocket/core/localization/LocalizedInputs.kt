package app.com.tmlpocket.core.localization

import java.util.Properties

/** Input from older saves, the compiler and third-party services keeps its original language. */
internal object LocalizedInputs {
    private fun reader(name: String) =
        requireNotNull(javaClass.getResourceAsStream("/i18n/$name")).bufferedReader(Charsets.UTF_8)

    private val labels by lazy { Properties().apply { reader("legacy.properties").use { load(it) } } }

    val compilerError: String get() = labels.getProperty("compilerError")
    val compilerWarning: String get() = labels.getProperty("compilerWarning")
    val chineseName: String get() = labels.getProperty("chineseName")
    val compactLayoutName: String get() = labels.getProperty("compactLayoutName")
    val compactLayoutAuthor: String get() = labels.getProperty("compactLayoutAuthor")
    val gogLabels by lazy { reader("gog-labels.json").use { it.readText() } }

    fun lines(name: String): List<String> = reader(name).use { it.readLines() }
    fun rows(name: String): List<List<String>> = lines(name).map { it.split('\t') }
}
