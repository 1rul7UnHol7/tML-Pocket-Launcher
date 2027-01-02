package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.core.localization.localeFixture
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkshopModNamesTest {
    @Test fun aliasQueriesUseWholeNamesOnly() {
        assertEquals("Calamity Mod", WorkshopModNames.search(localeFixture("calamity")))
        assertEquals("Calamity Mod Music", WorkshopModNames.search(localeFixture("music")))
        assertEquals("Magic Storage", WorkshopModNames.search(localeFixture("magicStorage")))
        assertEquals("Boss Checklist", WorkshopModNames.search(localeFixture("checklist")))
        for (input in listOf(localeFixture("translation"), "Calamity Mod", "12345678", "")) {
            assertEquals(input, WorkshopModNames.search(input))
        }
    }
}
