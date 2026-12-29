package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.nio.file.Files
import java.nio.file.FileSystemException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GamescopeRuntimeTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun runtime(digit: String): File = temporary.newFolder(digit.repeat(16)).apply {
        resolve(".runtime-sha256").writeText(digit.repeat(64))
        resolve("home/user").mkdirs()
    }

    @Test fun validatesGuestProgramsWithoutDesktopGamescope() {
        val root = runtime("a")
        val bin = root.resolve("usr/bin").apply { mkdirs() }
        for (name in listOf("bash", "Xwayland", "gnuenv", "gnudirname", "xkbcomp", "taskset", "lsof", "python3")) {
            bin.resolve(name).apply {
                writeText("program")
                setExecutable(true)
            }
        }
        assertTrue(GamescopeRuntime.hasGuestPrograms(root))
        assertTrue(root == GamescopeRuntime.install(temporary.root, "a".repeat(64), {}) {
            error("A verified installation must not open the archive")
        })
        bin.resolve("Xwayland").delete()
        assertFalse(GamescopeRuntime.hasGuestPrograms(root))
        bin.resolve("Xwayland").mkdir()
        assertFalse(GamescopeRuntime.hasGuestPrograms(root))
    }

    @Test fun retiresOnlyIdentifiableOldRootsWithAnEmptyGuestHome() {
        val active = runtime("a")
        val old = runtime("b")
        val mismatch = runtime("c").apply { resolve(".runtime-sha256").writeText("d".repeat(64)) }
        val unmarked = runtime("e").apply { resolve(".runtime-sha256").delete() }
        val data = runtime("f").resolve("home/user/Steam/save").apply {
            parentFile!!.mkdirs()
            writeText("keep")
        }
        GamescopeRuntime.retirePrevious(active)
        assertFalse(old.exists())
        assertTrue(active.exists())
        assertTrue(mismatch.exists())
        assertTrue(unmarked.exists())
        assertTrue(data.isFile)
        assertFalse(temporary.root.resolve("root.partial").exists())
    }

    @Test fun removesGuestLinksWithoutFollowingThem() {
        val active = runtime("a")
        val old = runtime("b")
        val client = temporary.newFolder("steam-online")
        val data = client.resolve("client").apply { writeText("keep") }
        try {
            Files.createSymbolicLink(old.resolve("home/user/Steam").toPath(), client.toPath())
        } catch (error: FileSystemException) {
            assumeNoException(error)
        }
        GamescopeRuntime.retirePrevious(active)
        assertFalse(old.exists())
        assertTrue(data.isFile)
    }
}
