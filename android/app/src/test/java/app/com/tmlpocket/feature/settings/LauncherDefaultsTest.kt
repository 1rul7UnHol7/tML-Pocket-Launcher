package app.com.tmlpocket.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherDefaultsTest {
    @Test fun newAndLegacyProfilesUseDarkTerraria() {
        for (value in listOf(null, "", "tml", "obsolete")) {
            assertEquals("tml", resolveLauncherThemeStyle(value))
            assertEquals("dark", resolveLauncherThemeMode(value))
        }
    }

    @Test fun explicitAppearanceIsPreserved() {
        for (style in listOf("default", "liquid", "tml")) assertEquals(style, resolveLauncherThemeStyle(style))
        for (mode in listOf("system", "light", "dark")) assertEquals(mode, resolveLauncherThemeMode(mode))
    }
}
