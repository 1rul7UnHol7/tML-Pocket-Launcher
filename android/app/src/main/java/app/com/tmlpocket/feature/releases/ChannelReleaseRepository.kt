package app.com.tmlpocket.feature.releases

import android.content.Context
import android.net.Uri
import app.com.tmlpocket.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

internal enum class ReleaseRelation { CURRENT, NEWER, OLDER }

internal data class ChannelRelease(
    val tag: String,
    val title: String,
    val isPrerelease: Boolean,
    val publishedAt: String,
    val body: String,
    val notes: List<String>,
    val apkName: String?,
    val apkUrl: String?,
    val apkSizeBytes: Long,
    val htmlUrl: String,
) {
    val shortDate: String
        get() = publishedAt.take(10)
}

internal data class ChannelReleasesCatalog(
    val stable: List<ChannelRelease>,
    val preview: List<ChannelRelease>,
    val revokedKeyIds: Set<String>,
    val fromCache: Boolean,
    val fetchedAtMs: Long,
)

internal object ChannelReleaseRepository {
    private const val REPOSITORY = "Khuraie/tML-Pocket-Launcher"
    private const val CACHE_FILE = "channel-releases-cache.json"
    private const val CACHE_TTL_MS = 20L * 60L * 1000L // 20 min disk cache

    private val revokedBlockRegex = Regex("revokedKeys[\"']?\\s*[:=]\\s*\\[([^\\]]*)\\]", RegexOption.IGNORE_CASE)
    private val quotedTokenRegex = Regex("[\"']([^\"']+)[\"']")

    fun fetch(context: Context, forceRefresh: Boolean = false): ChannelReleasesCatalog {
        val cacheFile = File(context.cacheDir, CACHE_FILE)
        val now = System.currentTimeMillis()
        if (!forceRefresh && cacheFile.isFile) {
            runCatching {
                val cached = JSONObject(cacheFile.readText())
                val fetchedAt = cached.optLong("fetchedAtMs", 0L)
                if (now - fetchedAt in 0..CACHE_TTL_MS) {
                    val catalog = parseReleasesArray(cached.getJSONArray("releases"), fromCache = true, fetchedAtMs = fetchedAt)
                    PreviewKeyManager.applyRevocations(context, catalog.revokedKeyIds)
                    return catalog
                }
            }
        }

        return try {
            val url = URL("https://api.github.com/repos/$REPOSITORY/releases?per_page=25")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher/${BuildConfig.VERSION_NAME}")
            try {
                val status = connection.responseCode
                check(status == 200) { "GitHub API HTTP $status" }
                val raw = connection.inputStream.bufferedReader().use { it.readText() }
                val array = JSONArray(raw)
                runCatching {
                    val wrapper = JSONObject().put("fetchedAtMs", now).put("releases", array)
                    val tmp = File(context.cacheDir, "$CACHE_FILE.tmp")
                    tmp.writeText(wrapper.toString())
                    tmp.renameTo(cacheFile)
                }
                val catalog = parseReleasesArray(array, fromCache = false, fetchedAtMs = now)
                PreviewKeyManager.applyRevocations(context, catalog.revokedKeyIds)
                catalog
            } finally {
                connection.disconnect()
            }
        } catch (err: Throwable) {
            if (cacheFile.isFile) {
                runCatching {
                    val cached = JSONObject(cacheFile.readText())
                    val catalog = parseReleasesArray(
                        cached.getJSONArray("releases"),
                        fromCache = true,
                        fetchedAtMs = cached.optLong("fetchedAtMs", now),
                    )
                    PreviewKeyManager.applyRevocations(context, catalog.revokedKeyIds)
                    return catalog
                }
            }
            throw err
        }
    }

    internal fun parseReleasesArray(array: JSONArray, fromCache: Boolean, fetchedAtMs: Long): ChannelReleasesCatalog {
        val stable = mutableListOf<ChannelRelease>()
        val preview = mutableListOf<ChannelRelease>()
        val revoked = linkedSetOf<String>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft")) continue
            val tag = obj.optString("tag_name").trim()
            if (tag.isEmpty()) continue
            val isPre = obj.optBoolean("prerelease") || tag.contains("preview", ignoreCase = true)
            val body = obj.optString("body")
            revoked += extractRevokedKeys(body)

            var apkName: String? = null
            var apkUrl: String? = null
            var apkSize = 0L
            val assets = obj.optJSONArray("assets")
            if (assets != null) {
                for (a in 0 until assets.length()) {
                    val asset = assets.optJSONObject(a) ?: continue
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        val prefersArm64 = name.contains("arm64", ignoreCase = true)
                        if (apkUrl == null || prefersArm64) {
                            apkName = name
                            apkUrl = asset.optString("browser_download_url")
                            apkSize = asset.optLong("size", 0L)
                            if (prefersArm64) break
                        }
                    }
                }
            }

            val release = ChannelRelease(
                tag = tag,
                title = obj.optString("name", tag).ifBlank { tag },
                isPrerelease = isPre,
                publishedAt = obj.optString("published_at"),
                body = body,
                notes = formatNotes(body),
                apkName = apkName,
                apkUrl = apkUrl,
                apkSizeBytes = apkSize,
                htmlUrl = obj.optString("html_url", "https://github.com/$REPOSITORY/releases/tag/$tag"),
            )
            if (isPre) preview += release else stable += release
        }
        return ChannelReleasesCatalog(stable, preview, revoked, fromCache, fetchedAtMs)
    }

    internal fun extractRevokedKeys(body: String): Set<String> {
        val found = linkedSetOf<String>()
        for (match in revokedBlockRegex.findAll(body)) {
            val inside = match.groupValues[1]
            for (tok in quotedTokenRegex.findAll(inside)) {
                val id = tok.groupValues[1].trim()
                if (id.isNotEmpty()) found += id
            }
        }
        return found
    }

    private fun formatNotes(body: String): List<String> =
        body.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("<!--") && !it.contains("revokedKeys", ignoreCase = true) }
            .map { line -> line.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim() }
            .filter { it.isNotEmpty() }
            .take(40)
            .toList()

    fun relationToInstalled(release: ChannelRelease): ReleaseRelation =
        relationToInstalled(
            releaseTag = release.tag,
            isPrerelease = release.isPrerelease,
            installedVersion = BuildConfig.VERSION_NAME,
            installedIsPreview = BuildConfig.IS_PREVIEW,
        )

    internal fun relationToInstalled(
        releaseTag: String,
        isPrerelease: Boolean,
        installedVersion: String,
        installedIsPreview: Boolean,
    ): ReleaseRelation {
        val (releaseBase, releasePre) = splitVersionTag(releaseTag)
        val (installedBase, installedPre) = splitVersionTag(installedVersion)
        val cmp = compareSemver(releaseBase, installedBase)
        return when {
            cmp > 0 -> ReleaseRelation.NEWER
            cmp < 0 -> ReleaseRelation.OLDER
            isPrerelease != installedIsPreview -> ReleaseRelation.NEWER // Different channel, side-by-side install
            !isPrerelease -> ReleaseRelation.CURRENT
            else -> {
                val preCmp = comparePrerelease(releasePre, installedPre)
                when {
                    preCmp > 0 -> ReleaseRelation.NEWER
                    preCmp < 0 -> ReleaseRelation.OLDER
                    else -> ReleaseRelation.CURRENT
                }
            }
        }
    }

    private fun splitVersionTag(raw: String): Pair<String, String> {
        val normalized = raw.trim().removePrefix("v").removePrefix("V")
        val dash = normalized.indexOf('-')
        return if (dash >= 0) {
            normalized.substring(0, dash) to normalized.substring(dash + 1)
        } else {
            normalized to ""
        }
    }

    private fun parsePrereleaseNumber(pre: String): Int {
        if (pre.isEmpty()) return 0
        val tokens = pre.split('.', '-', '_')
        for (i in tokens.lastIndex downTo 0) {
            val n = tokens[i].toIntOrNull()
            if (n != null) return n
        }
        return 0
    }

    private fun comparePrerelease(releasePre: String, installedPre: String): Int {
        val revDiff = parsePrereleaseNumber(releasePre) - parsePrereleaseNumber(installedPre)
        if (revDiff != 0) return revDiff
        if (releasePre.isNotEmpty() && installedPre.isNotEmpty()) {
            return releasePre.compareTo(installedPre, ignoreCase = true)
        }
        return 0
    }

    private fun compareSemver(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val diff = (pa.getOrNull(i) ?: 0) - (pb.getOrNull(i) ?: 0)
            if (diff != 0) return diff
        }
        return 0
    }

    fun downloadApkToUri(
        context: Context,
        apkUrl: String,
        targetUri: Uri,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ) {
        var currentUrl = apkUrl
        var redirects = 0
        var connection: HttpURLConnection
        while (true) {
            connection = URL(currentUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher/${BuildConfig.VERSION_NAME}")
            val code = connection.responseCode
            if (code in 301..308 && redirects < 5) {
                val loc = connection.getHeaderField("Location") ?: throw IOException("Redirect without Location")
                connection.disconnect()
                currentUrl = loc
                redirects++
                continue
            }
            if (code != 200) {
                connection.disconnect()
                throw IOException("Download HTTP $code")
            }
            break
        }
        try {
            val total = connection.contentLengthLong
            val out = context.contentResolver.openOutputStream(targetUri)
                ?: throw IOException("无法写入所选文件位置")
            out.use { output ->
                connection.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        copied += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 120L || (total > 0 && copied >= total)) {
                            lastReport = now
                            onProgress(copied, total)
                        }
                    }
                    onProgress(copied, if (total > 0) total else copied)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    fun downloadApkToCacheFile(
        context: Context,
        apkUrl: String,
        fileName: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        val dir = File(context.cacheDir, "apk-updates").apply { mkdirs() }
        // Clean stale cached APKs so cache doesn't grow unbounded
        dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "update.apk" }
        val target = File(dir, safeName)
        val tmp = File(dir, "$safeName.tmp")
        var currentUrl = apkUrl
        var redirects = 0
        var connection: HttpURLConnection
        while (true) {
            connection = URL(currentUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher/${BuildConfig.VERSION_NAME}")
            val code = connection.responseCode
            if (code in 301..308 && redirects < 5) {
                val loc = connection.getHeaderField("Location") ?: throw IOException("Redirect without Location")
                connection.disconnect()
                currentUrl = loc
                redirects++
                continue
            }
            if (code != 200) {
                connection.disconnect()
                throw IOException("Download HTTP $code")
            }
            break
        }
        try {
            val total = connection.contentLengthLong
            tmp.outputStream().use { output ->
                connection.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        copied += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 120L || (total > 0 && copied >= total)) {
                            lastReport = now
                            onProgress(copied, total)
                        }
                    }
                    onProgress(copied, if (total > 0) total else copied)
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return target
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            throw t
        } finally {
            connection.disconnect()
        }
    }
}
