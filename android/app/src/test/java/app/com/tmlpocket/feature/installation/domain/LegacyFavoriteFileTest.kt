package app.com.tmlpocket.feature.installation.domain

import app.com.tmlpocket.core.localization.localeFixture
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Test

class LegacyFavoriteFileTest {
    @Test
    fun preservesOtherFavoritesAndRejectsInvalidUpdates() {
        val data = Files.createTempDirectory("save-favorites-").toFile()
        try {
            val file = File(data, "favorites.json")
            val store = LegacyFavoriteFile(data)
            val player = mapOf(localeFixture("playerFile") to true)
            store.update(SaveKind.PLAYER, player) {}
            check(JSONObject(file.readText()).getJSONObject("Player").getBoolean(localeFixture("playerFile")))
            // Migration must preserve the game's existing favorites, including other worlds.
            file.writeText(localeFixture("favorites"))
            store.update(SaveKind.PLAYER, player) {}
            val migrated = JSONObject(file.readText())
            check(migrated.getJSONObject("Player").getBoolean(localeFixture("playerFile")))
            check(migrated.getJSONObject("World").getBoolean(localeFixture("worldFile")))
            check(migrated.getJSONObject("World").getBoolean("other.wld"))
            val saved = file.readText()
            check(runCatching { store.update(SaveKind.WORLD, mapOf("new.wld" to true)) { error("changed instance") } }.isFailure)
            check(file.readText() == saved)
            for (bad in listOf("{", "{}trailing", localeFixture("invalidFavorites"))) {
                file.writeText(bad)
                check(runCatching { store.update(SaveKind.PLAYER, player) {} }.isFailure)
                check(file.readText() == bad)
            }

        } finally {
            deleteTree(data)
        }
    }
}
