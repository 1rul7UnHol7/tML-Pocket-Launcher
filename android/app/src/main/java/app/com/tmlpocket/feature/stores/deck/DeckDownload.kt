// Adapted from Deck Pocket (LGPL-3.0).
package app.com.tmlpocket.feature.stores.deck

import android.system.Os
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadError
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadException
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal class DeckDownload(
    storage: File,
    private val compact: Boolean = BuildConfig.DECK_COMPACT_CLIENT,
    private val restore: Boolean = BuildConfig.DECK_RESTORE_CLIENT,
    private val source: SteamTransfers = SteamTransfers(),
    private val installing: ((Int, Int) -> Unit)? = null,
    private val progress: (Long, Long) -> Unit,
) {
    val client = File(storage, "steam-online/Steam")
    private val transaction = SteamClientTransaction(client)
    private val channels = listOf("steamdeck_publicbeta", "steamdeck_stable")

    private fun installedChannel(): String {
        val metadata = File(client, "package")
        val selected = File(metadata, "beta").takeIf { it.isFile }?.readText()?.trim()
        if (selected in channels) return requireNotNull(selected)
        // After the first successful login Valve may prune beta and the bootstrap manifest.
        return channels.filter { File(metadata, "steam_client_${it}_linuxarm64.installed").length() > 0 }
            .maxByOrNull { File(metadata, "steam_client_${it}_linuxarm64.installed").lastModified() }
            ?: throw IOException("Missing ARM64 Steam channel")
    }

    private fun freshManifest(): SteamManifest {
        val beta = try {
            source.manifest(channels.first())
        } catch (error: IOException) {
            if (Thread.currentThread().isInterrupted) throw error
            null
        }
        val selected = beta?.takeIf { it.hasArmClient() } ?: source.manifest(channels.last())
        check(selected.hasArmClient()) { "Missing ARM64 Steam package" }
        return selected
    }

    fun ensure(): String {
        transaction.recover()
        val existing = client.exists()
        if (!existing) install(freshManifest())
        val channel = installedChannel()
        if (existing && restore) {
            val layout = SteamClientLayout.pinned
            if (layout.needsRestore(client)) restoreFiles(layout)
        } else if (existing && compact) {
            SteamClientLayout.pinned.compact(client)
        }
        SteamClientPolicy.configure(client)
        return channel
    }

    fun latest(): SteamManifest {
        transaction.recover()
        if (!client.exists()) return freshManifest()
        val channel = try { installedChannel() } catch (_: IOException) { return freshManifest() }
        return source.manifest(channel).also { check(it.hasArmClient()) }
    }

    fun repair() {
        transaction.recover()
        val current = transaction.version()
        val manifest = if (current == SteamClientLayout.VERSION) {
            val channel = try { installedChannel() } catch (_: IOException) { channels.first() }
            val data = requireNotNull(javaClass.getResourceAsStream("/steam/$current.manifest"))
            SteamManifest.parse(channel, data.bufferedReader().use { it.readText() })
        } else transaction.receipt() ?: latest()
        if (current != null && current != manifest.version) throw SteamVersionUnavailable()
        install(manifest)
    }

    fun update(manifest: SteamManifest) {
        transaction.recover()
        val previous = transaction.version()?.toLongOrNull() ?: 0
        require(manifest.hasArmClient() && manifest.version.toLong() > previous)
        install(manifest)
    }

    private fun prepareStage(): File {
        val base = client.parentFile!!
        check(base.mkdirs() || Files.isDirectory(base.toPath(), NOFOLLOW_LINKS))
        val stage = File(base, "unpacked")
        discardDeckTree(stage)
        check(stage.mkdir())
        return stage
    }

    internal fun unpack(
        parts: Collection<SteamPackage>,
        stage: File,
        compressed: Map<SteamPackage, SteamPackage> = emptyMap(),
        cache: File = File(client.parentFile, "packages"),
        include: (SteamPackage, String) -> Boolean,
    ) {
        val parent = requireNotNull(cache.parentFile)
        check(parent.mkdirs() || Files.isDirectory(parent.toPath(), NOFOLLOW_LINKS))
        check(cache.mkdir() || Files.isDirectory(cache.toPath(), NOFOLLOW_LINKS))
        val temp = File(cache, "expanded.zip")
        Files.deleteIfExists(temp.toPath())
        val transfers = parts.associateWith { part ->
            compressed[part]?.takeUnless { source.cached(File(cache, part.hash), part) } ?: part
        }
        var total = transfers.values.sumOf { it.size }
        var done = 0L
        var index = 0
        for ((part, transfer) in transfers) {
            index++
            try {
                val zip = if (transfer == part) {
                    packageFile(cache, part, done, total, progress)
                } else try {
                    val payload = packageFile(cache, transfer, done, total, progress)
                    installing?.invoke(index, transfers.size)
                    SteamVz.unpack(payload, temp)
                    temp
                } catch (error: IOException) {
                    if (Thread.currentThread().isInterrupted || error is java.io.InterruptedIOException || error is DeckSpaceRequired ||
                        error is DownloadException && error.reason == DownloadError.STORAGE) throw error
                    // A missing or unsupported VZ must not prevent a verified original ZIP install.
                    Files.deleteIfExists(temp.toPath())
                    total += part.size - transfer.size
                    packageFile(cache, part, done, total, progress)
                }
                done += if (zip == temp) transfer.size else part.size
                if (zip != temp) installing?.invoke(index, transfers.size)
                extract(zip, stage) { name -> include(part, name) }
                if (installing == null) progress(done, total)
            } finally {
                Files.deleteIfExists(temp.toPath())
            }
        }
    }

    private fun restoreFiles(layout: SteamClientLayout) {
        val stage = prepareStage()
        try {
            unpack(layout.parts, stage, include = layout::omits)
            layout.restore(client, stage)
            discardDeckTree(File(client.parentFile, "packages"))
        } finally {
            discardDeckTree(stage)
        }
    }

    private fun install(manifest: SteamManifest) {
        val layout = if (compact) SteamClientLayout.pinned.forManifest(manifest) else null
        val stage = prepareStage()
        try {
            prepareClient(manifest, layout, stage)
            transaction.publish(stage)
        } finally {
            if (!transaction.pending()) discardDeckTree(stage)
        }
        discardDeckTree(File(client.parentFile, "packages"))
    }

    private fun prepareClient(manifest: SteamManifest, layout: SteamClientLayout?, stage: File) {
        val metadata = File(stage, "package").apply { check(mkdir()) }
        val parts = manifest.parts.filterNot { layout?.movieOnly(it) == true }
        // Leave headroom for the compositor while decoding VZ packages.
        val compressed = if (compact && Runtime.getRuntime().maxMemory() >= (160L shl 20))
            manifest.compressed else emptyMap()
        unpack(parts, stage, compressed) { part, name -> layout?.omits(part, name) != true }
        for (name in listOf("steam", "steamwebhelper")) {
            val binary = File(stage, "steamrtarm64/$name")
            val header = ByteArray(20)
            java.io.DataInputStream(binary.inputStream()).use { it.readFully(header) }
            check(header.take(6) == listOf<Byte>(127,69,76,70,2,1) && header[18].toInt() and 255 == 183 &&
                header[19].toInt() == 0 && binary.canExecute()) { "$name is not an ARM64 executable" }
        }
        File(metadata, "beta").writeText(manifest.channel)
        File(metadata, "deck-pocket-version").writeText(manifest.version)
        manifest.source?.let { File(metadata, "deck.manifest").writeText(it) }
        if (layout != null) {
            val movies = File(stage, "steamui/movies")
            check(movies.isDirectory || movies.mkdirs())
            if (layout === SteamClientLayout.pinned) layout.markCompact(stage)
        }
        Os.symlink("steamrtarm64", File(stage, "steamrtarm32").path)
    }

    private fun packageFile(cache: File, part: SteamPackage, done: Long, total: Long, report: (Long, Long) -> Unit) =
        source.fetch(cache, part) { received, _ -> report(done + received, total) }

    private var entries = 0
    private var remaining = 4L shl 30

    internal fun extract(payload: File, stage: File, include: (String) -> Boolean) {
        val buffer = ByteArray(32768)
        val prefix = stage.canonicalPath + File.separator
        ZipFile.builder().setFile(payload).get().use { zip ->
            for (entry in zip.entries.asSequence()) {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                require(++entries <= 150000 && entry.size in 0..remaining)
                remaining -= entry.size
                val name = entry.name.replace('\\', '/').trimEnd('/')
                require(name.isNotBlank() && !name.startsWith('/') && ".." !in name.split('/'))
                val file = File(stage, name)
                require(file.canonicalPath.startsWith(prefix))
                if (entry.isDirectory) {
                    check(file.isDirectory || file.mkdirs())
                    continue
                }
                file.parentFile!!.mkdirs()
                if (entry.isUnixSymlink) {
                    require(entry.size in 1..4096)
                    val link = zip.getUnixSymlink(entry)
                    require(!File(link).isAbsolute && File(file.parentFile, link).canonicalPath.startsWith(prefix))
                    Os.symlink(link, file.path)
                } else {
                    if (!include(name)) continue
                    if (entry.size > (1L shl 20) && stage.usableSpace < entry.size) throw DeckSpaceRequired()
                    check(file.createNewFile())
                    zip.getInputStream(entry).use { input ->
                        file.outputStream().use { out ->
                            var left = entry.size
                            while (left > 0) {
                                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                                val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                                check(n > 0)
                                out.write(buffer, 0, n)
                                left -= n
                            }
                            check(input.read() == -1)
                        }
                    }
                    if (name.startsWith("steamrtarm64/") || name.startsWith("linuxarm64/") ||
                        entry.unixMode and 73 != 0) check(file.setExecutable(true, true))
                }
            }
        }
    }
}
