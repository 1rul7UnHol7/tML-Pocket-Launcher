package app.com.tmlpocket.feature.releases

import android.os.Build
import app.com.tmlpocket.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

internal object LauncherRelease {
    const val STABLE_REPOSITORY = "FireworkSky/tML-Pocket-Launcher"
    const val PREVIEW_REPOSITORY = "Khuraie/tML-Pocket-Launcher"
    const val STABLE_RELEASES_PAGE = "https://github.com/$STABLE_REPOSITORY/releases/latest"
    const val PREVIEW_RELEASES_PAGE = "https://github.com/$PREVIEW_REPOSITORY/releases"

    val REPOSITORY: String
        get() = repositoryFor(BuildConfig.IS_PREVIEW)

    val RELEASES_PAGE: String
        get() = releasesPageFor(BuildConfig.IS_PREVIEW)

    internal fun repositoryFor(isPreview: Boolean): String =
        if (isPreview) PREVIEW_REPOSITORY else STABLE_REPOSITORY

    internal fun releasesPageFor(isPreview: Boolean): String =
        if (isPreview) PREVIEW_RELEASES_PAGE else STABLE_RELEASES_PAGE

    internal fun releaseApiUrl(isPreview: Boolean): String {
        val repo = repositoryFor(isPreview)
        return if (isPreview) {
            "https://api.github.com/repos/$repo/releases?per_page=25"
        } else {
            "https://api.github.com/repos/$repo/releases/latest"
        }
    }

    fun latest(
        packageName: String = "",
        isPreview: Boolean = BuildConfig.IS_PREVIEW,
    ): JSONObject {
        val url = URL(releaseApiUrl(isPreview))
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 12000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher")
        try {
            val status = connection.responseCode
            check(status == 200) { "GitHub HTTP $status" }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val abis = runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())
            val isInferFlavor = packageName.endsWith(".infer")
            val isAntutuFlavor = packageName == "com.antutu.ABenchMark" || BuildConfig.ANTUTU_COMPAT
            return parseReleaseResponse(body, isPreview, abis, isInferFlavor, isAntutuFlavor)
        } finally {
            connection.disconnect()
        }
    }

    internal fun parseReleaseResponse(
        body: String,
        isPreview: Boolean,
        abis: List<String>,
        isInferFlavor: Boolean,
        isAntutuFlavor: Boolean = false,
    ): JSONObject {
        val repo = repositoryFor(isPreview)
        val release = if (isPreview) {
            selectLatestPrerelease(JSONArray(body)) ?: error("未找到可用的预览版发布")
        } else {
            JSONObject(body).also {
                check(!it.optBoolean("draft") && !it.optBoolean("prerelease"))
            }
        }
        val tag = release.stringOrEmpty("tag_name").trim()
        check(tag.isNotEmpty()) { "Missing release tag" }
        val htmlUrl = release.stringOrEmpty("html_url").ifBlank { "https://github.com/$repo/releases/tag/$tag" }
        val asset = selectApkAsset(release.optJSONArray("assets"), abis, isInferFlavor, isAntutuFlavor)
        return JSONObject()
            .put("tag", tag)
            .put("title", release.stringOrEmpty("name").ifBlank { tag })
            .put("notes", release.stringOrEmpty("body"))
            .put("publishedAt", release.stringOrEmpty("published_at"))
            .put("htmlUrl", htmlUrl)
            .put("prerelease", release.optBoolean("prerelease"))
            .put("apkUrl", asset?.stringOrEmpty("browser_download_url").orEmpty())
            .put("apkName", asset?.stringOrEmpty("name").orEmpty())
            .put("apkSize", asset?.optLong("size", -1L) ?: -1L)
    }

    internal fun selectLatestPrerelease(releases: JSONArray): JSONObject? {
        var best: JSONObject? = null
        var bestTag: String? = null
        for (i in 0 until releases.length()) {
            val item = releases.optJSONObject(i) ?: continue
            if (item.optBoolean("draft")) continue
            if (!item.optBoolean("prerelease")) continue
            val tag = item.stringOrEmpty("tag_name").trim()
            if (tag.isEmpty()) continue
            if (best == null || ChannelReleaseRepository.relationToInstalled(
                    releaseTag = tag,
                    isPrerelease = true,
                    installedVersion = bestTag!!,
                    installedIsPreview = true,
                ) == ReleaseRelation.NEWER
            ) {
                best = item
                bestTag = tag
            }
        }
        return best
    }

    private fun JSONObject.stringOrEmpty(key: String): String =
        if (isNull(key)) "" else optString(key)

    internal fun isNewerRelease(
        remoteTag: String,
        currentVersion: String,
        isPrerelease: Boolean = BuildConfig.IS_PREVIEW,
        installedIsPreview: Boolean = BuildConfig.IS_PREVIEW,
    ): Boolean =
        ChannelReleaseRepository.relationToInstalled(
            releaseTag = remoteTag.trim().substringBefore('+'),
            isPrerelease = isPrerelease,
            installedVersion = currentVersion.trim().substringBefore('+'),
            installedIsPreview = installedIsPreview,
        ) == ReleaseRelation.NEWER


    internal fun selectApkAsset(
        assets: JSONArray?,
        abis: List<String>,
        isInferFlavor: Boolean,
        isAntutuFlavor: Boolean = false,
    ): JSONObject? {
        if (assets == null || assets.length() == 0) return null
        val primaryAbi = abis.firstOrNull().orEmpty().lowercase()
        val wantsArm64 = primaryAbi.contains("arm64") || abis.any { it.equals("arm64-v8a", ignoreCase = true) }
        val wantsArm32 = !wantsArm64 && abis.any { it.equals("armeabi-v7a", ignoreCase = true) }

        var best: JSONObject? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val name = item.optString("name")
            val dlUrl = item.optString("browser_download_url")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (!dlUrl.startsWith("https://", ignoreCase = true)) continue
            val lower = name.lowercase()

            var score = 0
            val hasArm64 = "arm64" in lower || "aarch64" in lower
            val hasArm32 = "armeabi" in lower || "armv7" in lower || "arm32" in lower
            val hasX86 = "x86" in lower
            val isUniversal = "universal" in lower || (!hasArm64 && !hasArm32 && !hasX86)

            score += when {
                wantsArm64 && hasArm64 -> 120
                wantsArm32 && hasArm32 -> 120
                isUniversal -> 40
                wantsArm64 && hasArm32 -> 10
                hasX86 && !primaryAbi.contains("x86") -> -200
                else -> -80
            }

            val isInferAsset = "infer" in lower || "tester" in lower
            score += if (isInferFlavor == isInferAsset) 40 else -15
            val isAntutuAsset = "antutu" in lower
            score += if (isAntutuFlavor == isAntutuAsset) 40 else -15
            if ("release" in lower) score += 10
            if ("debug" in lower) score -= 25

            if (score > bestScore) {
                bestScore = score
                best = item
            }
        }
        return best
    }

    fun downloadApk(
        url: String,
        destFile: File,
        onProgress: (doneBytes: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean,
    ): File {
        require(url.startsWith("https://", ignoreCase = true)) { "Invalid APK download URL" }
        val parent = destFile.parentFile ?: error("Missing update directory")
        parent.mkdirs()
        // Clean up older cached update APKs before downloading a fresh one.
        parent.listFiles()?.forEach { existing ->
            if (existing.isFile && existing != destFile) existing.delete()
        }
        val partFile = File(parent, "${destFile.name}.part")
        if (partFile.exists()) partFile.delete()

        var currentUrl = url
        var conn: HttpURLConnection? = null
        try {
            var redirects = 0
            while (true) {
                if (isCancelled()) throw InterruptedIOException("已取消")
                val next = URL(currentUrl).openConnection() as HttpURLConnection
                next.connectTimeout = 12_000
                next.readTimeout = 20_000
                next.instanceFollowRedirects = false
                next.setRequestProperty("User-Agent", "tML-Pocket-Launcher")
                next.setRequestProperty("Accept", "application/octet-stream")
                val code = next.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = next.getHeaderField("Location").orEmpty()
                    next.disconnect()
                    require(loc.isNotBlank() && redirects < 8) { "Too many redirects" }
                    val resolved = URL(URL(currentUrl), loc).toString()
                    require(resolved.startsWith("https://", ignoreCase = true)) { "Insecure redirect" }
                    currentUrl = resolved
                    redirects++
                    continue
                }
                check(code == 200) { "GitHub HTTP $code" }
                conn = next
                break
            }

            val activeConn = conn!!
            val total = activeConn.contentLengthLong
            var done = 0L
            var lastEmitNs = 0L
            val buf = ByteArray(32 * 1024)
            activeConn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        if (isCancelled()) throw InterruptedIOException("已取消")
                        val n = input.read(buf)
                        if (n == -1) break
                        output.write(buf, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - lastEmitNs >= 80_000_000L) {
                            lastEmitNs = now
                            onProgress(done, total)
                        }
                    }
                    output.flush()
                }
            }
            onProgress(done, if (total > 0L) total else done)

            // Verify APK ZIP magic header ("PK\x03\x04") and reasonable non-empty size.
            val header = ByteArray(4)
            val readHeader = partFile.inputStream().use { it.read(header) }
            val validZip = readHeader == 4 &&
                header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
            check(validZip && partFile.length() > 1024L) { "安装包校验失败，请重试下载。" }

            if (destFile.exists()) destFile.delete()
            check(partFile.renameTo(destFile)) { "安装包校验失败，请重试下载。" }
            return destFile
        } catch (t: Throwable) {
            partFile.delete()
            throw t
        } finally {
            conn?.disconnect()
        }
    }
}
