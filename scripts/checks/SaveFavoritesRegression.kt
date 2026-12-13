package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.file.Files
import org.json.JSONObject

/** Standalone, like GameSaveSlotsRegression. Uses only a temporary instance. */
fun main() {
    val data = Files.createTempDirectory("save-favorites-").toFile()
    try {
        val file = File(data, "favorites.json")
        val store = SaveFavorites(data)
        fun entry(kind: SaveKind) = SaveEntry(kind, File(data, "${kind.folder}/星.1.${kind.primary}"), 0, 0, null)
        val p = entry(SaveKind.PLAYER)
        val w = entry(SaveKind.WORLD)
        fun protected(entry: SaveEntry) {
            val error = runCatching { store.checkDeletable(listOf(entry)) }.exceptionOrNull()
            check(error?.message == "请先取消收藏再删除")
        }
        check(store.list(p.kind).isEmpty())
        store.update(p.kind, mapOf(p.fileName to true)) {}
        check(JSONObject(file.readText()).getJSONObject("Player").getBoolean("星.1.plr"))
        protected(p)
        store.checkDeletable(listOf(w))
        // An intervening game save changes the character and adds two world entries.
        file.writeText("""{"Player":{"星.1.plr":false},"World":{"星.1.wld":true,"other.wld":true}}""")
        check(store.list(p.kind).isEmpty())
        check(store.list(w.kind) == setOf(w.fileName, "other.wld"))
        store.checkDeletable(listOf(p))
        protected(w)
        store.update(p.kind, mapOf(p.fileName to true)) {}
        protected(w)
        protected(p)
        store.update(w.kind, mapOf(w.fileName to false)) {}
        store.checkDeletable(listOf(w))
        check(store.list(w.kind) == setOf("other.wld"))
        check(!JSONObject(file.readText()).getJSONObject("World").getBoolean(w.fileName))
        val saved = file.readText()
        check(runCatching { store.update(p.kind, mapOf(p.fileName to false)) { error("changed instance") } }.isFailure)
        check(file.readText() == saved)
        check(SaveFavorites(File(data, "second")).list(p.kind).isEmpty())
        for (bad in listOf("{", "{}trailing", """{"World":{"星.1.wld":null}}""")) {
            file.writeText(bad)
            check(runCatching { store.update(p.kind, mapOf(p.fileName to false)) {} }.isFailure)
            check(runCatching { store.checkDeletable(listOf(w)) }.isFailure)
            check(file.readText() == bad)
        }
        println("SaveFavorites regression passed")
    } finally {
        deleteTree(data)
    }
}
