package app.com.tmlpocket.feature.mods

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkshopModInstallTest {
    @get:Rule val temp = TemporaryFolder()
    private val data get() = temp.root.resolve("data").apply { mkdirs() }
    private val mods get() = data.resolve("Mods").apply { mkdirs() }
    private val sources get() = temp.root.resolve("sources")
    private val repo by lazy { ModRepository(data, temp.root.resolve("index.json"), sources) }

    // Minimal TMOD with an uncompressed, empty Info entry.
    private fun mod(name: String, version: String = "1.0", loader: String = "2026.10"): ByteArray {
        fun ByteArrayOutputStream.number(n: Int) = repeat(4) { write(n ushr (8 * it)) }
        fun ByteArrayOutputStream.text(s: String) {
            val bytes = s.toByteArray()
            require(bytes.size < 128)
            write(bytes.size)
            write(bytes)
        }
        val body = ByteArrayOutputStream().apply {
            text(name)
            text(version)
            number(1)
            text("Info")
            number(1)
            number(1)
            write(0)
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            write("TMOD".toByteArray())
            text(loader)
            write(MessageDigest.getInstance("SHA-1").digest(body))
            write(ByteArray(256))
            number(body.size)
            write(body)
        }.toByteArray()
    }

    private fun install(
        bytes: ByteArray, id: String = "42", expected: String = "Example",
        version: String? = null, minimum: String? = null, repository: () -> ModRepository = { repo },
    ): String? {
        val payload = temp.newFile().apply { writeBytes(bytes) }
        return WorkshopContentInstaller(data, repository) { _, _, _, _ -> error("Unexpected world import") }
            .install(WorkshopContentInstaller.TML_APP_ID, id, "", payload, "2026.10", expected, version, minimum)
    }

    @Test
    fun verifiesIdentityOfFinalCopyAndCleansUp() {
        assertThrows(IllegalArgumentException::class.java) {
            install(mod("Example")) {
                data.listFiles()!!.single { it.isFile }.writeBytes(mod("Swapped"))
                repo
            }
        }
        assertTrue(data.listFiles()!!.none { it.isFile })
        assertTrue(mods.listFiles()!!.isEmpty())
        assertFalse(sources.exists())
    }

    @Test
    fun corruptOrIncompatibleUpdatesPreserveInstalledFileAndBinding() {
        val original = mod("Example")
        assertEquals("Example", install(original))
        val binding = sources.resolve("Example.tmod").readBytes()
        val update = mod("Example", "2.0")
        val broken = update.clone().apply { this[lastIndex] = 1 }
        assertThrows(IllegalArgumentException::class.java) { install(broken, version = "2.0") }
        assertThrows(IllegalArgumentException::class.java) { install(update, id = "88", version = "2.0") }
        assertThrows(IllegalArgumentException::class.java) { install(update, version = "3.0") }
        assertThrows(IllegalArgumentException::class.java) { install(update, minimum = "3.0") }
        assertThrows(IllegalArgumentException::class.java) { install(mod("Example", "2.0", "2027.1")) }
        assertArrayEquals(original, mods.resolve("Example.tmod").readBytes())
        assertArrayEquals(binding, sources.resolve("Example.tmod").readBytes())
        assertTrue(data.listFiles()!!.none { it.isFile })
    }

    @Test
    fun cachedFilesAreCheckedForRenamedAndInPlaceDuplicates() {
        install(mod("Example"))
        val original = mods.resolve("Example.tmod")
        val other = mods.resolve("renamed.tmod").apply { writeBytes(mod("Another")) }
        repo.list()
        val stamp = Files.getLastModifiedTime(other.toPath())
        other.writeBytes(mod("example"))
        Files.setLastModifiedTime(other.toPath(), FileTime.fromMillis(stamp.toMillis() + 5_000))
        assertThrows(IllegalArgumentException::class.java) { install(mod("Example", "2.0"), version = "2.0") }
        assertArrayEquals(mod("Example"), original.readBytes())
        assertArrayEquals(mod("example"), other.readBytes())
        val replacement = temp.newFile().apply { writeBytes(mod("Another")) }
        Files.setLastModifiedTime(replacement.toPath(), Files.getLastModifiedTime(other.toPath()))
        Files.move(replacement.toPath(), other.toPath(), StandardCopyOption.REPLACE_EXISTING)
        val archive = ByteArrayOutputStream()
        ZipOutputStream(archive).use { zip ->
            for (version in listOf("1.0", "2.0")) {
                zip.putNextEntry(ZipEntry("$version/Example.tmod"))
                zip.write(mod("Example", version))
                zip.closeEntry()
            }
        }
        assertEquals("Example", install(archive.toByteArray(), version = "2.0"))
        assertArrayEquals(mod("Example", "2.0"), original.readBytes())
        assertEquals(other, repo.findModFile("Another"))
        assertEquals("42", repo.list().getJSONObject(0).getString("workshopId"))
    }

    @Test
    fun sameSizeAndTimestampCannotHideChangedInternalId() {
        val other = mods.resolve("renamed.tmod").apply { writeBytes(mod("Another")) }
        repo.list()
        val stamp = Files.getLastModifiedTime(other.toPath())
        other.writeBytes(mod("Example"))
        Files.setLastModifiedTime(other.toPath(), stamp)
        assertThrows(IllegalArgumentException::class.java) { install(mod("Example", "2.0")) }
        assertArrayEquals(mod("Example"), other.readBytes())
        assertFalse(mods.resolve("Example.tmod").exists())
        assertEquals(other, repo.findModFile("Example"))
    }

    @Test
    fun manualImportVerifiesContentsAndReplacesRenamedFileInPlace() {
        val other = mods.resolve("renamed.tmod").apply { writeBytes(mod("Example")) }
        repo.list()
        val fresh = mod("Example", "2.0")
        val stage = repo.createImportTemp()
        stage.writeBytes(fresh.clone().apply { this[lastIndex] = 1 })
        assertThrows(IllegalArgumentException::class.java) { repo.importFile(stage) }
        assertArrayEquals(mod("Example"), other.readBytes())
        stage.writeBytes(fresh)
        repo.importFile(stage)
        assertArrayEquals(fresh, other.readBytes())
        assertFalse(mods.resolve("Example.tmod").exists())
        assertEquals("2.0", repo.list().getJSONObject(0).getString("version"))
    }

    @Test
    fun changedStagingFileCannotReplaceExistingInstallation() {
        install(mod("Example"))
        val stage = repo.createImportTemp().apply { writeBytes(mod("Example", "2.0")) }
        assertThrows(IllegalArgumentException::class.java) {
            repo.installWorkshopFile(stage, "42", update = true) {
                stage.writeBytes(mod("Other"))
            }
        }
        assertArrayEquals(mod("Example"), mods.resolve("Example.tmod").readBytes())
    }
}
