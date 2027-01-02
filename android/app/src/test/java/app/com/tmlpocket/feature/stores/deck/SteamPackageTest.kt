package app.com.tmlpocket.feature.stores.deck

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamPackageTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun installSelectsOnlySharedAndNativeArm64Packages() {
        val hash = "a".repeat(64)
        val plain = """"file" "original.zip" "sha2" "$hash" "size" "100""""
        val source = """
            "version" "123"
            "bins_linuxarm64_linuxarm64" { "file" "arm.zip" "sha2" "$hash" "size" "70" "zipvz" "arm.zip.vz.hash_50" "sha2vz" "$hash" }
            "resources_all" { $plain }
            "runtime_linuxarm64" { "file" "runtime.zip" "sha2" "$hash" "size" "12" }
            "steam_windows" { $plain }
        """.trimIndent()
        val manifest = SteamManifest.parse("stable", source)
        assertTrue(manifest.hasArmClient())
        assertEquals(170L, manifest.parts.sumOf { it.size })
        assertEquals(listOf("arm.zip", "original.zip"), manifest.parts.map { it.file })
        for (bad in listOf("../bad", "/escape", "arm.zip")) {
            assertThrows(IllegalArgumentException::class.java) {
                SteamManifest.parse("stable", source.replace("original.zip", bad))
            }
        }
    }

    @Test fun disablingClientUpdatesPreservesOtherSettingsAcrossRestarts() {
        val root = temporary.newFolder()
        val config = java.io.File(root, "steam.cfg")
        SteamClientPolicy.configure(root)
        assertEquals("BootStrapperInhibitAll=Enable\n", config.readText())
        config.writeText("Other=keep\nbootstrapperinhibitall = Disable\nBootStrapperInhibitAll=Disable")
        repeat(2) { SteamClientPolicy.configure(root) }
        assertEquals("Other=keep\nBootStrapperInhibitAll=Enable\n", config.readText())
        assertTrue("-inhibitbootstrap" in SteamClientPolicy.arguments)
    }

    @Test fun cachedPackagesReportUnpackingWithoutNetworkProgress() {
        val cache = temporary.newFolder()
        val stage = temporary.newFolder()
        val packages = (1..2).map { index ->
            val file = temporary.newFile()
            java.util.zip.ZipOutputStream(file.outputStream()).use { output ->
                output.putNextEntry(java.util.zip.ZipEntry("file-$index"))
                output.write(index)
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            file.copyTo(cache.resolve(digest))
            SteamPackage("part-$index", "part-$index.zip", file.length(), digest)
        }
        val steps = mutableListOf<Pair<Int, Int>>()
        val download = DeckDownload(temporary.root, installing = { index, total -> steps.add(index to total) }) {
            _, _ -> fail("Cached packages should not report download speed")
        }
        download.unpack(packages, stage, cache = cache) { _, _ -> true }
        assertEquals(listOf(1 to 2, 2 to 2), steps)
        assertEquals(setOf("file-1", "file-2"), stage.list()?.toSet())
    }

    @Test fun existingClientUsesLocalChannelWithoutReplacingPackages() {
        val download = DeckDownload(temporary.root) { _, _ -> fail("Unexpected download") }
        val metadata = download.client.resolve("package").apply { mkdirs() }
        metadata.resolve("beta").writeText("steamdeck_stable")
        val pinned = metadata.resolve("deck-pocket-version").apply { writeText("123") }
        repeat(2) { assertEquals("steamdeck_stable", download.ensure()) }
        assertEquals("123", pinned.readText())
        metadata.resolve("beta").delete()
        assertThrows(java.io.IOException::class.java) { download.ensure() }
    }
}
