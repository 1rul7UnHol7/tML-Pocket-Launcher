package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.io.InterruptedIOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamClientLayoutTest {
    @get:Rule val temporary = TemporaryFolder()
    private val part = SteamPackage("bins", "bins.zip", 1, "a".repeat(64))
    private val names = listOf("steamrtarm64/cefsimple", "steamui/movies/test.webm")
    private val layout = SteamClientLayout(mapOf(part to names.associateWith { name ->
        MessageDigest.getInstance("SHA-256").digest(name.toByteArray()).joinToString("") { "%02x".format(it) }
    }))

    private fun fixture(): File = temporary.newFolder().apply {
        resolve("package").mkdir()
        resolve("package/deck-pocket-version").writeText(SteamClientLayout.VERSION)
        for (name in names) {
            resolve(name).parentFile!!.mkdirs()
            resolve(name).writeText(name)
        }
        resolve("steamrtarm64/libcef.so").writeText("keep")
    }

    @Test fun exactReleaseOnlyAndSupportedLocalesAreRetained() {
        val policy = SteamClientLayout.pinned
        val parts = policy.parts.toList()
        val version = SteamClientLayout.VERSION
        assertEquals(4, parts.size)
        assertEquals(176, policy.files.size)
        assertEquals(23, policy.files.keys.count { policy.omits(parts.single(policy::movieOnly), it) })
        assertTrue(policy.matches(SteamManifest(version, "test", parts)))
        assertFalse(policy.matches(SteamManifest("other", "test", parts)))
        assertFalse(policy.matches(SteamManifest(version, "test", parts.drop(1) + parts.first().copy(hash = "x"))))
        assertTrue(policy.files.values.all { it.matches(Regex("[a-f0-9]{64}")) })
        assertTrue("steamrtarm64/swiftshader/libGLESv2.so" in policy.files)
        assertTrue("steamrtarm64/libGLESv2.so" !in policy.files)
        assertTrue("steamrtarm64/libcef.so" !in policy.files)
        assertTrue("steamrtarm64/steamwebhelper" !in policy.files)
        assertTrue("steamui/localization/steamui_french-json.js" in policy.files)
        for (language in listOf("english", "schinese", "tchinese", "russian", "spanish", "portuguese", "brazilian")) {
            assertFalse(policy.files.keys.any { it.endsWith("_$language-json.js") })
        }
        for (locale in listOf("en-US", "en-GB", "zh-CN", "zh-TW", "ru", "es", "es-419", "pt-PT", "pt-BR")) {
            assertFalse(policy.files.keys.any { it.startsWith("steamrtarm64/locales/$locale.pak") })
        }
    }

    @Test fun alteredMissingOrUnknownFilesPreventMigration() {
        val root = fixture()
        val version = root.resolve("package/deck-pocket-version")
        version.writeText("123")
        layout.compact(root)
        assertTrue(names.all { root.resolve(it).exists() })
        version.writeText(SteamClientLayout.VERSION)
        root.resolve(names.last()).writeText("custom")
        layout.compact(root)
        assertTrue(root.resolve(names.first()).exists())
        assertEquals("custom", root.resolve(names.last()).readText())
        root.resolve(names.last()).delete()
        layout.compact(root)
        assertTrue(root.resolve(names.first()).exists())
        assertFalse(layout.needsRestore(root))
    }

    @Test fun interruptedCleanupResumesAndRestoreIsVerifiedBeforePublication() {
        val root = fixture()
        root.resolve("package/deck-compact-${SteamClientLayout.VERSION}.pending").createNewFile()
        root.resolve(names.first()).delete()
        repeat(2) { layout.compact(root) }
        assertTrue(layout.needsRestore(root))
        assertTrue(names.none { root.resolve(it).exists() })
        assertEquals("keep", root.resolve("steamrtarm64/libcef.so").readText())
        val stage = fixture()
        stage.resolve(names.last()).writeText("corrupt")
        assertThrows(IllegalStateException::class.java) { layout.restore(root, stage) }
        assertFalse(root.resolve(names.first()).exists())
        assertTrue(layout.needsRestore(root))
        root.resolve(names.first()).writeText("custom")
        layout.restore(root, fixture())
        assertEquals("custom", root.resolve(names.first()).readText())
        assertEquals(names.last(), root.resolve(names.last()).readText())
        assertFalse(layout.needsRestore(root))
    }

    @Test fun cancellationLeavesCompleteInstallation() {
        val root = fixture()
        try {
            Thread.currentThread().interrupt()
            assertThrows(InterruptedIOException::class.java) { layout.compact(root) }
        } finally {
            Thread.interrupted()
        }
        assertTrue(names.all { root.resolve(it).exists() })
        assertFalse(layout.needsRestore(root))
    }

    @Test fun neverFollowsLinkedParents() {
        val root = fixture()
        val dir = root.resolve("steamui")
        val other = temporary.newFolder().resolve("other")
        Files.move(dir.toPath(), other.toPath())
        try {
            Files.createSymbolicLink(dir.toPath(), other.toPath())
        } catch (error: java.nio.file.FileSystemException) {
            assumeNoException(error)
        }
        layout.compact(root)
        assertFalse(layout.needsRestore(root))
        assertTrue(other.resolve("movies/test.webm").isFile)
        Files.delete(dir.toPath())
    }

    @Test fun extractionFiltersOnlyIndexedFilesAndStillRejectsTraversal() {
        val download = DeckDownload(temporary.root, compact = true) { _, _ -> fail("Unexpected download") }
        fun zip(vararg paths: String) = temporary.newFile().apply {
            ZipOutputStream(outputStream()).use { zip ->
                for (path in paths) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(1)
                    zip.closeEntry()
                }
            }
        }
        val stage = temporary.newFolder()
        val keep = "steamrtarm64/libcef.so"
        val archive = zip(names.first(), keep)
        download.extract(archive, stage) { !layout.omits(part, it) }
        assertTrue(stage.resolve(keep).isFile)
        assertFalse(stage.resolve(names.first()).exists())
        val full = temporary.newFolder()
        download.extract(archive, full) { true }
        assertTrue(full.resolve(names.first()).exists())
        assertThrows(IllegalArgumentException::class.java) {
            download.extract(zip("../outside"), stage) { false }
        }
    }
}
