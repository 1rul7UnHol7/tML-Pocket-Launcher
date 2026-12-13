package app.com.tmlpocket.feature.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkshopModNamesTest {
    @Test fun aliasQueriesUseWholeNamesOnly() {
        assertEquals("Calamity Mod", WorkshopModNames.search("灾厄"))
        assertEquals("Calamity Mod Music", WorkshopModNames.search("灾厄音乐"))
        assertEquals("Magic Storage", WorkshopModNames.search("魔存"))
        assertEquals("Boss Checklist", WorkshopModNames.search("ＢＯＳＳ 清单"))
        for (input in listOf("灾厄汉化包", "Calamity Mod", "12345678", "")) {
            assertEquals(input, WorkshopModNames.search(input))
        }
    }
}
