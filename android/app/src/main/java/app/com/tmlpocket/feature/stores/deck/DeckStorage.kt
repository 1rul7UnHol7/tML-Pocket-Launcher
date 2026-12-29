package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.OverlappingFileLockException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal class DeckBusy : IOException("Steam is running")
internal class DeckSpaceRequired : IOException("Insufficient space for Steam")

internal fun <T> withDeckLock(storage: File, operation: () -> T): T {
    RandomAccessFile(File(storage, "deck.lock"), "rw").use { file ->
        val lock = try { file.channel.tryLock() } catch (_: OverlappingFileLockException) { null }
        return (lock ?: throw DeckBusy()).use { operation() }
    }
}

// Do not follow guest links, including links pointing at an installed game library.
internal fun discardDeckTree(root: File) {
    if (!Files.exists(root.toPath(), NOFOLLOW_LINKS)) return
    Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            Files.delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

internal class DeckStorage(private val storage: File, cache: File) {
    private val base = storage.resolve("steam-online")
    private val runtime = storage.resolve("gamescope")
    private val client = base.resolve("Steam")
    private val transaction = SteamClientTransaction(client)
    private val downloads = listOf(base.resolve("packages"), base.resolve("unpacked"),
        cache.resolve("deck-runtime"), storage.resolve("deck-addons"))
    data class Usage(val version: String?, val previous: String?, val client: Long, val runtime: Long,
        val cache: Long, val backup: Long, val free: Long)

    fun usage(): Usage {
        transaction.recover()
        val binaries = size(client, skipGames = true) +
            size(SteamOnlineInstall.directory(storage))
        return Usage(transaction.version(), transaction.version(transaction.previous), binaries, size(runtime),
            downloads.sumOf { size(it) }, size(transaction.previous), storage.usableSpace)
    }

    fun clearDownloads() {
        transaction.recover()
        downloads.forEach(::discardDeckTree)
    }

    fun clearBackup() {
        transaction.recover()
        discardDeckTree(transaction.previous)
    }

    fun removeRuntime() {
        check(Files.isDirectory(runtime.toPath(), NOFOLLOW_LINKS))
        GamescopeRuntime.retireRoots(runtime)
        check(!Files.exists(runtime.resolve(DeckRuntimeArchive.SHA256.take(16)).toPath(), NOFOLLOW_LINKS))
    }

    private fun size(root: File, skipGames: Boolean = false): Long {
        if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) return 0
        var bytes = 0L
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                if (skipGames && dir.fileName.toString().equals("steamapps", true)) return FileVisitResult.SKIP_SUBTREE
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) bytes += attrs.size()
                return FileVisitResult.CONTINUE
            }
        })
        return bytes
    }
}
