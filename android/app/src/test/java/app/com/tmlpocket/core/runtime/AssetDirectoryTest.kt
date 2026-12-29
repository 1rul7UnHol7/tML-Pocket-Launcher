package app.com.tmlpocket.core.runtime

import app.com.tmlpocket.core.config.DotnetRuntime
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssetDirectoryTest {
    @get:Rule val temp = TemporaryFolder()

    private fun generation(dir: File, value: String): File {
        check(dir.mkdirs())
        File(dir, "shared").mkdir()
        File(dir, "shared/host.dll").writeText(value)
        File(dir, ".verified-stamp.json").writeText(value)
        return dir
    }

    private fun assertGeneration(dir: File, value: String) {
        assertEquals(value, File(dir, "shared/host.dll").readText())
        assertEquals(value, File(dir, ".verified-stamp.json").readText())
    }

    private fun reopen(target: File) = AssetDirectory(target, flushDirectory = {})

    @Test
    fun failedPublishRestoresTheOldTreeBeforeStagingIsDiscarded() {
        val target = generation(File(temp.root, "runtime"), "old")
        val staging = generation(File(temp.root, "net10.staging.1"), "new")
        val directory = AssetDirectory(target, flushDirectory = {}) { from, to ->
            if (from == staging) throw IOException("publish failed")
            Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
        }
        assertEquals("publish failed", assertThrows(IOException::class.java) { directory.publish(staging) }.message)
        assertGeneration(target, "old")
        assertGeneration(staging, "new")
        assertFalse(directory.hasPrevious())
    }

    @Test
    fun failedRollbackSurvivesStagingCleanupAndRecoversOnRetry() {
        val target = generation(File(temp.root, "runtime-arm64-net11"), "old")
        val staging = generation(File(temp.root, "net11.staging.1"), "new")
        val directory = AssetDirectory(target, flushDirectory = {}) { from, to ->
            if (to == target) throw IOException(from.name)
            Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
        }
        val failure = assertThrows(IOException::class.java) { directory.publish(staging) }
        assertEquals(staging.name, failure.message)
        assertEquals(1, failure.suppressed.size)
        assertTrue(staging.deleteRecursively())
        assertFalse(target.exists())
        assertTrue(directory.hasPrevious())
        reopen(target).recover()
        assertGeneration(target, "old")
        assertFalse(directory.hasPrevious())
    }

    // Simulate process death by skipping the exception rollback, then reopening from disk.
    private class InterruptedInstall : Error()

    @Test
    fun restartBeforeAndAfterEachRenameSelectsOnlyTheCommittedGeneration() {
        for (name in DotnetRuntime.entries.map { it.assets } + "launcher") {
            for (completed in 0..2) {
                val root = temp.newFolder()
                val target = generation(File(root, name), "old")
                val staging = generation(File(root, "$name.staging.1"), "new")
                var moves = 0
                val directory = AssetDirectory(target, flushDirectory = {}) { from, to ->
                    if (completed == 0) throw InterruptedInstall()
                    Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
                    if (++moves == completed) throw InterruptedInstall()
                }
                assertThrows(InterruptedInstall::class.java) { directory.publish(staging) }
                if (completed == 2) {
                    // A previous cleanup could already have removed some of the old files.
                    assertTrue(File(root, ".$name.previous/shared/host.dll").delete())
                }
                repeat(2) { reopen(target).recover() }
                assertGeneration(target, if (completed == 2) "new" else "old")
                assertFalse(directory.hasPrevious())
                assertEquals(completed < 2, staging.exists())
            }
        }
    }

    @Test
    fun interruptedCleanupKeepsNewTreeAndPreventsReusingBackupUntilFlushed() {
        val target = generation(File(temp.root, "launcher"), "first")
        val staging = generation(File(temp.root, "launcher.staging.1"), "second")
        val directory = AssetDirectory(target, flushDirectory = {
            if (target.exists()) throw IOException("directory sync failed")
        })
        directory.publish(staging)
        assertGeneration(target, "second")
        assertGeneration(File(temp.root, ".launcher.previous"), "first")
        val retry = generation(File(temp.root, "launcher.staging.2"), "third")
        assertThrows(IllegalStateException::class.java) { directory.publish(retry) }
        assertGeneration(target, "second")
        reopen(target).publish(retry)
        assertGeneration(target, "third")
        assertFalse(directory.hasPrevious())
    }

    @Test
    fun firstInstallIgnoresUnpublishedStagingAndCreatesNoBackup() {
        val target = File(temp.root, "runtime")
        val staging = generation(File(temp.root, "runtime.staging.1"), "new")
        val directory = reopen(target)
        directory.recover()
        assertFalse(target.exists())
        directory.publish(staging)
        assertGeneration(target, "new")
        assertFalse(staging.exists())
        assertFalse(directory.hasPrevious())
    }

    @Test
    fun invalidTargetDoesNotDiscardTheOnlyKnownBackup() {
        val target = temp.newFile("runtime")
        val backup = generation(File(temp.root, ".runtime.previous"), "old")
        assertThrows(IllegalStateException::class.java) { reopen(target).recover() }
        assertGeneration(backup, "old")
    }
}
