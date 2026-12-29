package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.core.localization.LocalizedInputs
import java.text.Normalizer

/** Match whole names only. Keep add-ons and unknown search terms intact. */
internal object WorkshopModNames {
    private fun key(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .lowercase().filterNot(Char::isWhitespace)

    private val byAlias = buildMap<String, String> {
        LocalizedInputs.rows("workshop-names.tsv").forEach { row ->
            row.drop(1).forEach { alias -> put(key(alias), row.first()) }
        }
    }

    fun search(input: String): String = byAlias[key(input)] ?: input
}
