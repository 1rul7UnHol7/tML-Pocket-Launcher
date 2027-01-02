package app.com.tmlpocket.feature.launcher.ui

import java.io.BufferedInputStream
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tukaani.xz.XZInputStream

class RustSettingsOrganizationTest {
    private val validFlags = setOf("", "adv", "gpu", "cpu", "effects", "loading", "reset", "paths")

    @Test
    fun legacySectionAliasesNormalizeToEightCanonicalCategories() {
        assertEquals(8, RustSettingsPacker.SETTINGS_CATEGORIES.size)
        assertEquals(RustSettingsPacker.SECTION_DISPLAY_GPU, RustSettingsPacker.SETTINGS_CATEGORIES[1])
        assertEquals(RustSettingsPacker.SECTION_PATCHES, RustSettingsPacker.SETTINGS_CATEGORIES[2])
        assertEquals(RustSettingsPacker.SECTION_MEMORY_RUNTIME, RustSettingsPacker.SETTINGS_CATEGORIES[3])
        assertEquals(RustSettingsPacker.SECTION_PERFORMANCE, RustSettingsPacker.normalizeSettingSection("Performance and runtime"))
        assertEquals(RustSettingsPacker.SECTION_PERFORMANCE, RustSettingsPacker.normalizeSettingSection("unknown"))
        assertEquals(RustSettingsPacker.SECTION_DISPLAY_GPU, RustSettingsPacker.normalizeSettingSection("Game Rendering"))
        assertEquals(RustSettingsPacker.SECTION_PATCHES, RustSettingsPacker.normalizeSettingSection("Game patches"))
        assertEquals(RustSettingsPacker.SECTION_PATCHES, RustSettingsPacker.normalizeSettingSection("Patches"))
        assertEquals(RustSettingsPacker.SECTION_MEMORY_RUNTIME, RustSettingsPacker.normalizeSettingSection("Memory & Runtime"))
        assertEquals(RustSettingsPacker.SECTION_CONTROLS, RustSettingsPacker.normalizeSettingSection("Touch & Input"))
        assertEquals(RustSettingsPacker.SECTION_STORAGE_ABOUT, RustSettingsPacker.normalizeSettingSection("Storage"))
        assertEquals(RustSettingsPacker.SECTION_STORAGE_ABOUT, RustSettingsPacker.normalizeSettingSection("About"))
    }

    @Test
    fun everySearchHitTargetsCanonicalSectionAndKnownExpandFlag() {
        val sections = RustSettingsPacker.SETTINGS_CATEGORIES.toSet()
        for (hit in RustSettingsPacker.searchHits) {
            assertTrue("Unknown section '${hit.section}' for '${hit.title}'", hit.section in sections)
            assertTrue("Unknown flag '${hit.flag}' for '${hit.title}'", hit.flag in validFlags)
        }
        val byTitle = RustSettingsPacker.searchHits.associateBy { it.title }
        assertEquals(RustSettingsPacker.SECTION_DISPLAY_GPU, byTitle.getValue("Swappy frame pacing").section)
        assertEquals("", byTitle.getValue("Swappy frame pacing").flag)
        assertEquals(RustSettingsPacker.SECTION_DISPLAY_GPU, byTitle.getValue("Adreno GPU high clock (experimental)").section)
        assertEquals("gpu", byTitle.getValue("Adreno GPU high clock (experimental)").flag)
        assertEquals(RustSettingsPacker.SECTION_PATCHES, byTitle.getValue("Game patches").section)
        assertEquals("", byTitle.getValue("Game patches").flag)
        assertEquals(RustSettingsPacker.SECTION_MEMORY_RUNTIME, byTitle.getValue(".NET runtime").section)
        assertEquals("", byTitle.getValue(".NET runtime").flag)
        assertEquals(RustSettingsPacker.SECTION_CONTROLS, byTitle.getValue("Discord Rich Presence").section)
        assertEquals(RustSettingsPacker.SECTION_APPEARANCE, byTitle.getValue("Game loading animation").section)
        assertEquals("loading", byTitle.getValue("Game loading animation").flag)
        assertEquals(RustSettingsPacker.SECTION_STORAGE_ABOUT, byTitle.getValue("Settings preset").section)
        assertEquals("", byTitle.getValue("Settings preset").flag)
        assertEquals(RustSettingsPacker.SECTION_STORAGE_ABOUT, byTitle.getValue("Reset game settings").section)
        assertEquals("reset", byTitle.getValue("Reset game settings").flag)
    }

    @Test
    fun allSortedCategoryAndPanelLabelsExistInLauncherStrings() {
        val sourceRoot = listOf(File("src/main"), File("app/src/main"), File("android/app/src/main"))
            .first { it.resolve("assets/launcher-strings.xz").isFile }
        val catalog = XZInputStream(BufferedInputStream(sourceRoot.resolve("assets/launcher-strings.xz").inputStream()))
            .bufferedReader(Charsets.UTF_8)
            .use { JSONObject(it.readText()) }
        val keys = (0 until catalog.getJSONArray("k").length()).map(catalog.getJSONArray("k")::getString).toSet()
        val required = RustSettingsPacker.SETTINGS_CATEGORIES + listOf(
            "Frame rate (FPS)",
            "Renderer & Drivers",
            "GPU Optimizations & Diagnostics",
            "CPU & Scheduler",
            "Memory & .NET Heap",
            "Device & Developer Tools",
            "Integrations",
            "Font & App Icon",
            "Loading screen customization",
            "Reset Settings",
            "Diagnostics",
        )
        for (label in required) {
            assertTrue("Missing localization key: $label", label in keys)
        }
    }
}
