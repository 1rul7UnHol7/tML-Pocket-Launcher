package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.feature.mods.ModConfigRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModConfigDraftTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun unrelatedEditPreservesExplicitNullsThroughDiskSaveAndReopen() {
        val draft = parseModConfigDraft(
            """{"Label":null,"Section":null,"Counts":null,"Other":{"Name":null},"Enabled":false}""",
        )
        val copy = JSONObject(draft.toString()).put("Enabled", true)
        val file = "Example_Options.json"
        ModConfigRepository.save(temp.root, file, copy.toString(2))
        val reopened = parseModConfigDraft(ModConfigRepository.read(temp.root, file).getString("content"))
        assertTrue(reopened.getBoolean("Enabled"))
        for (key in listOf("Label", "Section", "Counts")) assertSame(JSONObject.NULL, reopened.get(key))
        assertSame(JSONObject.NULL, reopened.getJSONObject("Other").get("Name"))
        assertFalse(reopened.has("Missing"))
    }

    @Test
    fun rejectedRawTextCanBeRepairedWithoutAnEmptyReplacement() {
        val raw = """{"Label":null} trailing"""
        assertThrows(IllegalArgumentException::class.java) { parseModConfigDraft(raw) }
        assertEquals(JSONObject.NULL, parseModConfigDraft(raw.substringBefore(" trailing")).get("Label"))
    }
}
