package app.com.tmlpocket.feature.launcher

import app.com.tmlpocket.core.localization.localeFixture
import app.com.tmlpocket.feature.launcher.ui.compactPaint
import app.com.tmlpocket.feature.launcher.ui.controlBounds
import app.com.tmlpocket.feature.launcher.ui.ControlBounds
import app.com.tmlpocket.feature.launcher.ui.previewControls
import app.com.tmlpocket.feature.launcher.ui.thumbnailFrame
import app.com.tmlpocket.feature.launcher.ui.controlArtwork
import app.com.tmlpocket.feature.launcher.ui.buttonBinding
import app.com.tmlpocket.feature.launcher.ui.launcherData
import app.com.tmlpocket.feature.launcher.ui.visibleControls
import app.com.tmlpocket.feature.installation.domain.TerrariaSource
import app.com.tmlpocket.feature.installation.platform.GameInstances
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ControlPackStyleTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun launcherAndGameplayUseTheSamePixelBounds() {
        val path = "scripts/checks/ControlLayers/Fixtures/control-bounds.json"
        val fixture = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, path) }.first { it.isFile }
        val cases = JSONArray(fixture.readText())
        for (i in 0 until cases.length()) {
            val row = cases.getJSONObject(i)
            val width = row.getInt("width")
            val aspect = width / 1080f
            val scale = row.getDouble("slider").toFloat() * 1.05f
            val profile = row.getJSONObject("profile")
            val before = profile.toString()
            val keys = visibleControls(profile, aspect, scale, row.getDouble("meterY").toFloat())
            val expected = row.getJSONObject("bounds")
            assertEquals(expected.length(), keys.size)
            for (key in keys) {
                val id = key.getString("Id")
                val rect = expected.getJSONArray(id)
                val b = controlBounds(key, profile, aspect, scale)
                val actual = listOf(b.x * width, b.y * 1080, b.width * width, b.height * 1080)
                for (j in actual.indices)
                    assertEquals("Scenario $i, $id, field $j", rect.getDouble(j), actual[j].toDouble(), .01)
                expected.remove(id)
            }
            assertEquals(before, profile.toString())
        }
    }

    @Test fun stockLayersSurviveTextureAndPresetChanges() {
        val textures = JSONObject("""{"JoystickKnob":"knob","AttackAimUse":"aim","PhoneTealCircle":"plate","Chat":"chat"}""")
        for (source in GameInstances.CONTROL_TEXTURE_SOURCES) {
            textures.put("theme", source)
            val controls = visibleControls(ClassicLayout.PE.pack().profile)
            for (key in listOf("joystick-move", "joystick-aim", "button-PerformanceDisplay", "button-Chat")) {
                val button = controls.single { it.getString("Id") == key }
                val art = controlArtwork(button, textures)
                assertNull(art.source)
                if (source == "compact") {
                    assertNotNull(button.compactPaint(source))
                    assertTrue(art.base.isEmpty() && art.glyph.isEmpty())
                } else {
                    assertEquals(if (key.startsWith("joystick")) "JoystickPad" else "HudToolbar", art.base)
                    assertTrue(art.glyph.isNotBlank())
                }
                assertEquals("user", controlArtwork(button.put("CustomTexture", "user"), textures).source)
            }
        }
    }

    @Test fun stockHotbarIconsShareOneFaceSize() {
        val textures = JSONObject("""{"BackpackIcon":"bag","Settings":"gear"}""")
        for (theme in ClassicLayout.entries) {
            val controls = visibleControls(theme.pack().profile)
            for ((action, icon) in mapOf("Inventory" to "BackpackIcon", "Settings" to "Settings")) {
                val button = controls.single { it.buttonBinding() == action }
                for (source in GameInstances.CONTROL_TEXTURE_SOURCES) {
                    val art = controlArtwork(button, textures.put("theme", source))
                    assertEquals("", art.base)
                    if (source == "compact") {
                        assertNull(art.source)
                        assertNotNull(button.compactPaint(source))
                        assertEquals(1f, art.faceScale, .0001f)
                    } else {
                        assertEquals(textures.getString(icon), art.source)
                        assertEquals(.69f, art.faceScale, .0001f)
                    }
                    val saved = JSONObject(button.toString()).put("TextureName", icon)
                    assertEquals(art, controlArtwork(saved, textures))
                    val custom = controlArtwork(saved.put("CustomTexture", "user"), textures)
                    assertEquals("user", custom.source)
                    assertEquals(1f, custom.faceScale, .0001f)
                }
            }
        }
    }

    @Test fun grappleKeepsItsPadAfterSavingAndChangingThemes() {
        val textures = JSONObject("""{"theme":"pe","PhoneGrapplePad":"pad","GrappleHook":"old","Jump":"jump"}""")
        for (theme in ClassicLayout.entries) {
            val button = visibleControls(theme.pack().profile).single { it.buttonBinding() == "Grapple" }
            val original = controlArtwork(button, textures)
            assertEquals("PhoneGrapplePad", original.pad)
            assertEquals("PhoneGreenCircle", original.base)
            assertEquals("PhoneEmptyGrappleGlyph", original.glyph)
            assertEquals(.65f, original.faceScale, .0001f)
            assertEquals(.39f, original.inset, .0001f)
            val saved = JSONObject(button.toString()).put("Id", "button-Grapple").put("TextureName", "GrappleHook")
            for (source in listOf("drawn", "calamity", "fargo"))
                assertEquals(original, controlArtwork(saved, textures.put("theme", source)))
            assertEquals(original, controlArtwork(saved, textures.put("theme", "pe")))
            assertEquals(original, controlArtwork(JSONObject("""{"Kind":0,"JoystickRole":2,"TextureName":"AttackAimUse"}"""), textures))
            assertEquals("jump", controlArtwork(saved.put("TextureName", "Jump"), textures).source)
            assertEquals("user", controlArtwork(saved.put("TextureName", "GrappleHook").put("CustomTexture", "user"), textures).source)
        }
    }

    @Test fun classicPreviewsCompareTexturesOnOneUneditedLayout() {
        val reference = ClassicLayout.PE.preview().previewControls().map { it.toString() }
        for (theme in ClassicLayout.entries) {
            val preview = theme.preview()
            assertEquals(theme.source, preview.getString("textureSource"))
            assertEquals(reference, preview.previewControls().map { it.toString() })
            preview.put("HideGameControls", true).put("ControlScale", .6)
            assertEquals(reference, theme.preview().previewControls().map { it.toString() })
            val potions = theme.preview().previewControls().single { it.buttonBinding() == "QuickPotions" }
            val art = controlArtwork(potions, JSONObject().put("theme", theme.source).apply {
                if (theme == ClassicLayout.PE) put("QuickPotions", "complete-button")
            })
            if (theme == ClassicLayout.PE) assertEquals("complete-button", art.source)
            else assertEquals("ControlInsets/QuickPotions", art.glyph)
        }
    }

    @Test fun compactPreviewUsesSharedPaintWithoutChangingTheProfile() {
        val preview = ClassicLayout.COMPACT.preview()
        val before = preview.toString()
        val controls = preview.previewControls()
        val textures = JSONObject("""{"theme":"compact","Jump":"full","JoystickKnob":"knob","QuickPotions":"potion"}""")
        assertEquals(18, controls.count { it.compactPaint("compact") != null })
        for (control in controls) {
            val face = control.compactPaint("compact") ?: continue
            assertNull(control.compactPaint("fargo"))
            assertNull(controlArtwork(control, textures).source)
            assertEquals(.53, face.getDouble("borderOpacity"), .001)
            if (face.getString("type") == "joystick") assertEquals(.36, face.getDouble("stickKnobSize"), .001)
            if (control.buttonBinding() == "Jump") assertEquals(0.0, face.getDouble("opacity"), .001)
        }
        val jump = controls.single { it.buttonBinding() == "Jump" }
        assertNull(jump.put("TextureName", "Mount").compactPaint("compact"))
        assertNull(jump.put("TextureName", "Jump").put("CustomTexture", "user").compactPaint("compact"))
        assertEquals("user", controlArtwork(jump, textures).source)
        jump.remove("CustomTexture")
        assertNull(jump.put("Appearance", JSONObject()).compactPaint("compact"))
        assertEquals(before, preview.toString())
    }

    @Test fun oldCompactSelectionMovesOnceAndPreservesPlayerEdits() {
        val settings = MobileControlsSettings(folder.root)
        val profile = JSONObject("""{"ControlLayout":2,"InterfaceLayout":{"Style":"calamity","Regions":{"Hotbar":{}}},
            "CustomPresets":[{"Name":"Edited","Controls":[
            {"Id":"button-Jump","Kind":"Button","Action":"Jump","X":0.72},
            {"Id":"button-Mount","Kind":"Button","Action":"Mount","Appearance":{"Data":{"opacity":0.23}}}]}]}""")
        val controls = profile.getJSONArray("CustomPresets").getJSONObject(0).getJSONArray("Controls")
        controls.getJSONObject(0).put("Appearance", JSONObject().put("Data", CompactArtwork.style("Jump", false)))
        settings.applyPack(profile, "5455188a-9162-3731-801d-a71107b44bf9", "drawn")
        assertTrue(initialize(settings, TerrariaSource.STEAM))
        assertFalse(initialize(settings, TerrariaSource.STEAM))
        val saved = settings.snapshot()
        assertEquals(ClassicLayout.COMPACT.id, saved.getString(MobileControlsSettings.ACTIVE_PACK))
        assertEquals("compact", GameInstances.controlTextureSourceFile(folder.root).readText())
        val layout = saved.getJSONObject("InterfaceLayout")
        assertFalse(layout.has("Style"))
        assertTrue(layout.getJSONObject("Regions").has("Hotbar"))
        val preset = saved.getJSONArray("CustomPresets").getJSONObject(0)
        assertEquals("Edited", preset.getString("Name"))
        val buttons = preset.getJSONArray("Controls")
        assertFalse(buttons.getJSONObject(0).has("Appearance"))
        assertEquals(.72, buttons.getJSONObject(0).getDouble("X"), .001)
        assertEquals(.23, buttons.getJSONObject(1).getJSONObject("Appearance").getJSONObject("Data").getDouble("opacity"), .001)
        assertTrue(File(folder.root, "MobileControls.retired.json").isFile)
    }

    @Test fun legacyPadIgnoresGenericButtonArtAndKeepsCustomTextures() {
        val key = JSONObject("""{"Kind":4,"Action":32,"TextureName":"ItemButtonFrame",
            "Launcher":{"Data":{"type":"touchpad","opacity":0.35,"shape":"RECTANGLE"}}}""")
        val data = key.launcherData!!
        val textures = JSONObject("""{"ItemButtonFrame":"circle","TrackpadGlyph":"pad"}""")
        for (theme in ClassicLayout.entries) {
            val art = controlArtwork(key, textures.put("theme", theme.source))
            assertNull(art.source)
            assertEquals("", art.base)
            assertEquals("TrackpadGlyph", art.glyph)
            assertEquals(.38f, art.inset, .0001f)
            assertEquals(.72f, art.glyphOpacity, .0001f)
        }
        data.put("opacity", 0)
        assertEquals(0f, controlArtwork(key, textures).glyphOpacity, 0f)
        data.put("nativeTexture", "MouseMiddleGlyph")
        assertEquals("MouseMiddleGlyph", controlArtwork(key, textures).glyph)
        assertEquals("user", controlArtwork(key.put("CustomTexture", "user"), textures).source)
        data.put("paintOverTexture", true)
        assertNull(controlArtwork(key, textures).source)
    }

    @Test fun thumbnailScalesBothAxesTogetherAndPreservesRotatedPadBounds() {
        val bounds = ControlBounds(.5f, .5f, 480f / 1920, 240f / 1080)
        val wide = bounds.thumbnailFrame(JSONObject())
        assertEquals(256, wide.pixelsWide)
        assertEquals(128, wide.pixelsHigh)
        val tall = bounds.thumbnailFrame(JSONObject().put("rotation", 90))
        assertEquals(128, tall.pixelsWide)
        assertEquals(256, tall.pixelsHigh)
        assertEquals(240f, tall.spanX, .001f)
        assertEquals(480f, tall.spanY, .001f)
    }

    @Test fun defaultTouchpadAndSwitchHaveSeparateTargetsOnAllThemes() {
        for (theme in ClassicLayout.entries) for (aspect in listOf(2400f / 1080, 16f / 9, 4f / 3)) {
            val profile = theme.pack().profile
            for (scale in listOf(.525f, .777f, 1.05f)) {
                val keys = visibleControls(profile, aspect, scale)
                val pad = keys.single { it.launcherData?.optString("type") == "touchpad" }
                val toggle = keys.single { it.buttonBinding() == "ToggleTouchpad" }
                val art = controlArtwork(pad, JSONObject().put("theme", theme.source))
                assertEquals("TrackpadGlyph", art.glyph)
                assertTrue(art.glyphOpacity in .5f..1f)
                for (key in listOf(pad, toggle)) {
                    assertTrue(key.getBoolean("ShowInInventory"))
                    val b = controlBounds(key, profile, aspect, scale)
                    assertTrue(b.y + b.height / 2 <= .881f)
                    for (other in keys.filter { it !== key }) {
                        val c = controlBounds(other, profile, aspect, scale)
                        assertTrue("$theme $aspect $scale $key overlaps $other",
                            kotlin.math.abs(b.y - c.y) >= (b.height + c.height) / 2 ||
                                kotlin.math.abs(b.x - c.x) >= (b.width + c.width) / 2)
                    }
                }
            }
        }
    }

    @Test fun oldTouchpadKeepsItsLocationAndEditorDeletionsAreRespected() {
        val profile = JSONObject("""{"ControlLayout":2,"ControlScale":2.5,"CustomPresets":[{"Controls":[
            {"Id":"pad","Kind":4,"Action":32,"X":0.48875,"Y":0.48184,"Launcher":{"Data":{"type":"touchpad","width":0.45,"height":0.32}}}
        ]}]}""")
        val preset = profile.getJSONArray("CustomPresets").getJSONObject(0)
        val before = profile.toString()
        val keys = visibleControls(profile)
        assertEquals(.48875, keys.single { it.launcherData?.optString("type") == "touchpad" }.getDouble("X"), .00001)
        assertEquals(1, keys.count { it.buttonBinding() == "ToggleTouchpad" })
        val scaled = visibleControls(profile, 2400f / 1080, 1.05f)
        val resized = controlBounds(scaled.single { it.optString("Id") == "pad" }, profile, 2400f / 1080, 1.05f)
        assertTrue(resized.y - resized.height / 2 > 768f / 1080 && resized.y + resized.height / 2 <= .881f)
        assertEquals(before, profile.toString())
        preset.put("TouchpadLayoutEdited", true)
        assertFalse(visibleControls(profile).any { it.buttonBinding() == "ToggleTouchpad" })
    }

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

    @Test fun customStylesRemainDistinctFromClassicThemes() {
        assertEquals(ClassicLayout.PC, ClassicLayout.entries.first())
        assertEquals(5, ClassicLayout.entries.map { it.id }.distinct().size)
        assertEquals("857e9452-a09c-3329-8978-daaa5a6f9415", ClassicLayout.COMPACT.id)
        assertEquals("Compact layout", ClassicLayout.COMPACT.title)
        assertEquals(GameInstances.CONTROL_TEXTURE_SOURCES, ClassicLayout.entries.map { it.pack().textureSource }.toSet())
        assertEquals("Calamity layout", ClassicLayout.CALAMITY.title)
        assertEquals("calamity", ClassicLayout.CALAMITY.pack().textureSource)
        assertEquals("Fargo layout", ClassicLayout.FARGO.title)
        assertEquals("3add2742-6768-3b23-895d-108a8e7e05d8", ClassicLayout.FARGO.id)
        assertEquals("fargo", ClassicLayout.FARGO.pack().textureSource)
        assertEquals("fargo", ClassicLayout.FARGO.preview().getString("textureSource"))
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
        val id = "b24ce372-6985-3df3-b1b4-d99a8d7cbf68"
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

    @Test fun automaticPreviewsMatchTheGameGridAndMirroredSticks() {
        val profile = ClassicLayout.PE.pack().profile
        val controls = app.com.tmlpocket.feature.launcher.ui.visibleControls(profile, 2400f / 1080, 1.05f)
        fun center(id: String, x: Number, y: Number) {
            val control = controls.single { it.getString("Id") == id }
            assertEquals(x.toDouble(), control.getDouble("X") * 2400, .01)
            assertEquals(y.toDouble(), control.getDouble("Y") * 1080, .01)
        }
        center("button-Inventory", 48, 48)
        center("button-Settings", 48, 432)
        center("button-PerformanceDisplay", 2118.5, 83.5)
        center("button-Chat", 2193.5, 83.5)
        val unit = 96.0 / 41
        center("joystick-move", 151 * unit, 1080 - 89 * unit)
        center("joystick-aim", 2400 - 151 * unit, 1080 - 89 * unit)
        center("button-QuickPotions", 233 * unit, 1080 - 153 * unit)
        val layouts = ClassicLayout.entries.associate { it.filename to it.pack().profile }
        for (aspect in listOf(2400f / 1080, 16f / 9, 4f / 3)) {
            fun geometry(p: JSONObject) = visibleControls(p, aspect, 1.05f)
                .associate { it.getString("Id") to controlBounds(it, p, aspect, 1.05f) }
            val reference = geometry(profile)
            for ((name, candidate) in layouts) {
                for (source in GameInstances.CONTROL_TEXTURE_SOURCES)
                    assertEquals("$name / $source / $aspect", reference, geometry(candidate.put("textureSource", source)))
            }
        }
    }

    @Test fun legacyToolbarReflowsWithoutMovingEditedControls() {
        val profile = JSONObject("""{"ControlLayout":2,"CustomPresets":[{"Controls":[
            {"Id":"button-Chat","Kind":1,"Action":16,"X":0.9039062,"Y":0.048611112,"Size":0.8205958},
            {"Id":"button-MapStyle","Kind":1,"Action":14,"X":0.93880206,"Y":0.048611112,"Size":0.8205958},
            {"Id":"button-Map","Kind":1,"Action":13,"X":0.9736979,"Y":0.048611112,"Size":0.8205958}
        ]}]}""")
        val before = profile.toString()
        val ids = listOf("button-PerformanceDisplay", "button-Chat", "button-MapStyle", "button-Map")
        for (aspect in listOf(2400f / 1080, 16f / 9, 4f / 3)) {
            val pe = ClassicLayout.PE.pack().profile
            for (percent in (50..100) + (100 downTo 50)) {
                val scale = 1.05f * percent / 100
                fun row(p: JSONObject) = visibleControls(p, aspect, scale).filter { it.optString("Id") in ids }
                    .associate { it.optString("Id") to controlBounds(it, p, aspect, scale) }
                val expected = row(pe)
                assertEquals("$aspect at $percent%", expected, row(profile))
                for ((left, right) in ids.zipWithNext()) {
                    val a = expected.getValue(left)
                    val b = expected.getValue(right)
                    assertEquals(a.y, b.y, .00001f)
                    assertEquals(a.x + a.width / 2, b.x - b.width / 2, .00001f)
                }
            }
        }
        assertEquals(before, profile.toString())
        profile.getJSONArray("CustomPresets").getJSONObject(0).getJSONArray("Controls").getJSONObject(0).put("X", .8)
        val aspect = 2400f / 1080
        val edited = visibleControls(profile, aspect)
        fun bounds(id: String) = controlBounds(edited.single { it.optString("Id") == id }, profile, aspect)
        val chat = bounds("button-Chat")
        val performance = bounds("button-PerformanceDisplay")
        assertEquals(.8f, chat.x, .00001f)
        assertEquals(chat.x - chat.width, performance.x, .00001f)
        assertEquals(chat.y, performance.y, .00001f)
    }

    @Test fun freePlacementRetainsUserCoordinatesAndScaleOnEveryTheme() {
        val profile = JSONObject("""{"ControlLayout":2,"ControlScale":2.3,"CustomPresets":[{"Controls":[
            {"Id":"aim","Kind":"Joystick","JoystickRole":"Aim","X":0.7,"Y":0.65,"Size":0.9}
        ]}]}""")
        for (source in GameInstances.CONTROL_TEXTURE_SOURCES) {
            val control = visibleControls(profile.put("textureSource", source)).single { it.optString("Id") == "aim" }
            assertEquals(.7, control.getDouble("X"), .0001)
            assertEquals(.65, control.getDouble("Y"), .0001)
            assertEquals(132 * 2.3 * .9 / 1080, controlBounds(control, profile, 16f / 9).height.toDouble(), .0001)
        }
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
