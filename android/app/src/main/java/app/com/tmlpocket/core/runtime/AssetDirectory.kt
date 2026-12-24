package app.com.tmlpocket.core.runtime

import app.com.tmlpocket.feature.installation.deleteTree
import app.com.tmlpocket.feature.installation.syncAndroidDirectory
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** Mutations run under the launcher assets lock. Only verified sibling directories are published. */
internal class AssetDirectory(
    private val target: File,
    private val flushDirectory: (Path) -> Unit = ::syncAndroidDirectory,
    private val move: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE) },
) {
    // The backup name is the undo record. It must never match a staging cleanup prefix.
    private val parent = requireNotNull(target.parentFile)
    private val previous = File(parent, ".${target.name}.previous")

    fun hasPrevious() = Files.exists(previous.toPath(), NOFOLLOW_LINKS)

    fun recover() {
        if (!hasPrevious()) return
        check(Files.isDirectory(previous.toPath(), NOFOLLOW_LINKS)) { "Invalid asset backup: $previous" }
        if (Files.notExists(target.toPath(), NOFOLLOW_LINKS)) {
            move(previous, target)
            flushDirectory(parent.toPath())
        } else {
            // The second rename committed. Cleanup may itself have stopped partway through.
            check(Files.isDirectory(target.toPath(), NOFOLLOW_LINKS)) { "Invalid asset directory: $target" }
            finishCommit()
        }
    }

    fun publish(staging: File) {
        require(staging.parentFile == parent && staging != target && staging != previous)
        require(Files.isDirectory(staging.toPath(), NOFOLLOW_LINKS))
        recover()
        check(Files.notExists(previous.toPath(), NOFOLLOW_LINKS)) { "Asset backup still in use: $previous" }
        try {
            if (!Files.notExists(target.toPath(), NOFOLLOW_LINKS)) {
                check(Files.isDirectory(target.toPath(), NOFOLLOW_LINKS)) { "Invalid asset directory: $target" }
                move(target, previous)
                flushDirectory(parent.toPath())
            }
            move(staging, target)
        } catch (failure: Exception) {
            // If storage also refuses rollback, leave the previous generation for the next launch.
            runCatching { recover() }.onFailure { failure.addSuppressed(it) }
            throw failure
        }
        finishCommit()
    }

    private fun finishCommit() {
        // Never discard the old generation before the new name has been flushed.
        // A cleanup failure can be retried without failing an already committed install.
        runCatching {
            flushDirectory(parent.toPath())
            deleteTree(previous)
        }
    }
}
