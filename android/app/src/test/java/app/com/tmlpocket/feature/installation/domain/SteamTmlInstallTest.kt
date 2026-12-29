package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamTmlInstallTest {
    @get:Rule val temp = TemporaryFolder()
    private val packages get() = File(temp.root, "game-packages")
    private val launcher get() = GamePackageInstaller(packages, PackageZipReader.COMMONS, SteamGameLibrary(temp.root))
    private val client get() = File(temp.root, "steam-online/Steam")
    private val apps get() = File(client, "steamapps")
    private val manifest get() = File(apps, "appmanifest_1281930.acf")
    private val steam get() = File(apps, "common/tModLoader")
    private val stage get() = File(temp.root, "steam-online/.tml-install")
    private val local get() = File(packages, "games/tmodloader")
    private val installer get() = SteamTmlInstall(temp.root)

    private fun release(version: String = "2026.10.3.1", tag: String? = "v$version") {
        val archive = temp.newFile()
        ZipOutputStream(archive.outputStream()).use { output ->
            fun entry(name: String, text: String) {
                output.putNextEntry(ZipEntry(name))
                output.write(text.toByteArray())
                output.closeEntry()
            }
            entry("tModLoader.dll", "assembly $version")
            entry("start-tModLoader.sh", "start")
            entry("Libraries/Name/Name.dll", "library")
            entry("FNA.dll", "FNA")
            entry("Content/asset", "texture")
            entry("tModLoader.runtimeconfig.json",
                """{"runtimeOptions":{"framework":{"name":"Microsoft.NETCore.App","version":"8.0.0"}}}""")
            entry("tModLoader.deps.json",
                """{"runtimeTarget":{"name":"net8"},"targets":{"net8":{"tModLoader/$version":{},"Name/1":{"runtime":{"Name.dll":{}}}}},"libraries":{}}""")
        }
        launcher.importPackage(PackageKind.TMODLOADER, archive, tag)
    }

    private fun prepare(id: String? = null) = installer.install(packages, id) { false }

    @Test fun firstClientOpenCopiesTheSelectedReleaseWithoutTouchingTheLauncher() {
        release()
        val selected = launcher.installedVersions().single().id
        release("2026.11.2.1")
        prepare(selected)
        assertFalse(client.exists())
        client.mkdirs()
        File(local, "dotnet-runtime.log").writeText("local log")
        prepare(selected)
        assertEquals("assembly 2026.10.3.1", File(steam, "tModLoader.dll").readText())
        assertFalse(File(steam, "dotnet-runtime.log").exists())
        assertTrue(File(steam, "start-tModLoader.sh").canExecute())
        val acf = manifest.readText()
        assertTrue(acf.contains("\"appid\"\t\t\"1281930\""))
        assertTrue(acf.contains("\"StateFlags\"\t\t\"4\""))
        assertTrue(acf.contains("\"installdir\"\t\t\"tModLoader\""))
        assertFalse(acf.contains("InstalledDepots"))
        assertFalse(File(apps, "appmanifest_105600.acf").exists())
        assertNull(launcher.installation(selected))
        File(steam, "tModLoader.dll").writeText("updated by Steam")
        prepare()
        assertEquals("updated by Steam", File(steam, "tModLoader.dll").readText())
        assertEquals("assembly 2026.10.3.1", File(local, "tModLoader.dll").readText())
        assertEquals(acf, manifest.readText())
    }

    @Test fun onlyKnownLinuxReleasesGetDepotIds() {
        val stable = steamTmlManifest("2026.10.3.1", 173869792)
        assertTrue(stable.contains("27054496") && stable.contains("2162045964406730358"))
        assertTrue(stable.contains("1281933") && stable.contains("1281931"))
        val previous = steamTmlManifest("2026.9.3.1", 173846785)
        assertTrue(previous.contains("26394429") && previous.contains("2721039140046070202"))
        assertTrue(previous.contains("1.4.4-previous-stable"))
        assertFalse(steamTmlManifest("2026.10.3.1", 173846785).contains("InstalledDepots"))
        assertFalse(steamTmlManifest("2026.11.3.1", 173869792).contains("InstalledDepots"))
    }

    @Test fun importsMismatchedTagsAndPendingTransactionsAreNotPublished() {
        client.mkdirs()
        release(tag = null)
        prepare()
        assertFalse(steam.exists())
        release(tag = "v2026.10.3.2")
        prepare()
        assertFalse(steam.exists())
        release()
        val journal = PackagePaths(packages).journalFile.apply { writeText("pending") }
        prepare()
        assertEquals("pending", journal.readText())
        assertFalse(manifest.exists())
        assertFalse(steam.exists())
    }

    @Test fun preservesSteamDownloadsManifestsAndUnmanagedFolders() {
        release()
        val transfer = File(apps, "downloading/1281930")
        transfer.mkdirs()
        prepare()
        assertFalse(steam.exists())
        assertTrue(transfer.delete())
        manifest.writeText("Steam update")
        prepare()
        assertEquals("Steam update", manifest.readText())
        assertFalse(steam.exists())
        assertTrue(manifest.delete())
        steam.mkdirs()
        File(steam, "keep").writeText("untouched")
        prepare()
        assertFalse(manifest.exists())
        assertEquals("untouched", File(steam, "keep").readText())
    }

    @Test fun steamUninstallIsNotUndoneOnNextOpen() {
        release()
        client.mkdirs()
        prepare()
        assertTrue(manifest.delete())
        deleteTree(steam)
        prepare()
        assertFalse(steam.exists() || manifest.exists())
        assertTrue(File(local, "tModLoader.dll").isFile)
    }

    @Test fun refusesLinksInEitherTree() {
        release()
        client.mkdirs()
        val other = temp.newFolder()
        try {
            Files.createSymbolicLink(apps.toPath(), other.toPath())
        } catch (error: java.io.IOException) {
            org.junit.Assume.assumeNoException(error)
        }
        prepare()
        assertTrue(other.list()!!.isEmpty())
        Files.delete(apps.toPath())
        Files.createSymbolicLink(File(local, "external").toPath(), other.toPath())
        assertThrows(java.io.IOException::class.java) { prepare() }
        assertFalse(steam.exists() || manifest.exists())
    }

    @Test fun cancellationBeforePublicationAndInterruptedPublicationCanRetry() {
        release()
        client.mkdirs()
        assertThrows(CancellationException::class.java) {
            installer.install(packages, null) { File(stage, manifest.name).isFile }
        }
        assertFalse(steam.exists() || manifest.exists() || stage.exists())
        prepare()
        val original = manifest.readText()
        assertTrue(stage.mkdir())
        Files.move(manifest.toPath(), File(stage, manifest.name).toPath())
        prepare()
        assertEquals(original, manifest.readText())
        assertFalse(stage.exists())
    }

    @Test fun changedLauncherGenerationDoesNotPublishMixedFiles() {
        release()
        client.mkdirs()
        val state = PackagePaths(packages).stateFile
        installer.install(packages, null) {
            if (File(stage, manifest.name).isFile) {
                state.writeText(JSONObject(state.readText()).put("_transaction", "updated").toString())
            }
            false
        }
        assertFalse(steam.exists() || manifest.exists() || stage.exists())
    }

    @Test fun realDefaultDownloadCanBeDiscoveredIndependentlyBySteamLayoutValidation() {
        val zip = System.getenv("TML_DEFAULT_RELEASE_ZIP")
        org.junit.Assume.assumeTrue(!zip.isNullOrBlank())
        launcher.importPackage(PackageKind.TMODLOADER, File(requireNotNull(zip)), "v2026.09.3.1")
        client.mkdirs()
        prepare()
        assertTrue(manifest.readText().contains("2721039140046070202"))
        launcher.discoverSteamGames { false }
        assertEquals(1, launcher.installedVersions().size)
        val separate = GamePackageInstaller(temp.newFolder(), PackageZipReader.COMMONS, SteamGameLibrary(temp.root))
        separate.discoverSteamGames { false }
        assertEquals(steam, separate.compilerRoot(null))
    }
}
