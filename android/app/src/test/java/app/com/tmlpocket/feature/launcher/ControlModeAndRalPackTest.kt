package app.com.tmlpocket.feature.launcher

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlModeAndRalPackTest {
    @Test
    fun controlModeNormalizationAndPersistenceWork() {
        assertEquals("Mobile", MobileControlsSettings.normalizeControlMode(null))
        assertEquals("Mobile", MobileControlsSettings.normalizeControlMode("unknown"))
        assertEquals("Ral", MobileControlsSettings.normalizeControlMode("ral"))
        assertEquals("Ral", MobileControlsSettings.normalizeControlMode("1"))
        assertEquals("Pc", MobileControlsSettings.normalizeControlMode("PC"))
        assertEquals("Pc", MobileControlsSettings.normalizeControlMode("2"))

        val dir = Files.createTempDirectory("control-mode-settings").toFile()
        try {
            val settings = MobileControlsSettings(dir)
            assertEquals(0, MobileControlsSettings.controlModeIndex(settings.read()))

            val ralSaved = settings.save(
                JSONObject()
                    .put("category", "controls")
                    .put("settings", JSONObject().put("ControlMode", "Ral")),
            )
            assertEquals(1, MobileControlsSettings.controlModeIndex(ralSaved))
            assertEquals("Ral", settings.read().getString("ControlMode"))

            val pcSaved = settings.save(
                JSONObject()
                    .put("category", "controls")
                    .put("settings", JSONObject().put("ControlMode", "Pc")),
            )
            assertEquals(2, MobileControlsSettings.controlModeIndex(pcSaved))
            assertEquals("Pc", settings.read().getString("ControlMode"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun ralLayoutImportAndSettingsReadPreserveRightClickAndPassThrough() {
        val rawLayout = JSONObject()
            .put("version", 2)
            .put("name", "Sample RAL")
            .put(
                "controls",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("type", "button")
                            .put("mode", "KEYBOARD")
                            .put("keycode", "KEYBOARD_LSHIFT")
                            .put("isPassThrough", true)
                            .put("x", 0.1)
                            .put("y", 0.5)
                            .put("width", 0.12)
                            .put("height", 0.1),
                    )
                    .put(
                        JSONObject()
                            .put("type", "button")
                            .put("mode", "KEYBOARD")
                            .put("keycode", "SPECIAL_TOUCHPAD_RIGHT_BUTTON")
                            .put("x", 0.7)
                            .put("y", 0.6)
                            .put("width", 0.12)
                            .put("height", 0.12),
                    )
                    .put(
                        JSONObject()
                            .put("type", "joystick")
                            .put("mode", "MOUSE")
                            .put("x", 0.8)
                            .put("y", 0.65)
                            .put("width", 0.22)
                            .put("height", 0.22),
                    ),
            )

        val pack = RalControlLayout.convert(
            rawLayout,
            ControlLayoutArchive.metadata(JSONObject().put("name", "Sample RAL")),
        ) { null }
        assertEquals(0, pack.metadata.skippedControls)

        val dir = Files.createTempDirectory("ral-settings-read").toFile()
        try {
            val settings = MobileControlsSettings(dir)
            settings.applyPack(pack.profile, "00000000-0000-0000-0000-000000000001")
            val controls = settings.read()
                .getJSONArray("CustomPresets")
                .getJSONObject(0)
                .getJSONArray("Controls")
            assertEquals(3, controls.length())
            val shiftData = controls.getJSONObject(0).getJSONObject("Launcher").getJSONObject("Data")
            assertEquals("KEYBOARD_LSHIFT", shiftData.getString("keycode"))
            assertTrue(shiftData.getBoolean("isPassThrough"))
            val rmbData = controls.getJSONObject(1).getJSONObject("Launcher").getJSONObject("Data")
            assertEquals("SPECIAL_TOUCHPAD_RIGHT_BUTTON", rmbData.getString("keycode"))
            val stickData = controls.getJSONObject(2).getJSONObject("Launcher").getJSONObject("Data")
            assertEquals("MOUSE", stickData.getString("mode"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun bundledRalDefaultZipLoadsCleanly() {
        val asset = listOf(
            File("src/main/assets/control-layouts/ral-default.zip"),
            File("android/app/src/main/assets/control-layouts/ral-default.zip"),
        ).first { it.isFile }
        val (manifest, profile) = ZipFile(asset).use { zip ->
            val m = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
            val p = JSONObject(zip.getInputStream(zip.getEntry("profile.json")).bufferedReader().readText())
            m to p
        }
        assertEquals("tml-pocket-controls", manifest.getString("format"))
        assertEquals(1, manifest.getInt("version"))
        val meta = ControlLayoutArchive.metadata(manifest)
        assertEquals("RAL 布局", meta.name)

        val dir = Files.createTempDirectory("bundled-ral-zip").toFile()
        try {
            val settings = MobileControlsSettings(dir)
            settings.applyPack(profile, "00000000-0000-0000-0000-000000000002")
            val controls = settings.read()
                .getJSONArray("CustomPresets")
                .getJSONObject(0)
                .getJSONArray("Controls")
            assertEquals(14, controls.length())
            val keycodes = (0 until controls.length()).mapNotNull { i ->
                controls.getJSONObject(i).optJSONObject("Launcher")?.optJSONObject("Data")?.optString("keycode")
            }
            assertTrue("KEYBOARD_LSHIFT" in keycodes)
            assertTrue("SPECIAL_TOUCHPAD_RIGHT_BUTTON" in keycodes)
        } finally {
            dir.deleteRecursively()
        }
    }
}
