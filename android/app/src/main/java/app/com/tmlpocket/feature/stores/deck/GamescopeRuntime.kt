// Adapted from Deck Pocket (LGPL-3.0).
package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.system.Os
import app.com.tmlpocket.core.platform.regionalReleaseSource
import app.com.tmlpocket.feature.releases.TmlReleaseClient
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.tukaani.xz.XZInputStream

internal object GamescopeRuntime {
    private const val MARKER = ".runtime-sha256"
    private val digestPattern = Regex("[0-9a-f]{64}")

    // Called with install.lock held before any guest process starts. If deletion is interrupted,
    // the next installation can retry the same staging directory.
    internal fun retirePrevious(current: File) = retireRoots(current.parentFile!!, current)

    internal fun retireRoots(base: File, current: File? = null) {
        val stage = File(base, "root.partial")
        try {
            if (Files.exists(stage.toPath(), NOFOLLOW_LINKS)) discardDeckTree(stage)
            for (root in base.listFiles().orEmpty()) {
                if (root == current || root.name.length != 16 || !Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) continue
                val marker = File(root, MARKER)
                if (!Files.isRegularFile(marker.toPath(), NOFOLLOW_LINKS) || marker.length() != 64L) continue
                val hash = marker.readText()
                if (!digestPattern.matches(hash) || !hash.startsWith(root.name)) continue
                val home = File(root, "home")
                val user = File(home, "user")
                if (!Files.isDirectory(home.toPath(), NOFOLLOW_LINKS) ||
                    !Files.isDirectory(user.toPath(), NOFOLLOW_LINKS) ||
                    home.list()?.singleOrNull() != "user" ||
                    user.listFiles()?.all { it.name == "Steam" && Files.isSymbolicLink(it.toPath()) } != true) continue
                Files.move(root.toPath(), stage.toPath())
                discardDeckTree(stage)
            }
        } catch (_: IOException) {
            // A stale cache must not prevent launching the verified runtime.
        }
    }

    fun installedRoot(context: Context): File {
        val hash = DeckRuntimeArchive.SHA256
        val root = File(context.noBackupFilesDir, "gamescope/${hash.take(16)}")
        check(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS) && File(root, MARKER).readText() == hash)
        return root
    }

    @Synchronized fun ensure(context: Context, download: (Long, Long) -> Unit, report: (Long) -> Unit): File {
        val base = File(context.noBackupFilesDir, "gamescope").apply { mkdirs() }
        java.io.RandomAccessFile(File(base, "install.lock"), "rw").use { file ->
            file.channel.lock().use {
                val archive = DeckRuntimeArchive(File(context.cacheDir, "deck-runtime")) {
                    TmlReleaseClient(context.regionalReleaseSource())
                }
                val root = install(base, DeckRuntimeArchive.SHA256, report) { archive.open(download) }
                archive.clear()
                prepareCoreutils(File(root, "usr/bin"))
                DeckGraphics.prepareDrivers(root)
                NativeGuest.install(context, root)
                retirePrevious(root)
                return root
            }
        }
    }

    // Use the standalone GNU binaries for applets that rely on argv[0], including env shebangs.
    private fun prepareCoreutils(bin: File) {
        for (gnu in bin.listFiles { _, name -> name.startsWith("gnu") }.orEmpty()) {
            val name = gnu.name.removePrefix("gnu")
            if (name.isEmpty() || !gnu.isFile || !gnu.canExecute()) continue
            val applet = File(bin, name)
            if (!Files.isSymbolicLink(applet.toPath()) ||
                Os.readlink(applet.path) != "../lib/cargo/bin/coreutils/$name") continue
            val replacement = File(bin, ".deck-pocket-coreutils-link")
            Files.deleteIfExists(replacement.toPath())
            Os.symlink(gnu.name, replacement.path)
            Os.rename(replacement.path, applet.path)
        }
    }

    // The rootful Xwayland server presents directly to the Android Wayland compositor.
    internal fun hasGuestPrograms(root: File): Boolean =
        listOf("bash", "Xwayland", "gnuenv", "gnudirname", "xkbcomp", "taskset", "lsof", "python3").all {
            val program = File(root, "usr/bin/$it")
            program.isFile && program.canExecute()
        }

    internal fun install(base: File, hash: String, report: (Long) -> Unit, open: () -> InputStream): File {
        require(digestPattern.matches(hash))
        // Xwayland appends /tmp/.X11-unix/Xnn to this host path. Linux sun_path
        // stores at most 107 bytes plus the terminator, even for guest sockets.
        val root = File(base, hash.take(16))
        require(File(root, "tmp/.X11-unix/X32").path.toByteArray().size < 108)
        if (Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) {
            check(File(root, MARKER).readText() == hash && hasGuestPrograms(root))
            return root
        }
        val previous = File(base, hash)
        if (Files.isDirectory(previous.toPath(), NOFOLLOW_LINKS) && hasGuestPrograms(previous)) {
            File(previous, MARKER).writeText(hash)
            Os.rename(previous.path, root.path)
            return root
        }
        val stage = File(base, "root.partial")
        if (Files.exists(stage.toPath(), NOFOLLOW_LINKS)) discardDeckTree(stage)
        check(stage.mkdir())
        try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            open().use { stream ->
                val asset = java.security.DigestInputStream(stream, digest)
                XZInputStream(asset.buffered(131072), 4096).use { input ->
                    val tar = TarArchiveInputStream(input)
                    extract(tar, stage, report)
                    while (input.read() != -1) { /* Verify the XZ trailer. */ }
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == hash)
            check(hasGuestPrograms(stage))
            File(stage, MARKER).writeText(hash)
            Os.rename(stage.path, root.path)
            return root
        } finally {
            if (stage.exists()) discardDeckTree(stage)
        }
    }

    private fun extract(tar: TarArchiveInputStream, stage: File, report: (Long) -> Unit) {
        val prefix = stage.canonicalPath + "/"
        val buffer = ByteArray(131072)
        var copied = 0L
        var next = 0L
        var count = 0
        while (true) {
            if (Thread.interrupted()) throw InterruptedIOException()
            val entry = tar.nextEntry ?: break
            require(++count <= 150000 && entry.size in 0..(1536L shl 20) - copied)
            val name = entry.name.removePrefix("./").trimEnd('/')
            if (name.isEmpty() && entry.isDirectory) continue
            require(name.isNotBlank() && !name.startsWith('/') && ".." !in name.split('/'))
            val file = File(stage, name)
            require(file.canonicalPath.startsWith(prefix))
            val parent = file.parentFile!!
            parent.mkdirs()
            when {
                entry.isDirectory -> check(file.isDirectory || file.mkdir())
                entry.isSymbolicLink -> {
                    val link = entry.linkName
                    val mapped = if (link.startsWith('/')) File(stage, link.drop(1)).relativeTo(parent).path else link
                    require(File(parent, mapped).canonicalPath.let { it.startsWith(prefix) || it == stage.canonicalPath })
                    Os.symlink(mapped, file.path)
                }
                entry.isFile -> {
                    check(file.createNewFile())
                    file.outputStream().use { out ->
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                            val n = tar.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            copied += n
                        }
                    }
                    Os.chmod(file.path, entry.mode and 511)
                }
                else -> error("Unsupported runtime entry")
            }
            if (copied >= next) {
                report(copied shr 20)
                next = copied + (8L shl 20)
            }
        }
    }
}
