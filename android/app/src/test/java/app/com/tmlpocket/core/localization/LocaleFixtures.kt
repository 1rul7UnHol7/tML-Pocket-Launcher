package app.com.tmlpocket.core.localization

import java.util.Properties

private val fixtures by lazy {
    Properties().apply {
        requireNotNull(LauncherCatalog::class.java.getResourceAsStream("/i18n/launcher.properties"))
            .reader(Charsets.UTF_8).use { load(it) }
    }
}

internal fun localeFixture(name: String): String = requireNotNull(fixtures.getProperty(name)) { name }
