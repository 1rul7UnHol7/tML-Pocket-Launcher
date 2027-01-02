package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.core.localization.localeFixture
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class StoreWorkshopTest {
    @Test
    fun rankingPreservesUnicodeSpacingMarkupAndInternalNameMatches() {
        fun score(title: String, internal: String = "") =
            scoreWorkshopMatch(title, internal, 0, 0, "  Magic\t Storage  ")

        assertEquals(50.0, score("[b]ＭＡＧＩＣ[/b]  storage"), 0.0)
        assertEquals(50.0, score(localeFixture("workshopName"), "Magic_Storage"), 0.0)
        assertEquals(40.0, score("Magic-Storage Plus"), 0.0)
        assertEquals(30.0, score("Storage for Magic"), 0.0)
        assertEquals(0.0, score("Unrelated"), 0.0)
    }

    @Test
    fun explicitServerOrderAndBlankSearchSkipRanking() {
        val items = listOf(JSONObject().put("title", "Other"), JSONObject().put("title", "Magic"))
        assertSame(items, rankWorkshop(items, "Magic", keepServerSort = true))
        assertSame(items, rankWorkshop(items, " ", keepServerSort = false))
        assertEquals(items.reversed(), rankWorkshop(items, "Magic", keepServerSort = false))
    }
}
