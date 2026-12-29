package app.com.tmlpocket.feature.releases

import android.content.Context
import android.net.Uri
import android.os.Build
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
    internal const val STABLE_REPOSITORY = "FireworkSky/tML-Pocket-Launcher"
    internal const val PREVIEW_REPOSITORY = "Khuraie/tML-Pocket-Launcher"
    private const val CACHE_FILE = "channel-releases-cache.json"
    private const val CACHE_VERSION = 2
    private const val CACHE_TTL_MS = 20L * 60L * 1000L // 20 min disk cache
    private val activeExportDirs: MutableSet<File> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val revokedBlockRegex = Regex("revokedKeys[\"']?\\s*[:=]\\s*\\[([^\\]]*)\\]", RegexOption.IGNORE_CASE)
    private val quotedTokenRegex = Regex("[\"']([^\"']+)[\"']")

    internal fun isActiveExportFile(file: File): Boolean =
        activeExportDirs.any { dir -> file == dir || file.parentFile == dir }

    private data class CachedFeeds(
        val fetchedAtMs: Long,
        val stableReleases: JSONArray,
        val previewReleases: JSONArray,
    )

    private fun readCache(cacheFile: File): CachedFeeds? {
        if (!cacheFile.isFile) return null
        return runCatching {
            val cached = JSONObject(cacheFile.readText())
            if (cached.optInt("version") != CACHE_VERSION) return null
            CachedFeeds(
                fetchedAtMs = cached.optLong("fetchedAtMs", 0L),
                stableReleases = cached.getJSONArray("stableReleases"),
                previewReleases = cached.getJSONArray("previewReleases"),
            )
        }.getOrNull()
    }

    private fun fetchRepositoryReleases(repository: String): JSONArray {
        val url = URL("https://api.github.com/repos/$repository/releases?per_page=25")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher/${BuildConfig.VERSION_NAME}")
        try {
            val status = connection.responseCode
            check(status == 200) { "GitHub API HTTP $status" }
            val raw = connection.inputStream.bufferedReader().use { it.readText() }
            return JSONArray(raw)
        } finally {
            connection.disconnect()
        }
    }

    fun fetch(context: Context, forceRefresh: Boolean = false): ChannelReleasesCatalog {
        val cacheFile = File(context.cacheDir, CACHE_FILE)
        val now = System.currentTimeMillis()
        val isInferFlavor = context.packageName.endsWith(".infer")
        val isAntutuFlavor = context.packageName == "com.antutu.ABenchMark" || BuildConfig.ANTUTU_COMPAT
        val cached = readCache(cacheFile)
        if (!forceRefresh && cached != null && now - cached.fetchedAtMs in 0..CACHE_TTL_MS) {
            return applyCatalogRevocations(context, parseChannelCatalog(
                stableArray = cached.stableReleases,
                previewArray = cached.previewReleases,
                fromCache = true,
                fetchedAtMs = cached.fetchedAtMs,
                isInferFlavor = isInferFlavor,
                isAntutuFlavor = isAntutuFlavor,
            ))
        }

        val stableResult = runCatching { fetchRepositoryReleases(STABLE_REPOSITORY) }
        val previewResult = runCatching { fetchRepositoryReleases(PREVIEW_REPOSITORY) }

        if (stableResult.isFailure && previewResult.isFailure) {
            if (cached != null) {
                return applyCatalogRevocations(context, parseChannelCatalog(
                    stableArray = cached.stableReleases,
                    previewArray = cached.previewReleases,
                    fromCache = true,
                    fetchedAtMs = cached.fetchedAtMs,
                    isInferFlavor = isInferFlavor,
                    isAntutuFlavor = isAntutuFlavor,
                ))
            }
            throw previewResult.exceptionOrNull() ?: stableResult.exceptionOrNull()!!
        }

        val stableArray = stableResult.getOrNull() ?: cached?.stableReleases ?: JSONArray()
        val previewArray = previewResult.getOrNull() ?: cached?.previewReleases ?: JSONArray()
        val bothFresh = stableResult.isSuccess && previewResult.isSuccess

        if (bothFresh) {
            runCatching {
                val wrapper = JSONObject()
                    .put("version", CACHE_VERSION)
                    .put("fetchedAtMs", now)
                    .put("stableReleases", stableArray)
                    .put("previewReleases", previewArray)
                val tmp = File(context.cacheDir, "$CACHE_FILE.tmp")
                tmp.writeText(wrapper.toString())
                if (!tmp.renameTo(cacheFile)) {
                    tmp.copyTo(cacheFile, overwrite = true)
                    tmp.delete()
                }
            }
        }

        val usedCachedFallback = !bothFresh && cached != null
        return applyCatalogRevocations(context, parseChannelCatalog(
            stableArray = stableArray,
            previewArray = previewArray,
            fromCache = usedCachedFallback,
            fetchedAtMs = if (usedCachedFallback) cached.fetchedAtMs else now,
            isInferFlavor = isInferFlavor,
            isAntutuFlavor = isAntutuFlavor,
        ))
    }

    private fun applyCatalogRevocations(
        context: Context,
        catalog: ChannelReleasesCatalog,
    ): ChannelReleasesCatalog {
        PreviewKeyManager.applyRevocations(context, catalog.revokedKeyIds)
        return catalog
    }

    internal fun parseChannelCatalog(
        stableArray: JSONArray,
        previewArray: JSONArray,
        fromCache: Boolean,
        fetchedAtMs: Long,
        abis: List<String> = runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList()),
        isAntutuFlavor: Boolean = BuildConfig.ANTUTU_COMPAT,
        isInferFlavor: Boolean = false,
    ): ChannelReleasesCatalog {
        val stable = parseFeed(
            array = stableArray,
            repository = STABLE_REPOSITORY,
            expectPrerelease = false,
            abis = abis,
            isInferFlavor = isInferFlavor,
            isAntutuFlavor = isAntutuFlavor,
        )
        val preview = parseFeed(
            array = previewArray,
            repository = PREVIEW_REPOSITORY,
            expectPrerelease = true,
            abis = abis,
            isInferFlavor = isInferFlavor,
            isAntutuFlavor = isAntutuFlavor,
        )
        val revoked = linkedSetOf<String>()
        collectRevokedKeys(stableArray, revoked)
        collectRevokedKeys(previewArray, revoked)
        return ChannelReleasesCatalog(stable, preview, revoked, fromCache, fetchedAtMs)
    }

    internal fun parseReleasesArray(
        array: JSONArray,
        fromCache: Boolean,
        fetchedAtMs: Long,
        abis: List<String> = runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList()),
        isAntutuFlavor: Boolean = false,
        isInferFlavor: Boolean = false,
    ): ChannelReleasesCatalog {
        val stable = mutableListOf<ChannelRelease>()
        val preview = mutableListOf<ChannelRelease>()
        val revoked = linkedSetOf<String>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val tag = obj.stringOrEmpty("tag_name").trim()
            if (obj.optBoolean("draft") || tag.isEmpty()) continue
            val body = obj.stringOrEmpty("body")
            revoked += extractRevokedKeys(body)
            val isPre = obj.optBoolean("prerelease") || tag.contains("preview", ignoreCase = true)
            val repo = if (isPre) PREVIEW_REPOSITORY else STABLE_REPOSITORY
            val release = parseReleaseEntry(obj, repo, isPre, abis, isInferFlavor, isAntutuFlavor) ?: continue
            if (isPre) preview += release else stable += release
        }
        return ChannelReleasesCatalog(stable, preview, revoked, fromCache, fetchedAtMs)
    }

    private fun collectRevokedKeys(array: JSONArray, into: MutableSet<String>) {
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft")) continue
            val body = obj.stringOrEmpty("body")
            into += extractRevokedKeys(body)
        }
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

    private fun parseFeed(
        array: JSONArray,
        repository: String,
        expectPrerelease: Boolean,
        abis: List<String>,
        isInferFlavor: Boolean,
        isAntutuFlavor: Boolean,
    ): List<ChannelRelease> {
        val out = mutableListOf<ChannelRelease>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val tag = obj.stringOrEmpty("tag_name").trim()
            if (obj.optBoolean("draft") || tag.isEmpty()) continue
            val isPre = obj.optBoolean("prerelease") || tag.contains("preview", ignoreCase = true)
            if (isPre != expectPrerelease) continue
            parseReleaseEntry(obj, repository, isPre, abis, isInferFlavor, isAntutuFlavor)?.let(out::add)
        }
        return out
    }

    private fun parseReleaseEntry(
        obj: JSONObject,
        repository: String,
        isPrerelease: Boolean,
        abis: List<String>,
        isInferFlavor: Boolean,
        isAntutuFlavor: Boolean,
    ): ChannelRelease? {
        if (obj.optBoolean("draft")) return null
        val tag = obj.stringOrEmpty("tag_name").trim()
        if (tag.isEmpty()) return null
        val body = obj.stringOrEmpty("body")

        val asset = LauncherRelease.selectApkAsset(
            assets = obj.optJSONArray("assets"),
            abis = abis,
            isInferFlavor = isInferFlavor,
            isAntutuFlavor = isAntutuFlavor,
        )
        val apkName = asset?.stringOrEmpty("name")?.ifBlank { null }
        val apkUrl = asset?.stringOrEmpty("browser_download_url")?.ifBlank { null }
        val apkSize = asset?.optLong("size", 0L) ?: 0L

        return ChannelRelease(
            tag = tag,
            title = obj.stringOrEmpty("name").ifBlank { tag },
            isPrerelease = isPrerelease,
            publishedAt = obj.stringOrEmpty("published_at"),
            body = body,
            notes = formatNotes(body),
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = apkSize,
            htmlUrl = obj.stringOrEmpty("html_url").ifBlank { "https://github.com/$repository/releases/tag/$tag" },
        )
    }

    private fun JSONObject.stringOrEmpty(key: String): String =
        if (isNull(key)) "" else optString(key)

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
        val normalized = raw.trim().substringBefore('+').removePrefix("v").removePrefix("V")
        val dash = normalized.indexOf('-')
        return if (dash >= 0) {
            normalized.substring(0, dash) to normalized.substring(dash + 1)
        } else {
            normalized to ""
        }
    }

    private fun comparePrerelease(releasePre: String, installedPre: String): Int {
        val rNums = releasePre.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val iNums = installedPre.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
        val maxNums = maxOf(rNums.size, iNums.size)
        for (i in 0 until maxNums) {
            val diff = (rNums.getOrNull(i) ?: 0) - (iNums.getOrNull(i) ?: 0)
            if (diff != 0) return diff
        }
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
        val stageDir = File(File(context.cacheDir, "apk-updates-export"), "export-${System.nanoTime()}")
        activeExportDirs += stageDir
        val staged = File(stageDir, "export.apk")
        try {
            LauncherRelease.downloadApk(
                url = apkUrl,
                destFile = staged,
                onProgress = onProgress,
                isCancelled = { Thread.currentThread().isInterrupted },
            )
            val out = context.contentResolver.openOutputStream(targetUri)
                ?: throw IOException("无法写入所选文件位置")
            out.use { output ->
                staged.inputStream().use { input ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
                output.flush()
            }
        } finally {
            activeExportDirs -= stageDir
            runCatching { stageDir.deleteRecursively() }
        }
    }

    fun downloadApkToCacheFile(
        context: Context,
        apkUrl: String,
        fileName: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        val dir = File(context.cacheDir, "apk-updates")
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "update.apk" }
        val target = File(dir, safeName)
        return LauncherRelease.downloadApk(
            url = apkUrl,
            destFile = target,
            onProgress = onProgress,
            isCancelled = { Thread.currentThread().isInterrupted },
        )
    }
}
