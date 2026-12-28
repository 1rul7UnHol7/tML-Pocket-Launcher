package app.com.tmlpocket.feature.stores.deck

import app.com.tmlpocket.feature.releases.ResumableReleaseDownload
import app.com.tmlpocket.feature.releases.TmlRelease
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadError
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadException
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** A package hash identifies the same bytes across Valve mirrors. The downloader validates
 * the range, server validator, length and final digest before publishing a cache entry. */
internal class SteamTransfers(
    private val connect: (String) -> HttpURLConnection = { address ->
        (URL(address).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 12000
            readTimeout = 30000
            setRequestProperty("Accept-Encoding", "identity")
        }
    },
) {
    private val servers = listOf("client-update.steamstatic.com", "client-update.akamai.steamstatic.com",
        "client-update.fastly.steamstatic.com")

    private fun <T> mirrors(name: String, fetch: (String) -> T): T {
        var failure: IOException? = null
        for (server in servers) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            try {
                return fetch("https://$server/$name")
            } catch (error: IOException) {
                if (Thread.currentThread().isInterrupted || error is DownloadException && error.reason == DownloadError.STORAGE)
                    throw error
                failure = error
            }
        }
        throw requireNotNull(failure)
    }

    fun manifest(channel: String): SteamManifest = mirrors("steam_client_${channel}_linuxarm64") { address ->
        val connection = connect(address)
        try {
            if (connection.responseCode != 200) throw IOException("Steam manifest HTTP ${connection.responseCode}")
            val text = connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                        val n = reader.read(buffer)
                        if (n < 0) break
                        append(buffer, 0, n)
                        require(length <= 2_000_000) { "Steam manifest exceeds size limit" }
                    }
                }
            }
            try {
                SteamManifest.parse(channel, text)
            } catch (error: IllegalArgumentException) {
                throw DownloadException(DownloadError.VALIDATION, "Invalid Steam manifest", cause = error)
            }
        } finally {
            connection.disconnect()
        }
    }

    fun cached(file: File, part: SteamPackage) =
        Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() == part.size && file.matchesSteamHash(part.hash)

    fun fetch(cache: File, part: SteamPackage, progress: (Long, Long) -> Unit): File {
        val payload = File(cache, part.hash)
        if (cached(payload, part)) return payload
        val key = "steam-${part.hash}"
        for (suffix in listOf(".part", ".json", ".json.tmp")) {
            check(!Files.isSymbolicLink(File(cache, "tml-$key$suffix").toPath()))
        }
        val received = File(cache, "tml-$key.part").length().coerceAtMost(part.size)
        if (cache.usableSpace < part.size - received + (8L shl 20)) throw DeckSpaceRequired()
        val release = TmlRelease(1, key, part.name, false, "https://${servers.first()}/${part.file}",
            part.size, "sha256:${part.hash}")
        val verified = mirrors(part.file) { address ->
            ResumableReleaseDownload(release, key, cache, { connect(address) },
                { Thread.currentThread().isInterrupted }, progress).download()
        }
        Files.move(verified.toPath(), payload.toPath(), ATOMIC_MOVE)
        return payload
    }
}
