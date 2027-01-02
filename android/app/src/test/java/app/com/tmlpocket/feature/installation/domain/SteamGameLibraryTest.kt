package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamGameLibraryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val packages get() = File(temporary.root, "game-packages")
    private val state get() = File(packages, "installed-packages.json")
    private val apps get() = File(temporary.root, "steam-online/Steam/steamapps")
    private val tml get() = File(apps, "common/tModLoader")
    private val terraria get() = File(apps, "common/Terraria")
    private val manifest get() = File(apps, "appmanifest_1281930.acf")
    private val installer get() = GamePackageInstaller(packages, PackageZipReader.COMMONS, SteamGameLibrary(temporary.root))

    private fun writeManifest(root: File, app: Int, depot: Int, flags: Int) {
        val size = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        File(apps, "appmanifest_$app.acf").writeText(
            """
            "AppState"
            {
                "appid" "$app"
                "installdir" "${root.name}"
                "StateFlags" "$flags"
                "buildid" "1234"
                "TargetBuildID" "0"
                "SizeOnDisk" "$size"
                "InstalledDepots"
                {
                    "$depot"
                    {
                        "manifest" "1779141483676093144"
                        "size" "$size"
                    }
                }
            }
            """.trimIndent()
        )
    }

    @Before fun installGames() {
        File(tml, "Libraries/Name").mkdirs()
        File(tml, "Libraries/Name/Name.dll").writeText("library")
        File(tml, "Content").mkdirs()
        File(tml, "Content/asset").writeText("texture")
        File(tml, "tModLoader.dll").writeText("assembly")
        File(tml, "FNA.dll").writeText("FNA")
        File(tml, "tModLoader.runtimeconfig.json").writeText(
            """{"runtimeOptions":{"framework":{"name":"Microsoft.NETCore.App","version":"8.0.0"}}}"""
        )
        File(tml, "tModLoader.deps.json").writeText(
            """{"runtimeTarget":{"name":"net8"},"targets":{"net8":{"tModLoader/2026.10.3.1":{},"Name/1":{"runtime":{"Name.dll":{}}}}},"libraries":{}}"""
        )
        File(terraria, "Content/Images").mkdirs()
        File(terraria, "Content/Images/Item_1.xnb").writeText("texture")
        File(terraria, "Terraria.exe").writeText("game")
        writeManifest(tml, 1281930, 1281933, 4)
        writeManifest(terraria, 105600, 105602, 516)
        File(terraria, "installscript.vdf").writeText("extra")
    }

    @Test fun reusesBothDepotsAfterRestartAndAfterRuntimeWritesLogs() {
        installer.discoverSteamGames { false }
        val snapshot = state.readText()
        File(tml, "dotnet-runtime.log").writeText("log")
        File(tml, "tModLoader-Logs/Old").mkdirs()
        File(tml, "tModLoader-Logs/Old/client.log").writeText("log")
        installer.discoverSteamGames { false }
        assertEquals(snapshot, state.readText())
        val game = requireNotNull(installer.installation())
        assertEquals(tml, game.tmlRoot)
        assertEquals(terraria, game.terrariaRoot)
        assertFalse(game.requiresSteamVerification)
        assertNull(game.legacySteamTransaction)
        assertEquals("2026.10.3.1", game.version)
        assertFalse(File(packages, "games").exists())
        assertNull(GamePackageInstaller(packages, PackageZipReader.COMMONS).installation())
    }

    @Test fun launcherReleaseNeedsOnlyTheFinishedTerrariaDownloadAfterSteamExits() {
        val local = File(packages, "games/tmodloader")
        local.parentFile!!.mkdirs()
        Files.move(tml.toPath(), local.toPath())
        assertTrue(manifest.delete())
        File(local, "start-tModLoader.sh").writeText("start")
        state.writeText("""{"TMODLOADER":{"root":"","content":"Content","version":"v2026.10.3.1"}}""")
        SteamTmlInstall(temporary.root).install(packages, null) { false }
        assertTrue(manifest.isFile)
        val download = File(apps, "downloading/105600")
        assertTrue(download.mkdirs())
        installer.discoverSteamGames { false }
        assertFalse(installer.launcherStatus(null, emptyList()).getBoolean("ready"))
        assertNull(installer.installation())

        assertTrue(download.delete())
        installer.discoverSteamGames { false }
        val status = installer.launcherStatus(null, emptyList())
        assertTrue(status.getBoolean("ready"))
        assertEquals("steam", status.getString("terrariaSource"))
        assertEquals("v2026.10.3.1", status.getString("tml"))
        // A client reconciliation of the same version must keep the launcher's selection.
        writeManifest(tml, 1281930, 1281933, 4)
        installer.discoverSteamGames { false }
        assertEquals(1, installer.installedVersions().size)
        assertTrue(manifest.delete())
        val offline = requireNotNull(installer.installation())
        assertEquals(local, offline.tmlRoot)
        assertEquals(terraria, offline.terrariaRoot)
        assertFalse(offline.requiresSteamVerification)
        assertNull(offline.legacySteamTransaction)
        assertTrue(File(terraria, "Terraria.exe").delete())
        assertNull(installer.installation())
    }

    @Test fun rejectsUnfinishedWrongOrAmbiguousManifests() {
        val original = manifest.readText()
        for (invalid in listOf(
            original.replace("1281930", "105600"), original.replace("tModLoader", "../tModLoader"),
            original.replace("1281933", "1111111"), original.replace("InstalledDepots", "StagedDepots"),
            original.replace("\"4\"", "\"1026\""), original.replace("\"0\"", "\"1235\""),
            original.replace("\"4\"", "\"4\"\n\"StateFlags\" \"4\""), original.dropLast(1), "x".repeat(262145)
        )) {
            manifest.writeText(invalid)
            installer.discoverSteamGames { false }
            assertTrue(installer.installedVersions().isEmpty())
        }
        manifest.writeText(original)
        File(apps, "downloading/1281930").mkdirs()
        installer.discoverSteamGames { false }
        assertNull(installer.installation())
    }

    @Test fun rejectsBrokenDependenciesAndRechecksDepotAtLaunch() {
        installer.discoverSteamGames { false }
        val dll = File(tml, "Libraries/Name/Name.dll")
        assertTrue(dll.renameTo(File(dll.parentFile, "Lost.dll")))
        assertNull(installer.installation())
        assertTrue(File(dll.parentFile, "Lost.dll").renameTo(dll))
        assertNotNull(installer.installation())
        File(terraria, "Content/Images/Item_1.xnb").writeText("short")
        assertNull(installer.installation())
    }

    @Test fun cancellationAndBuildChangesKeepVersionIdentityAndOtherRecords() {
        var steps = 0
        assertThrows(CancellationException::class.java) { installer.discoverSteamGames { ++steps >= 4 } }
        assertFalse(state.exists())
        installer.discoverSteamGames { false }
        val id = installer.installedVersions().single().id
        val previous = state.readText()
        manifest.writeText(manifest.readText().replace("1234", "5678"))
        assertNull(installer.installation())
        assertThrows(CancellationException::class.java) { installer.discoverSteamGames { true } }
        assertEquals(previous, state.readText())
        installer.discoverSteamGames { false }
        assertEquals(id, installer.installedVersions().single().id)
        assertNotNull(installer.installation(id))
        assertNotEquals(id, TmlVersionCatalog(JSONObject(state.readText())).installId("2026.10.3.1"))
    }

    @Test fun manualSteamImportCannotInheritPrivateDepotStatus() {
        val manual = File(packages, "games/terraria-steam/Content/Images")
        manual.mkdirs()
        File(manual, "item.xnb").writeText("manual")
        state.writeText("""{"TERRARIA_STEAM":{"root":"","content":"Content","version":"1.4.4","steamAcquisition":"import"}}""")
        installer.discoverSteamGames { false }
        val game = requireNotNull(installer.installation())
        assertTrue(game.requiresSteamVerification)
        assertEquals(manual.parentFile, game.contentRoot)
    }

    @Test fun detachingRecordsLeavesTheSteamFilesIntact() {
        installer.discoverSteamGames { false }
        installer.uninstallVersion(installer.installedVersions().single().id)
        installer.uninstallTerraria(TerrariaSource.STEAM, { false }) { _, _ -> }
        assertTrue(installer.installedVersions().isEmpty())
        assertNull(installer.terrariaSource())
        assertTrue(File(tml, "tModLoader.dll").isFile)
        assertTrue(File(terraria, "Terraria.exe").isFile)
        installer.discoverSteamGames { false }
        assertNotNull(installer.installation())
    }

    @Test fun rejectsLinksInThePrivateLibrary() {
        val link = File(tml, "link").toPath()
        try {
            Files.createSymbolicLink(link, terraria.toPath())
        } catch (failure: java.io.IOException) {
            org.junit.Assume.assumeNoException(failure)
        }
        installer.discoverSteamGames { false }
        assertNull(installer.installation())
    }
}
