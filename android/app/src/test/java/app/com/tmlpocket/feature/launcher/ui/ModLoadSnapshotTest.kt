package app.com.tmlpocket.feature.launcher.ui

import app.com.tmlpocket.core.localization.localeFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModLoadSnapshotTest {
    @Test
    fun resolveStageAndCountSupportsWarm5StagesAndCold6thShaderStage() {
        assertEquals(0 to 5, ModLoadSnapshot.resolveStageAndCount(0, null))
        assertEquals(4 to 5, ModLoadSnapshot.resolveStageAndCount(4, 5))
        assertEquals(5 to 6, ModLoadSnapshot.resolveStageAndCount(5, null))
        assertEquals(5 to 6, ModLoadSnapshot.resolveStageAndCount(5, 5))
        assertEquals(5 to 6, ModLoadSnapshot.resolveStageAndCount(99, 99))
        assertEquals(0 to 5, ModLoadSnapshot.resolveStageAndCount(-3, 2))
        assertEquals(3 to 6, ModLoadSnapshot.resolveStageAndCount(3, 6))
        assertEquals(6, STAGE_LABELS.size)
        assertEquals("Shaders", STAGE_LABELS[5])
    }

    @Test
    fun launcherMapsGameHeadersWithoutTranslatingModIdentity() {
        val t = mapOf("Finding mods…" to "Finding mods…", "Initializing mods…" to "Initializing mods…",
            "Loading assemblies" to "Loading assemblies", "Canceling…" to "Canceling…", "Finishing {mod}…" to "Finishing {mod}…")
        fun translate(key: String) = t[key] ?: key
        for (label in listOf(localeFixture("findingHeader"), "Finding Mods...", "Поиск модов...", "Buscando mods...", "Encontrando Mods...")) {
            assertEquals("Finding mods…", ModLoadSnapshot(stageLabel = label).localized(::translate).displayTitle())
        }
        val snap = ModLoadSnapshot(stageLabel = "Loading assemblies", modName = localeFixture("modName"), modVersion = "1.0", index = 6, total = 9)
        assertEquals(localeFixture("assemblyDetail"), snap.localized(::translate).readableDetail())
        assertEquals("Initializing mods…", ModLoadSnapshot(stageLabel = localeFixture("initializingHeader")).localized(::translate).displayTitle())
        val cancel = snap.copy(cancelling = true, sub = localeFixture("finishingHeader")).localized(::translate)
        assertEquals("Canceling…", cancel.displayTitle())
        assertEquals(localeFixture("finishingDetail"), cancel.sub)
    }

    @Test
    fun shaderStageFlagAndReadableDetailFormatCleanly() {
        val warm = ModLoadSnapshot(active = true, stage = 4, stageCount = 5, stageLabel = "Adding Recipes", modName = "Calamity Mod")
        assertFalse(warm.isShaderStage)

        val cold = ModLoadSnapshot(
            active = true,
            stage = 5,
            stageCount = 6,
            stageLabel = "Compiling Shaders",
            modId = "CalamityMod",
            modName = "Calamity Mod",
            index = 42,
            total = 186,
            sub = "ExoOverload · 128 PSOs",
        )
        assertTrue(cold.isShaderStage)
        assertEquals("Calamity Mod", cold.displayTitle())
        assertEquals("Compiling Shaders: Calamity Mod (42/186)", cold.readableDetail())
    }
}
