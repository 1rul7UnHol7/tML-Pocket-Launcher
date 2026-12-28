package app.com.tmlpocket.feature.launcher

import app.com.tmlpocket.core.localization.localeFixture
import app.com.tmlpocket.feature.installation.domain.TerrariaSource
import app.com.tmlpocket.feature.installation.platform.GameInstances
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ControlPackStyleTest {
    @get:Rule val folder = TemporaryFolder()

    private fun ZipFile.json(name: String) =
        getInputStream(getEntry(name)).bufferedReader().use { JSONObject(it.readText()) }

    @Test fun retiredInputSettingsAndBindingsCannotBeReactivatedByOldProfiles() {
        val settings = MobileControlsSettings(folder.root)
        val file = File(folder.root, "MobileControls.json")
        file.writeText("""{"EnableTouchInput":false,"ShowMouseCursor":true,"EnableMouseFallback":true,
            "EnablePinchZoom":false,"EditedSimple":{"Controls":[{"Kind":1,"Action":36},
            {"Kind":2,"RadialActions":["TogglePointerMode",37]}]}}""")
        val controls = settings.read().getJSONObject("EditedSimple").getJSONArray("Controls")
        assertEquals(22, controls.getJSONObject(0).getInt("Action"))
        assertEquals("[22,37]", controls.getJSONObject(1).getJSONArray("RadialActions").toString())
        settings.applyPack(JSONObject(), "classic")
        val saved = JSONObject(file.readText())
        for (key in listOf("EnableTouchInput", "EnableMouseFallback", "ShowMouseCursor")) assertFalse(saved.has(key))
        assertFalse(saved.getBoolean("EnablePinchZoom"))
    }

    @Test fun customStylesRemainDistinctFromTheThreeClassicThemes() {
        val packs = File("src/main/assets/control-layouts").let { if (it.isDirectory) it else File("app", it.path) }
        assertFalse(File(packs, "svg-dual-stick.zip").exists())
        assertEquals(ClassicLayout.PC, ClassicLayout.entries.first())
        for ((file, source) in mapOf("calamity-mobile.zip" to "drawn",
                "player-mobile.zip" to "drawn")) {
            ZipFile(File(packs, file)).use { zip ->
                val pack = ControlLayoutArchive.Pack(ControlLayoutArchive.metadata(zip.json("manifest.json")), zip.json("profile.json"))
                assertEquals(file, source, pack.textureSource)
            }
        }
        assertEquals(3, ClassicLayout.entries.map { it.id }.distinct().size)
        assertEquals(GameInstances.CONTROL_TEXTURE_SOURCES, ClassicLayout.entries.map { it.pack().textureSource }.toSet())
        assertEquals("Calamity layout", ClassicLayout.CALAMITY.title)
        assertEquals("calamity", ClassicLayout.CALAMITY.pack().textureSource)
        for (theme in ClassicLayout.entries) {
            val archive = folder.newFile(theme.filename)
            ControlLayoutArchive.write(archive, theme.pack())
            ZipFile(archive).use { zip ->
                assertEquals(theme.source, ControlLayoutArchive.metadata(zip.json("manifest.json")).textureSource)
                assertEquals(1, zip.json("profile.json").getInt("ControlLayout"))
                assertFalse(zip.json("profile.json").has("InterfaceLayout"))
            }
        }
        assertFalse(GameInstances.controlTextureSourceFile(folder.root).exists())
    }

    @Test fun presetStyleAndValidatedManualOverridesSurviveExport() {
        val profile = JSONObject("""{"ControlLayout":"Custom","ActiveCustomPresetIndex":1,
            "InterfaceLayouts":{"Custom2":{"Style":"calamity"}}}""")
        val metadata = JSONObject().put("name", "Custom").put("textureSource", "unknown")
        val pack = ControlLayoutArchive.Pack(ControlLayoutArchive.metadata(metadata), profile)
        assertEquals("drawn", pack.textureSource)
        val custom = pack.copy(metadata = pack.metadata.copy(textureSource = "pe"))
        assertEquals("pe", custom.textureSource)
        val archive = folder.newFile("export.zip")
        ControlLayoutArchive.write(archive, custom)
        ZipFile(archive).use { assertEquals("pe", ControlLayoutArchive.metadata(it.json("manifest.json")).textureSource) }
    }

    @Test fun applyingSwitchesLayoutAndArtWhileMigrationKeepsTheOverride() {
        val settings = MobileControlsSettings(folder.root)
        val source = GameInstances.controlTextureSourceFile(folder.root)
        File(folder.root, "MobileControls.json").writeText("""{"JoystickDeadzone":0.2}""")
        val profile = JSONObject("""{"InterfaceLayout":{"Style":"player"}}""")
        source.writeText("calamity")
        settings.applyPack(profile, "player", "drawn")
        assertEquals("drawn", source.readText())
        val live = settings.snapshot()
        assertEquals("player", live.getString(MobileControlsSettings.ACTIVE_PACK))
        assertEquals("player", live.activeInterfaceLayout()?.getString("Style"))
        assertEquals(.2, live.getDouble("JoystickDeadzone"), .0001)
        source.writeText("pe")
        settings.applyPack(profile, "player")
        assertEquals("pe", source.readText())
    }

    @Test fun hudOverridesStayWithTheInstanceAcrossPackSwitches() {
        val settings = MobileControlsSettings(folder.root)
        val overrides = JSONObject("""{"HotbarStyle":2}""")
        File(folder.root, "MobileControls.json").writeText(overrides.toString())
        val playerPack = JSONObject("""{"InterfaceLayout":{"Style":"player"},"HotbarOrientation":1,"HotbarStyle":1}""")
        settings.applyPack(playerPack, "player", "drawn")
        fun checkOverrides() {
            val current = settings.snapshot()
            val exported = MobileControlsSettings.layoutOf(current)
            for (key in overrides.keys()) {
                assertEquals(overrides.getInt(key), current.getInt(key))
                assertFalse(exported.has(key))
            }
        }
        checkOverrides()
        assertEquals(1, MobileControlsSettings.layoutOf(settings.snapshot()).getInt("HotbarOrientation"))
        for (theme in ClassicLayout.entries) {
            settings.applyPack(theme.pack().profile, theme.id, theme.source)
            checkOverrides()
            assertFalse(settings.snapshot().has("HotbarOrientation"))
        }
    }

    @Test fun retiredPackRestoresTheInstancesPcDraftOnceAndKeepsAnOfflineBackup() {
        val id = ClassicLayout.retiredIds.single { it != ClassicLayout.retiredDefaultId }
        for (hasDraft in listOf(false, true)) {
            val settings = MobileControlsSettings(folder.newFolder("retired-$hasDraft"))
            val prior = JSONObject("""{"ControlLayout":2,"HotbarOrientation":1,"InterfaceLayout":{"Regions":{}},
                "CustomPresets":[{"Name":"Edited"}],"JoystickDeadzone":0.25}""")
            prior.put(MobileControlsSettings.ACTIVE_PACK, id)
            File(settings.userData, "MobileControls.json").writeText(prior.toString())
            val source = GameInstances.controlTextureSourceFile(settings.userData)
            source.writeText("pe")
            assertTrue(ClassicLayout.initializeDefault(settings, settings.snapshot(), TerrariaSource.GOG, "pe") {
                if (hasDraft) JSONObject("""{"ControlLayout":0,"ControlScale":1.73}""") else null
            })
            val current = settings.snapshot()
            assertEquals(ClassicLayout.PC.id, current.getString(MobileControlsSettings.ACTIVE_PACK))
            assertEquals(if (hasDraft) 0 else 1, current.getInt("ControlLayout"))
            if (hasDraft) assertEquals(1.73, current.getDouble("ControlScale"), .001)
            assertEquals("drawn", source.readText())
            assertFalse(current.has("CustomPresets") || current.has("InterfaceLayout") || current.has("HotbarOrientation"))
            assertEquals(.25, current.getDouble("JoystickDeadzone"), .001)
            assertFalse(initialize(settings, TerrariaSource.GOG))
            val backup = JSONObject(File(settings.userData, "MobileControls.retired.json").readText())
            assertEquals("Edited", backup.getJSONArray("CustomPresets").getJSONObject(0).getString("Name"))
        }
    }

    @Test fun directionAndPreviewRespectOnlySupportedOverrides() {
        val profile = JSONObject("""{"ControlLayout":1,"HotbarOrientation":1}""")
        for ((style, row) in listOf(1 to false, 2 to true, "Vertical" to false, "Horizontal" to true, 0 to true)) {
            profile.put("HotbarStyle", style)
            assertEquals(row, profile.horizontalHotbar)
            val controls = app.com.tmlpocket.feature.launcher.ui.visibleControls(profile)
            val gear = controls.single { it.optString("Id") == "button-Settings" }
            assertEquals(row, gear.getDouble("Y") < .25)
        }
        profile.put("HotbarOrientation", 0).put("HotbarStyle", 3)
        assertFalse(profile.horizontalHotbar)
    }

    @Test fun layoutAndRuntimeDefaultsFollowTheSelectedEdition() {
        for (edition in TerrariaSource.entries) {
            val instances = GameInstances(folder.newFolder(edition.id))
            val settings = MobileControlsSettings(instances.userData())
            val expected = if (edition == TerrariaSource.ANDROID) ClassicLayout.PE else ClassicLayout.PC
            assertFalse(initialize(settings, null))
            assertNull(instances.savedControlTextureSource())
            assertEquals(expected.source, GameInstances(folder.newFolder("runtime-" + edition.id)).initializeControlTextureSource(edition))
            assertTrue(initialize(settings, edition))
            assertEquals(expected.id, settings.snapshot().getString(MobileControlsSettings.ACTIVE_PACK))
            assertEquals(expected.source, instances.initializeControlTextureSource(edition))
            assertFalse(initialize(settings, edition))
        }
    }

    @Test fun savedTextureWithoutAPackKeepsItsExplicitChoice() {
        val instances = GameInstances(folder.root)
        val settings = MobileControlsSettings(instances.userData())
        instances.savePreferences(JSONObject().put("controlTextureSource", "calamity"))
        assertEquals("calamity", instances.savedControlTextureSource())
        assertTrue(ClassicLayout.initializeDefault(settings, settings.snapshot(), TerrariaSource.ANDROID,
            instances.savedControlTextureSource()))
        assertEquals(ClassicLayout.CALAMITY.id, settings.snapshot().getString(MobileControlsSettings.ACTIVE_PACK))
        assertEquals("calamity", instances.initializeControlTextureSource(TerrariaSource.GOG))
        assertFalse(initialize(settings, TerrariaSource.STEAM))
    }

    @Test fun switchingEditionPreservesBindingsAndStopsFollowingAfterExplicitSelection() {
        val settings = MobileControlsSettings(folder.root)
        val source = GameInstances.controlTextureSourceFile(folder.root)
        assertTrue(initialize(settings, TerrariaSource.ANDROID))
        settings.save(JSONObject("""{"category":"controls","settings":{"ControlScale":1.73,"LeftStickOffsetX":44}}"""))
        for (edition in listOf(TerrariaSource.STEAM, TerrariaSource.ANDROID, TerrariaSource.GOG)) {
            assertTrue(initialize(settings, edition))
            val current = settings.snapshot()
            val expected = if (edition == TerrariaSource.ANDROID) ClassicLayout.PE else ClassicLayout.PC
            assertEquals(expected.id, current.getString(MobileControlsSettings.ACTIVE_PACK))
            assertEquals(expected.source, source.readText())
            assertEquals(1.73, current.getDouble("ControlScale"), .001)
            assertEquals(44, current.getInt("LeftStickOffsetX"))
            assertFalse(MobileControlsSettings.layoutOf(current).has(MobileControlsSettings.AUTOMATIC_LAYOUT))
        }
        for (choice in ClassicLayout.entries) {
            settings.applyPack(settings.snapshot(), choice.id, choice.source)
            for (edition in TerrariaSource.entries) assertFalse(initialize(settings, edition))
            assertEquals(choice.source, source.readText())
            assertEquals(choice.id, settings.snapshot().getString(MobileControlsSettings.ACTIVE_PACK))
        }
        settings.applyPack(JSONObject(), "custom", "drawn")
        assertFalse(initialize(settings, TerrariaSource.ANDROID))
        assertEquals("custom", settings.snapshot().getString(MobileControlsSettings.ACTIVE_PACK))
    }

    @Test fun oldPcSeedMigratesWithoutChangingAnEditedLayoutOrAnInGameChoice() {
        val settings = MobileControlsSettings(folder.root)
        val source = GameInstances.controlTextureSourceFile(folder.root)
        val profile = ClassicLayout.PC.pack().profile.put(MobileControlsSettings.ACTIVE_PACK, ClassicLayout.PC.id)
            .put("IncludeRightClickInAimCycle", true)
        val file = File(folder.root, "MobileControls.json")
        file.writeText(profile.toString())
        source.writeText("drawn")
        assertFalse(ClassicLayout.initializeDefault(settings, settings.snapshot(), TerrariaSource.ANDROID, "drawn",
            hasLayoutHistory = { true }))
        file.writeText(profile.put("EditedAdvanced", JSONObject()).toString())
        assertFalse(initialize(settings, TerrariaSource.ANDROID))
        profile.remove("EditedAdvanced")
        file.writeText(profile.toString())
        assertTrue(initialize(settings, TerrariaSource.ANDROID))
        assertEquals("pe", source.readText())
        assertTrue(settings.snapshot().getBoolean("IncludeRightClickInAimCycle"))
        source.writeText("drawn")
        assertTrue(initialize(settings, TerrariaSource.ANDROID))
        assertEquals(ClassicLayout.PC.id, settings.snapshot().getString(MobileControlsSettings.ACTIVE_PACK))
        assertFalse(initialize(settings, TerrariaSource.ANDROID))
        assertEquals("drawn", source.readText())
    }

    private fun initialize(settings: MobileControlsSettings, edition: TerrariaSource?): Boolean {
        val source = GameInstances.controlTextureSourceFile(settings.userData)
        return ClassicLayout.initializeDefault(settings, settings.snapshot(), edition, source.takeIf { it.isFile }?.readText())
    }

    @Test fun legacyDefaultMigratesOnceWithoutReplacingBindingsOrUserNames() {
        for (name in listOf(localeFixture("defaultName"), localeFixture("customName"))) {
            val settings = MobileControlsSettings(folder.newFolder(name))
            val live = JSONObject("""{"ControlLayout":2,"ControlScale":2.32,"CustomPresets":[
                {"Name":"$name","Controls":[{"Id":"button-Jump","X":0.71}]}]}""")
            settings.applyPack(live, "8b8f1128-28f4-3589-bcc0-03eb263eb309", "calamity")
            assertTrue(initialize(settings, TerrariaSource.STEAM))
            val migrated = settings.snapshot()
            assertEquals(ClassicLayout.PC.id, migrated.getString(MobileControlsSettings.ACTIVE_PACK))
            assertEquals("drawn", GameInstances.controlTextureSourceFile(settings.userData).readText())
            assertEquals(2.32, migrated.getDouble("ControlScale"), 0.0001)
            val preset = migrated.getJSONArray("CustomPresets").getJSONObject(0)
            assertEquals(if (name == localeFixture("defaultName")) "PC layout" else name, preset.getString("Name"))
            assertEquals(.71, preset.getJSONArray("Controls").getJSONObject(0).getDouble("X"), 0.0001)
            assertFalse(initialize(settings, TerrariaSource.STEAM))
        }
    }

    @Test fun aFailedProfileWriteRollsBackTheTextureChange() {
        val settings = MobileControlsSettings(folder.root)
        val source = GameInstances.controlTextureSourceFile(folder.root)
        source.writeText("pe")
        folder.newFolder("MobileControls.json")
        assertTrue(runCatching { settings.applyPack(JSONObject(), "next", "drawn") }.isFailure)
        assertEquals("pe", source.readText())
    }
}
