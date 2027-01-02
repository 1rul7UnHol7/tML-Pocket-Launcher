package app.com.tmlpocket.feature.releases

import java.io.File
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

internal enum class ReleaseRelation { CURRENT, NEWER, OLDER }

internal object LauncherRelease {
    const val STABLE_REPOSITORY = "FireworkSky/tML-Pocket-Launcher"
    const val PREVIEW_REPOSITORY = "Khuraie/tML-Pocket-Launcher"
    const val STABLE_RELEASES_PAGE = "https://github.com/$STABLE_REPOSITORY/releases/latest"
    const val PREVIEW_RELEASES_PAGE = "https://github.com/$PREVIEW_REPOSITORY/releases"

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

    private const val MAX_API_RESPONSE_BYTES = 4 * 1024 * 1024

    private fun readBoundedUtf8(input: java.io.InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        input.use { stream ->
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw java.io.IOException("GitHub API response too large")
                out.write(buf, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun latest(
        packageName: String = "",
        supportedAbis: List<String> = emptyList(),
        isPreview: Boolean = false,
        isAntutuFlavor: Boolean = packageName == "com.antutu.ABenchMark",
    ): JSONObject {
        val url = URL(releaseApiUrl(isPreview))
        val connection = url.openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 8000
        connection.readTimeout = 12000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher")
        try {
            val status = connection.responseCode
            check(status == 200) { "GitHub HTTP $status" }
            val body = readBoundedUtf8(connection.inputStream, MAX_API_RESPONSE_BYTES)
            val isInferFlavor = packageName.endsWith(".infer")
            return parseReleaseResponse(body, isPreview, supportedAbis, isInferFlavor, isAntutuFlavor)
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
            selectLatestPrerelease(JSONArray(body)) ?: error("No preview release found")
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
            if (best == null || relationToInstalled(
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

    internal fun isNewerRelease(
        remoteTag: String,
        currentVersion: String,
        isPrerelease: Boolean = false,
        installedIsPreview: Boolean = false,
    ): Boolean =
        relationToInstalled(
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

    internal fun verifyDownloadedApk(file: File, expectedBytes: Long = -1L) {
        val size = if (file.isFile) file.length() else -1L
        check(size > 1024L && (expectedBytes <= 0L || size == expectedBytes)) {
            "Downloaded APK failed verification. Please retry."
        }
        val header = ByteArray(4)
        val readHeader = file.inputStream().use { it.read(header) }
        val validZipHeader = readHeader == 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
        check(validZipHeader) { "Downloaded APK failed verification. Please retry." }
        val hasManifest = runCatching {
            ZipFile(file).use { zip -> zip.getEntry("AndroidManifest.xml") != null }
        }.getOrDefault(false)
        check(hasManifest) { "Downloaded APK failed verification. Please retry." }
    }

    fun downloadApk(
        url: String,
        destFile: File,
        onProgress: (doneBytes: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean,
        expectedBytes: Long = -1L,
    ): File {
        require(url.startsWith("https://", ignoreCase = true)) { "Invalid APK download URL" }
        val parent = destFile.parentFile ?: error("Missing update directory")
        parent.mkdirs()
        val partFile = File(parent, "${destFile.name}.${UUID.randomUUID()}.part")

        var currentUrl = url
        var conn: HttpURLConnection? = null
        try {
            var redirects = 0
            while (true) {
                if (isCancelled()) throw InterruptedIOException("Cancelled")
                val next = URL(currentUrl).openConnection() as HttpURLConnection
                next.connectTimeout = 12_000
                next.readTimeout = 20_000
                next.instanceFollowRedirects = false
                next.setRequestProperty("User-Agent", "tML-Pocket-Launcher")
                next.setRequestProperty("Accept", "application/octet-stream")
                next.setRequestProperty("Accept-Encoding", "identity")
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

            val activeConn = checkNotNull(conn)
            val total = activeConn.contentLengthLong
            val effectiveTotal = if (total > 0L) total else expectedBytes
            var done = 0L
            var lastEmitNs = 0L
            val buf = ByteArray(32 * 1024)
            activeConn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        if (isCancelled()) throw InterruptedIOException("Cancelled")
                        val n = input.read(buf)
                        if (n == -1) break
                        output.write(buf, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - lastEmitNs >= 80_000_000L) {
                            lastEmitNs = now
                            onProgress(done, effectiveTotal)
                        }
                    }
                    output.flush()
                }
            }
            if (isCancelled()) throw InterruptedIOException("Cancelled")
            if (total > 0L) {
                check(done == total) { "Downloaded APK failed verification. Please retry." }
            }
            verifyDownloadedApk(partFile, expectedBytes = effectiveTotal)
            onProgress(done, if (effectiveTotal > 0L) effectiveTotal else done)

            if (!partFile.renameTo(destFile)) {
                Files.move(partFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            check(destFile.isFile) { "Downloaded APK failed verification. Please retry." }
            // Clean up superseded cached update APKs only after the new APK succeeds.
            parent.listFiles()?.forEach { existing ->
                if (existing.isFile && existing != destFile && !existing.name.endsWith(".part")) {
                    existing.delete()
                }
            }
            return destFile
        } catch (t: Throwable) {
            partFile.delete()
            throw t
        } finally {
            conn?.disconnect()
        }
    }
}
