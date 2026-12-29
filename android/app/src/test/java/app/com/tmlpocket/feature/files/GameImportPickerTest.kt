package app.com.tmlpocket.feature.files

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameImportPickerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun rejectsSteamZipRoutesAndKeepsGogAndTmlSelectionsSeparate() {
        val picker = FileBrowserRepository(listOf(BrowserRoot("storage", "Internal", temp.root, true)))
        val zip = temp.newFile("game.zip")
        val gog = temp.newFile("installer.sh")
        fun select(kind: String, name: String) = picker.selection(kind, JSONArray().put(
            JSONObject().put("root", "storage").put("path", name)))

        for (kind in listOf("terraria", "terraria-steam")) {
            assertThrows(IllegalStateException::class.java) { select(kind, zip.name) }
            assertThrows(IllegalStateException::class.java) {
                picker.list(JSONObject().put("root", "storage").put("kind", kind))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { select("terraria-gog", zip.name) }
        assertEquals(gog.canonicalFile, select("terraria-gog", gog.name).single())
        assertEquals(zip.canonicalFile, select("tml", zip.name).single())
    }
}
