package app.com.tmlpocket.feature.stores.deck

import app.com.tmlpocket.feature.releases.TmlRelease
import app.com.tmlpocket.feature.releases.TmlReleaseClient
import app.com.tmlpocket.feature.releases.TmlReleaseSource
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Called under the Gamescope install lock, only after checking the installed root. */
internal class DeckRuntimeArchive(
    private val cache: File,
    private val size: Long = 48_275_944L,
    private val hash: String = SHA256,
    private val clientForDownload: () -> TmlReleaseClient,
) {
    fun open(report: (Long, Long) -> Unit): InputStream {
        check(cache.mkdirs() || Files.isDirectory(cache.toPath(), NOFOLLOW_LINKS))
        // A process killed during extraction can leave the verified handoff in this private cache.
        for (archive in cache.listFiles().orEmpty()) {
            if (!archive.name.startsWith("tml-") || archive.extension != "zip") continue
            if (Files.isRegularFile(archive.toPath(), NOFOLLOW_LINKS) &&
                archive.length() == size && archive.matchesSteamHash(hash)) {
                return archive.inputStream()
            }
            Files.delete(archive.toPath())
        }
        // Resolve again on retry. The client keeps separate partial files for each mirror.
        val client = clientForDownload()
        val repository = when (client.source) {
            TmlReleaseSource.GITEE -> "https://gitee.com/daohei/SteamARM64"
            TmlReleaseSource.GITHUB -> "https://github.com/FireworkSky/SteamARM64"
        }
        val release = TmlRelease(
            1, TAG, "Linux ARM64", false,
            "$repository/releases/download/$TAG/gamescope-${hash.take(16)}.tar.xz", size, "sha256:$hash",
        )
        report(0, size)
        var next = 1L shl 20
        val archive = client.download(release, cache, { Thread.currentThread().isInterrupted }) { done, total ->
            if (done >= next || done == total) {
                report(done, total)
                next = done + (1L shl 20)
            }
        }
        return archive.inputStream()
    }

    fun clear() {
        if (!Files.isDirectory(cache.toPath(), NOFOLLOW_LINKS)) return
        cache.listFiles()?.filter { it.name.startsWith("tml-") }?.forEach { it.delete() }
        cache.delete()
    }

    companion object {
        const val SHA256 = "7b177bb52f5d44c2fc6a8281e53704cf66a5e63717a063bc1dba836ff99b4828"
        private const val TAG = "runtime-v1"
    }
}
