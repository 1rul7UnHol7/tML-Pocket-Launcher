package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.io.InterruptedIOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/** Only these exact Valve archives and their unmodified optional files can be trimmed. */
internal class SteamClientLayout(private val archives: Map<SteamPackage, Map<String, String>>) {
    val parts = archives.keys
    val files = archives.values.flatMap { it.entries }.associate { it.toPair() }

    fun matches(manifest: SteamManifest) =
        manifest.version == VERSION && manifest.parts.containsAll(parts)

    // Reuse a reviewed package across builds only if name, path, size and hash all match.
    fun forManifest(manifest: SteamManifest): SteamClientLayout? {
        if (matches(manifest)) return this
        val reviewed = archives.filterKeys { it in manifest.parts }
        return if (reviewed.isEmpty()) null else SteamClientLayout(reviewed)
    }

    fun omits(part: SteamPackage, name: String) = archives[part]?.containsKey(name) == true

    fun movieOnly(part: SteamPackage) = part.name == "steamui_websrc_movies_all" && part in parts

    private fun safeParents(root: File, name: String): Boolean {
        var dir = root
        if (!Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) return false
        for (segment in name.substringBeforeLast('/').split('/')) {
            dir = File(dir, segment)
            if (!Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) return false
        }
        return true
    }

    private fun marker(root: File) = File(root, "package/deck-compact-$VERSION")
    private fun pending(root: File) = File(root, "package/deck-compact-$VERSION.pending")

    fun markCompact(root: File) {
        check(marker(root).createNewFile())
    }

    private fun installed(root: File): Boolean {
        if (!safeParents(root, "package/deck-pocket-version")) return false
        val version = File(root, "package/deck-pocket-version")
        return Files.isRegularFile(version.toPath(), NOFOLLOW_LINKS) &&
            version.length() == VERSION.length.toLong() && version.readText() == VERSION
    }

    fun needsRestore(root: File): Boolean =
        installed(root) && listOf(marker(root), pending(root)).any { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }

    // Write intent before deleting any file. On interruption re-check the remaining files.
    fun compact(root: File) {
        if (!installed(root) || Files.exists(marker(root).toPath(), NOFOLLOW_LINKS)) return
        val journal = pending(root)
        val resuming = Files.isRegularFile(journal.toPath(), NOFOLLOW_LINKS)
        val originals = mutableListOf<File>()
        for ((name, digest) in files) {
            if (!safeParents(root, name)) return
            val file = File(root, name)
            if (resuming && Files.notExists(file.toPath(), NOFOLLOW_LINKS)) continue
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || !file.matchesSteamHash(digest)) return
            originals += file
        }
        if (!resuming && !journal.createNewFile()) return
        for (file in originals) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            Files.delete(file.toPath())
        }
        Files.move(journal.toPath(), marker(root).toPath())
    }

    // Stage and verify every replacement before publishing any. Never overwrite a user file.
    fun restore(root: File, stage: File) {
        check(needsRestore(root))
        val missing = files.filter { (name, hash) ->
            check(safeParents(root, name) && safeParents(stage, name))
            val file = File(stage, name)
            check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.matchesSteamHash(hash))
            Files.notExists(File(root, name).toPath(), NOFOLLOW_LINKS)
        }
        for (name in missing.keys) {
            Files.move(File(stage, name).toPath(), File(root, name).toPath())
        }
        Files.deleteIfExists(pending(root).toPath())
        Files.deleteIfExists(marker(root).toPath())
    }

    companion object {
        const val VERSION = "1793740892"
        // A Valve ZIP filename, byte count and SHA-256 precede its optional file hashes and paths.
        val pinned by lazy {
            val archives = linkedMapOf<SteamPackage, MutableMap<String, String>>()
            val index = requireNotNull(SteamClientLayout::class.java.getResourceAsStream("/steam/$VERSION.txt"))
            index.bufferedReader().useLines { lines ->
                var current: MutableMap<String, String>? = null
                for (line in lines) {
                    val fields = line.split(' ')
                    if (fields.size == 3) {
                        val (file, size, hash) = fields
                        val part = SteamPackage(file.substringBefore(".zip."), file, size.toLong(), hash)
                        current = linkedMapOf()
                        archives[part] = current
                    } else {
                        val (hash, name) = fields
                        require(name.startsWith("steamui/") || name.startsWith("steamrtarm64/"))
                        require(name.split('/').none { it.isEmpty() || it == "." || it == ".." } && '\\' !in name)
                        check(checkNotNull(current).put(name, hash) == null)
                    }
                }
            }
            SteamClientLayout(archives)
        }
    }
}

internal fun File.matchesSteamHash(hash: String): Boolean {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { input ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) } == hash
}
