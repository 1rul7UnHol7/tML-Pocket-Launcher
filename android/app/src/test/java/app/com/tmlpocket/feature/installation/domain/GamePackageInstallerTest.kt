package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
internal class GamePackageInstallerTest(private val reader: PackageZipReader) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun readers() = PackageZipReader.entries.toList()
    }

    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root
    private val installer get() = GamePackageInstaller(root, reader)
    private val journal get() = File(root, ".package-install-transaction.json")
    private val games get() = File(root, "games")
    private val installedImage get() = File(games, "terraria-gog/Content/Images/Player.xnb")

    private fun zip(vararg entries: Pair<String, String>): File {
        val file = temporary.newFile()
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, value) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(value.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    private fun desktop(value: String) = zip(
        "Content/Images/Player.xnb" to value,
        "launcher-package.json" to """{"format":1,"appId":105600,"version":"1.4.4.9"}""",
    )

    @Test fun steamAndLegacyArchiveTypesCannotReplaceAnInstallation() {
        installer.importPackage(PackageKind.TERRARIA_GOG, desktop("original"))
        val archive = desktop("replacement")
        for (kind in listOf(PackageKind.TERRARIA, PackageKind.TERRARIA_STEAM, PackageKind.MOBILE_TERRARIA)) {
            assertThrows(IllegalArgumentException::class.java) { installer.importPackage(kind, archive) }
        }
        assertEquals(TerrariaSource.GOG, installer.terrariaSource())
        assertEquals("original", installedImage.readText())
        assertEquals(listOf("terraria-gog"), games.list()!!.toList())
        assertFalse(journal.exists())
    }

    @Test fun gogInstallationLeavesUnmarkedLegacySteamFilesAlone() {
        val legacy = File(games, "terraria/Content/Images/Player.xnb")
        legacy.parentFile!!.mkdirs()
        legacy.writeText("legacy")
        File(root, "installed-packages.json").writeText(
            """{"TERRARIA":{"root":"","content":"Content","version":"1.4.4"}}"""
        )
        installer.importPackage(PackageKind.TERRARIA_GOG, desktop("gog"))
        assertEquals("legacy", legacy.readText())
        assertEquals("gog", installedImage.readText())
        assertEquals(TerrariaSource.GOG, installer.terrariaSource())
        installer.selectTerraria(TerrariaSource.STEAM)
        assertEquals(TerrariaSource.STEAM, installer.terrariaSource())
    }

    @Test fun rejectsUnsafeAndConflictingPathsWithoutReplacingExistingData() {
        installer.importPackage(PackageKind.TERRARIA_GOG, desktop("original"))
        for (path in listOf("../outside", "/absolute", "C:/escape", "Content/Images/PLAYER.xnb")) {
            val archive = zip("Content/Images/Player.xnb" to "replacement", path to "invalid")
            assertThrows(IOException::class.java) { installer.importPackage(PackageKind.TERRARIA_GOG, archive) }
            assertEquals("original", installedImage.readText())
            assertFalse(File(games, "outside").exists())
            assertFalse(journal.exists())
        }
    }

    @Test fun damagedArchiveLeavesNoStagingDirectory() {
        val archive = temporary.newFile().apply { writeText("this is not a complete zip archive") }
        assertThrows(IOException::class.java) { installer.importPackage(PackageKind.TERRARIA_GOG, archive) }
        assertTrue(games.listFiles()!!.isEmpty())
        assertFalse(journal.exists())
    }

    @Test fun cancellationAfterBackupRestoresFilesAndManifest() {
        installer.importPackage(PackageKind.TERRARIA_GOG, desktop("original"))
        assertThrows(CancellationException::class.java) {
            installer.importPackage(PackageKind.TERRARIA_GOG, desktop("next"), cancelled = {
                journal.exists() && !installedImage.exists()
            })
        }
        assertEquals("original", installedImage.readText())
        assertEquals("1.4.4.9", installer.packageStatus(PackageKind.TERRARIA_GOG))
        assertFalse(journal.exists())
        assertEquals(listOf("terraria-gog"), games.list()!!.toList())
    }

    private class SimulatedProcessExit : Error()

    @Test fun restartRollsBackUncommittedReplacementAndKeepsUserData() {
        val save = File(root, "userdata/Worlds/a.wld").apply { parentFile!!.mkdirs(); writeText("saved") }
        installer.importPackage(PackageKind.TERRARIA_GOG, desktop("original"))
        assertThrows(SimulatedProcessExit::class.java) {
            installer.importPackage(PackageKind.TERRARIA_GOG, desktop("next"), cancelled = {
                if (journal.exists() && installedImage.isFile && installedImage.readText() == "next") {
                    throw SimulatedProcessExit()
                }
                false
            })
        }
        assertTrue(journal.isFile)
        installer.recoverBeforeRelocation()
        installer.recoverBeforeRelocation()
        assertEquals("original", installedImage.readText())
        assertEquals("saved", save.readText())
        assertFalse(journal.exists())
    }

    @Test fun restartAfterManifestCommitKeepsReplacementAndRetiresBackup() {
        installer.importPackage(PackageKind.TERRARIA_GOG, desktop("original"))
        val previous = JSONObject(File(root, "installed-packages.json").readText())
        installer.importPackage(PackageKind.TERRARIA_GOG, desktop("replacement"))
        val committed = JSONObject(File(root, "installed-packages.json").readText())
        val id = committed.getString("_transaction")
        val backup = File(games, ".backup-$id").apply { mkdir() }
        File(backup, "old").writeText("old files")
        // Recreate a process exit after the atomic manifest rename and before journal cleanup.
        journal.writeText(JSONObject().put("format", 1).put("id", id)
            .put("kind", PackageKind.TERRARIA_GOG.name).put("operation", "install")
            .put("phase", "prepared").put("hadDestination", true).put("hadStateFile", true)
            .put("oldState", previous).put("newState", committed).toString())
        installer.recoverBeforeRelocation()
        assertEquals("replacement", installedImage.readText())
        assertFalse(journal.exists())
        assertFalse(backup.exists())
    }

    @Test fun rejectsIncompleteMobileConversionAndKeepsTheInstalledEdition() {
        fun install(missing: Boolean) {
            installer.installMobileTerraria(
                "1.4.4.9", "apk:1", "2026.09.3.1", MobileTerrariaChannel.GOOGLE_PLAY.packageName,
                { false }, { _, _ -> },
            ) { staging ->
                val content = File(staging, "Content")
                File(content, "Images").mkdirs()
                for (name in listOf("Images/Player.xnb", "Wave Bank.xwb", "Sound Bank.xsb", "TerrariaMusic.xgs")) {
                    File(content, name).writeText("asset")
                }
                val report = JSONObject("""{"complete":true,"required_files":4,"missing":[]}""")
                if (missing) report.getJSONArray("missing").put("Player.xnb")
                File(staging, "conversion-report.json").writeText(report.toString())
            }
        }
        install(false)
        assertThrows(IllegalStateException::class.java) { install(true) }
        assertEquals("1.4.4.9", installer.packageStatus(PackageKind.MOBILE_TERRARIA))
        assertEquals(TerrariaSource.ANDROID, installer.terrariaSource())
    }
}
