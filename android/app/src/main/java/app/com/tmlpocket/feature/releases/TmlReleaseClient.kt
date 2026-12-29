package app.com.tmlpocket.feature.releases

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** Regional release metadata and downloads. No Android dependencies; connections are injectable for tests. */
class TmlReleaseClient(
    val source: TmlReleaseSource = TmlReleaseSource.GITHUB,
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) {
    fun releases(page: Int, cancelled: () -> Boolean = { false }): TmlReleasePage {
        require(page > 0)
        return parsePage(readCatalog("${source.catalog}?per_page=$PAGE_SIZE&page=$page", cancelled))
    }

    fun giteeWebCatalog(cancelled: () -> Boolean): TmlReleasePage {
        require(source == TmlReleaseSource.GITEE)
        val body = readCatalog(GITEE_RELEASES, cancelled, "text/html")
        val items = giteeLinks.findAll(body).map { it.groupValues[1] }.distinct().mapNotNull { tag ->
            val parts = tag.drop(1).split('.').map { it.toLong() }
            val id = parts.fold(0L) { key, part -> key * 1000 + part }
            val known = verifiedGiteeReleases().firstOrNull { it.tag == tag }
            known ?: TmlRelease(id, tag, tag, parts[2] == 2L, "$GITEE_RELEASES/download/$tag/tModLoader.zip", -1L, null)
        }.toList()
        if (items.isEmpty()) throw IOException("The Gitee releases page lists no downloadable tModLoader ZIPs.")
        return TmlReleasePage(items, false)
    }

    fun release(id: Long, cancelled: () -> Boolean = { false }): TmlRelease {
        require(id > 0)
        val body = readCatalog("${source.catalog}/$id", cancelled)
        return parsePage(JSONArray().put(JSONObject(body)).toString()).releases
            .firstOrNull { it.id == id } ?: throw IOException("This release has no tModLoader ZIP.")
    }

    private fun readCatalog(address: String, cancelled: () -> Boolean, accept: String = "application/json"): String {
        checkCancelled(cancelled)
        val connection = connection(address).apply { setRequestProperty("Accept", accept) }
        try {
            checkResponse(connection)
            val body = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    checkCancelled(cancelled)
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 4 * 1024 * 1024) throw IOException("The version list is too large.")
                    output.write(buffer, 0, count)
                }
                output.toString("UTF-8")
            }
            checkCancelled(cancelled)
            return body
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Pass a persistent directory to keep resumable bytes across process death.
     * The returned verified ZIP belongs to the caller, which deletes it after import.
     * Cancellation throws InterruptedIOException and retains the cached partial.
     */
    fun download(
        release: TmlRelease,
        cacheDir: File,
        cancelled: () -> Boolean = { false },
        progress: (Long, Long) -> Unit = { _, _ -> }
    ): File = ResumableReleaseDownload(release, source.key(release.id), cacheDir, ::connection, cancelled, progress).download()

    enum class DownloadError { HTTP, NETWORK, STORAGE, VALIDATION, DIGEST }

    class DownloadException(
        val reason: DownloadError,
        message: String,
        val httpStatus: Int? = null,
        cause: Throwable? = null
    ) : IOException(message, cause)

    internal fun connection(address: String): HttpURLConnection {
        val url = URL(address)
        if (url.protocol != "https") throw IOException("Release downloads require HTTPS.")
        return connect(url).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "tModLoader-Mobile-Launcher")
            setRequestProperty("Accept-Encoding", "identity")
        }
    }

    private fun checkResponse(connection: HttpURLConnection) {
        val code = connection.responseCode
        if (connection.url.protocol != "https") throw IOException("Blocked a redirect to a non-HTTPS URL.")
        if (code == 403 || code == 429) throw IOException("${source.label} is rate-limiting requests. Try again later or import a local ZIP.")
        if (code !in 200..299) throw IOException("${source.label} request failed (HTTP $code). Try again.")
    }

    companion object {
        const val PAGE_SIZE = 30
        private const val GITEE_RELEASES = "https://gitee.com/daohei/t-mod-loader-mobile/releases"
        private val giteeLinks = Regex("""href=["']/daohei/t-mod-loader-mobile/releases/download/(v[0-9]{4}(?:\.[0-9]{1,3}){3})/tModLoader\.zip["']""")

        fun verifiedGiteeReleases(): List<TmlRelease> = listOf(
            TmlRelease(2026010003001L, "v2026.10.3.1", "v2026.10.3.1", false,
                "$GITEE_RELEASES/download/v2026.10.3.1/tModLoader.zip", 61168136L,
                "sha256:dea9c28d015997e2f6f4222f29112cf62d456d3be183b088421ef00bf30fd7d4"),
            TmlRelease(2026010003000L, "v2026.10.3.0", "v2026.10.3.0", false,
                "$GITEE_RELEASES/download/v2026.10.3.0/tModLoader.zip", 61167557L,
                "sha256:d8b67ede131ab6e1d437fb3d3e7599044791f65ae752ebfdc5972bcf584709b3"),
            TmlReleaseSource.GITEE.defaultRelease(),
        )

        fun parsePage(body: String): TmlReleasePage {
            val array = JSONArray(body)
            val releases = mutableListOf<TmlRelease>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optBoolean("draft", false)) continue
                val assets = item.optJSONArray("assets") ?: continue
                for (a in 0 until assets.length()) {
                    val asset = assets.optJSONObject(a) ?: continue
                    if (asset.optString("name") != "tModLoader.zip") continue
                    val url = asset.optString("browser_download_url")
                    val tag = item.optString("tag_name")
                    if (tag.isBlank() || !url.startsWith("https://")) continue
                    releases += TmlRelease(
                        item.optLong("id"), tag, item.optString("name").ifBlank { tag },
                        item.optBoolean("prerelease", false), url,
                        if (tag == TmlReleaseSource.DEFAULT_TAG) TmlReleaseSource.DEFAULT_SIZE else asset.optLong("size", -1),
                        if (tag == TmlReleaseSource.DEFAULT_TAG) TmlReleaseSource.DEFAULT_DIGEST
                        else if (asset.isNull("digest")) null else asset.optString("digest").takeIf { it.isNotBlank() },
                        publishedAt = if (item.isNull("published_at")) "" else item.optString("published_at"),
                    )
                    break
                }
            }
            return TmlReleasePage(releases, array.length() == PAGE_SIZE)
        }

        private fun checkCancelled(cancelled: () -> Boolean) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw InterruptedIOException("Cancelled")
        }
    }
}
