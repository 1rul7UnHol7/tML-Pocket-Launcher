package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.file.Files
import org.json.JSONObject

/** Standalone, like GameSaveSlotsRegression. Uses only a temporary instance. */
fun main() {
    val data = Files.createTempDirectory("save-favorites-").toFile()
    try {
        val file = File(data, "favorites.json")
        val store = LegacyFavoriteFile(data)
        val player = mapOf("星.1.plr" to true)
        store.update(SaveKind.PLAYER, player) {}
        check(JSONObject(file.readText()).getJSONObject("Player").getBoolean("星.1.plr"))
        // Migration must preserve the game's existing favorites, including other worlds.
        file.writeText("""{"Player":{"星.1.plr":false},"World":{"星.1.wld":true,"other.wld":true}}""")
        store.update(SaveKind.PLAYER, player) {}
        val migrated = JSONObject(file.readText())
        check(migrated.getJSONObject("Player").getBoolean("星.1.plr"))
        check(migrated.getJSONObject("World").getBoolean("星.1.wld"))
        check(migrated.getJSONObject("World").getBoolean("other.wld"))
        val saved = file.readText()
        check(runCatching { store.update(SaveKind.WORLD, mapOf("new.wld" to true)) { error("changed instance") } }.isFailure)
        check(file.readText() == saved)
        for (bad in listOf("{", "{}trailing", """{"World":{"星.1.wld":null}}""")) {
            file.writeText(bad)
            check(runCatching { store.update(SaveKind.PLAYER, player) {} }.isFailure)
            check(file.readText() == bad)
        }
        println("SaveFavorites regression passed")
    } finally {
        deleteTree(data)
    }
}
