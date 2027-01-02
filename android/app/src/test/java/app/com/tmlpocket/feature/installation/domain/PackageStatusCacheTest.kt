package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackageStatusCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val installer by lazy { GamePackageInstaller(temp.root, PackageZipReader.COMMONS) }
    private val state get() = File(temp.root, "installed-packages.json")
    private val tml get() = File(temp.root, "games/tmodloader")
    private val steam get() = File(temp.root, "games/terraria-steam")

    private fun status() = installer.launcherStatus(null, emptyList(), useCache = true)
    private fun ready() = status().getBoolean("ready")

    @Before fun packages() {
        File(tml, "Libraries/Name/1").mkdirs()
        File(tml, "Libraries/Name/1/Name.dll").writeText("library")
        File(tml, "Content").mkdirs()
        File(tml, "Content/asset").writeText("texture")
        File(tml, "tModLoader.dll").writeText("assembly")
        File(tml, "FNA.dll").writeText("FNA")
        File(tml, "tModLoader.runtimeconfig.json").writeText(
            """{"runtimeOptions":{"framework":{"name":"Microsoft.NETCore.App","version":"10.0.0"}}}"""
        )
        File(tml, "tModLoader.deps.json").writeText(
            """{"runtimeTarget":{"name":"net10.0"},"targets":{"net10.0":{"Name/1":{"runtime":{"Name.dll":{}}}}},"libraries":{}}"""
        )
        File(steam, "Content/Images").mkdirs()
        File(steam, "Content/Images/A.xnb").writeText("texture")
        state.writeText("""{
            "_terrariaSource":"steam",
            "TMODLOADER":{"root":"","content":"Content","version":"2026.1"},
            "TERRARIA_STEAM":{"root":"","content":"Content","version":"1.4.4"}
        }""")
    }

    @Test fun reuseIsLimitedToTheCurrentGenerationAndReadableInputs() {
        val cache = PackageStatusCache<Int>()
        var validations = 0
        fun read() = cache.get(tml) { it.watch(tml); ++validations }
        cache.begin("first")
        assertEquals(1, read())
        cache.begin("first")
        assertEquals(1, read())
        cache.begin("second")
        assertEquals(2, read())
        fun missing() = cache.get(steam) { it.watch(File(steam, "absent")); ++validations }
        assertEquals(3, missing())
        assertEquals(4, missing())
    }

    @Test fun inPlaceDamageAndRepairsAreVisibleWithoutAnInstallerTransaction() {
        for (file in listOf(File(tml, "Libraries/Name/1/Name.dll"), File(tml, "FNA.dll"),
            File(tml, "Content/asset"), File(steam, "Content/Images/A.xnb"))) {
            assertTrue(ready())
            val bytes = file.readBytes()
            file.writeBytes(byteArrayOf())
            assertFalse(file.name, ready())
            assertNull(installer.installation())
            file.writeBytes(bytes)
            assertTrue(ready())
            assertNotNull(installer.installation())
        }
    }

    @Test fun manifestEditsCannotHideBehindRestoredModificationTimes() {
        fun replace(name: String, from: String, to: String) {
            val file = File(tml, name)
            assertTrue(ready())
            val original = file.readText()
            val time = Files.getLastModifiedTime(file.toPath())
            file.writeText(original.replace(from, to))
            Files.setLastModifiedTime(file.toPath(), time)
            assertFalse(ready())
            file.writeText(original)
            assertTrue(ready())
        }
        replace("tModLoader.runtimeconfig.json", "10.0.0", "05.0.0")
        replace("tModLoader.deps.json", "Name.dll", "Lost.dll")
    }

    @Test fun nestedAdditionInvalidatesAnOtherwiseUnchangedPackage() {
        assertTrue(ready())
        val duplicate = File(tml, "Libraries/Name/1/tModLoader.dll")
        duplicate.writeText("second")
        assertTrue(requireNotNull(duplicate.parentFile).setLastModified(1000000000000L))
        assertFalse(ready())
        assertTrue(duplicate.delete())
        assertTrue(ready())
    }

    @Test fun stateChangesAndReturnedJsonAreIndependentOfReusedLayouts() {
        val first = status()
        first.put("ready", false)
        assertTrue(ready())
        val updated = JSONObject(state.readText())
        val record = updated.getJSONObject("TMODLOADER")
        record.put("version", "2026.2")
        state.writeText(updated.toString())
        assertEquals("2026.2", status().getString("tml"))
        record.put("content", "other")
        state.writeText(updated.toString())
        assertFalse(ready())
    }

    @Test fun launchAlwaysChecksTheFullTreeEvenIfDirectoryTimeIsRestored() {
        assertTrue(ready())
        val duplicate = File(tml, "Libraries/Name/1/tModLoader.dll")
        val parent = requireNotNull(duplicate.parentFile).toPath()
        val original = Files.getLastModifiedTime(parent)
        duplicate.writeText("second")
        Files.setLastModifiedTime(parent, original)
        assertFalse(installer.launcherStatus(null, emptyList()).getBoolean("ready"))
        assertFalse(ready())
        assertNull(installer.installation())
        assertFalse(installer.installedVersions().single().available)
    }
}
