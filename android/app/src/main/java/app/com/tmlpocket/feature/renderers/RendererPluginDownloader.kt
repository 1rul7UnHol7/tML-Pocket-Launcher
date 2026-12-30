package app.com.tmlpocket.feature.renderers

import android.content.Context
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class RemoteRendererPlugin(
    val id: String,
    val name: String,
    val packageName: String,
    val assetName: String,
    val tag: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val sha256: String?,
    val note: String,
)

class RendererPluginDownloader(
    private val context: Context? = null,
    private val packagesDirectory: File = File(
        requireNotNull(context) { "context or packagesDirectory is required" }.filesDir,
        DownloadedRendererPluginPackageSource.PACKAGES_DIR_NAME,
    ),
    private val cacheFile: File = File(
        requireNotNull(context) { "context or cacheFile is required" }.cacheDir,
        "renderer-plugins-catalog.json",
    ),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val supportedAbisProvider: () -> List<String> = { RendererPluginRepository.processAbis() },
) {
    fun cachedOrDefaultCatalog(): List<RemoteRendererPlugin> {
        val supportedAbis = supportedAbisProvider()
        val cached = readCachedCatalog(ignoreExpiry = true)
        val base = cached?.takeIf { it.isNotEmpty() } ?: fallbackCatalog()
        return filterForAbis(base, supportedAbis)
    }

    fun fetchCatalog(
        forceRefresh: Boolean = false,
        cancelled: () -> Boolean = { false },
    ): List<RemoteRendererPlugin> {
        val supportedAbis = supportedAbisProvider()
        if (!forceRefresh) {
            readCachedCatalog(ignoreExpiry = false)?.takeIf { it.isNotEmpty() }?.let {
                return filterForAbis(it, supportedAbis)
            }
        }
        val fetched = runCatching { fetchRemoteReleaseCatalog(cancelled) }.getOrNull()
        if (!fetched.isNullOrEmpty()) {
            writeCachedCatalog(fetched)
            return filterForAbis(fetched, supportedAbis)
        }
        val stale = readCachedCatalog(ignoreExpiry = true)?.takeIf { it.isNotEmpty() }
        return filterForAbis(stale ?: fallbackCatalog(), supportedAbis)
    }

    fun downloadAndVerify(
        plugin: RemoteRendererPlugin,
        repository: RendererPluginRepository,
        cancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {},
    ): RendererPluginOption {
        require(isSafeAssetName(plugin.assetName)) { "Invalid renderer plugin filename" }
        requireValidExpectedSha256(plugin)
        packagesDirectory.mkdirs()
        val temp = File(packagesDirectory, ".${plugin.assetName}.${System.nanoTime()}.tmp")

        try {
            val (actualSha, downloadedBytes) = streamDownload(plugin.downloadUrl, temp, plugin.sizeBytes, cancelled, onProgress)
            return verifyAndPublishTempApk(
                temp = temp,
                actualSha = actualSha,
                downloadedBytes = downloadedBytes,
                plugin = plugin,
                repository = repository,
                onProgress = onProgress,
            )
        } catch (failure: Throwable) {
            temp.delete()
            throw failure
        }
    }

    internal fun verifyAndPublishTempApk(
        temp: File,
        actualSha: String,
        downloadedBytes: Long,
        plugin: RemoteRendererPlugin,
        repository: RendererPluginRepository,
        onProgress: (Int) -> Unit = {},
    ): RendererPluginOption {
        require(isSafeAssetName(plugin.assetName)) { "Invalid renderer plugin filename" }
        val expectedSha = requireValidExpectedSha256(plugin)
        if (plugin.sizeBytes > 0L) {
            check(downloadedBytes == plugin.sizeBytes) {
                "Downloaded file size mismatch (${plugin.name})"
            }
        }
        check(actualSha.equals(expectedSha, ignoreCase = true)) {
            "SHA-256 verification failed (${plugin.name})"
        }

        // Validate manifest, ABI, API level, plugin ID, and embedded library SHA-256s on temp
        // BEFORE replacing any existing working APK on disk.
        validateTempApk(temp, plugin)

        packagesDirectory.mkdirs()
        val target = File(packagesDirectory, plugin.assetName)
        val backup = if (target.exists()) {
            File(packagesDirectory, ".${plugin.assetName}.${System.nanoTime()}.bak").also { bak ->
                check(target.renameTo(bak)) { "Could not back up previous renderer plugin file" }
            }
        } else {
            null
        }
        try {
            check(temp.renameTo(target)) { "Could not save renderer plugin file" }
        } catch (failure: Throwable) {
            if (backup != null && backup.exists() && !target.exists()) {
                backup.renameTo(target)
            }
            throw failure
        }
        backup?.delete()
        cleanupSupersededApks(target, plugin.packageName)

        val catalog = repository.discover()
        val option = catalog.options.firstOrNull {
            it.rendererId.equals(plugin.id, ignoreCase = true) ||
                it.packageName.equals(plugin.packageName, ignoreCase = true)
        } ?: error("Renderer plugin failed verification after download")

        // Pre-stage native libraries right away so first game launch is instant.
        runCatching { repository.stage(option.identity) }
        onProgress(100)
        return option
    }

    internal fun validateTempApk(apk: File, plugin: RemoteRendererPlugin): RendererPluginOption {
        val tempSource = object : RendererPluginPackageSource {
            override fun queryInstalled(): List<InstalledRendererPackage> = listOf(
                InstalledRendererPackage(
                    packageName = plugin.packageName,
                    versionName = plugin.tag.removePrefix("v").ifBlank { "1.0.0" },
                    versionCode = 1L,
                    openAsset = { assetPath -> DownloadedRendererPluginPackageSource.openZipAsset(apk, assetPath) },
                ),
            )
        }
        val validator = RendererPluginRepository(
            source = tempSource,
            stager = RendererPluginAssetStager(File(packagesDirectory, ".validate-unused")),
            sdkInt = sdkInt,
            supportedAbis = supportedAbisProvider(),
        )
        val catalog = validator.discover()
        return catalog.options.firstOrNull {
            it.rendererId.equals(plugin.id, ignoreCase = true) &&
                it.packageName.equals(plugin.packageName, ignoreCase = true)
        } ?: error(
            catalog.diagnostics.firstOrNull()
                ?: "Renderer plugin verification failed (${plugin.name})",
        )
    }

    private fun cleanupSupersededApks(keepFile: File, packageName: String) {
        val files = packagesDirectory.listFiles { file ->
            file.isFile &&
                file.name.endsWith(".apk", ignoreCase = true) &&
                !file.name.startsWith(".") &&
                file.name != keepFile.name
        }.orEmpty()
        for (candidate in files) {
            val inferredPkg = inferPackageNameFromZip(candidate)
            if (inferredPkg.equals(packageName, ignoreCase = true)) {
                candidate.delete()
            }
        }
    }

    private fun inferPackageNameFromZip(apk: File): String? = runCatching {
        DownloadedRendererPluginPackageSource.openZipAsset(
            apk,
            AndroidRendererPluginPackageSource.DESCRIPTOR_ASSET,
        ).bufferedReader().use { reader ->
            val first = JSONObject(reader.readText()).optJSONArray("renderers")?.optJSONObject(0)
            val id = first?.optString("id")?.takeIf { it.isNotBlank() } ?: return@use null
            "dev.tml.renderer.$id"
        }
    }.getOrNull()

    private fun requireValidExpectedSha256(plugin: RemoteRendererPlugin): String {
        val expected = plugin.sha256?.trim()?.lowercase(Locale.ROOT)
        check(!expected.isNullOrBlank() && SHA256_REGEX.matches(expected)) {
            "Missing valid SHA-256 digest (${plugin.name})"
        }
        return expected
    }

    private fun fetchRemoteReleaseCatalog(cancelled: () -> Boolean): List<RemoteRendererPlugin> {
        val primaryItems = runCatching { fetchReleaseItemsFromRepo(PRIMARY_REPO, cancelled) }
            .getOrDefault(emptyList())
        val byId = linkedMapOf<String, RemoteRendererPlugin>()
        primaryItems.forEach { byId.putIfAbsent(it.id, it) }

        // Fall back to FireworkSky for any allowed plugin missing a verified release on Khuraie.
        if (ALLOWED_IDS.any { it !in byId }) {
            val fallbackItems = runCatching { fetchReleaseItemsFromRepo(ANGLE_FALLBACK_REPO, cancelled) }
                .getOrDefault(emptyList())
            for (item in fallbackItems) {
                byId.putIfAbsent(item.id, item)
            }
        }
        return sortAndFilterAllowed(byId.values.toList())
    }

    private fun fetchReleaseItemsFromRepo(
        repo: String,
        cancelled: () -> Boolean,
    ): List<RemoteRendererPlugin> {
        val latestUrl = "https://api.github.com/repos/$repo/releases/latest"
        val latestItems = runCatching {
            parseReleaseObject(JSONObject(readText(latestUrl, "application/vnd.github+json", cancelled)), cancelled)
        }.getOrDefault(emptyList())
        if (latestItems.isNotEmpty()) return latestItems

        // Prereleases (e.g. v1.2.0-preview) are excluded from /releases/latest; inspect recent releases.
        val listUrl = "https://api.github.com/repos/$repo/releases?per_page=10"
        val arr = JSONArray(readText(listUrl, "application/vnd.github+json", cancelled))
        for (i in 0 until arr.length()) {
            val rel = arr.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft", false)) continue
            val parsed = parseReleaseObject(rel, cancelled)
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyList()
    }

    internal fun parseReleaseObject(
        release: JSONObject,
        cancelled: () -> Boolean,
        checksumsOverride: Map<String, String>? = null,
    ): List<RemoteRendererPlugin> {
        val tag = release.optString("tag_name", FALLBACK_TAG).ifBlank { FALLBACK_TAG }
        val assets = release.optJSONArray("assets") ?: return emptyList()

        var sumsUrl: String? = null
        val apkAssets = mutableListOf<JSONObject>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            when {
                name.equals("SHA256SUMS", ignoreCase = true) || name.equals("SHA256SUMS.txt", ignoreCase = true) -> {
                    sumsUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                }
                name.endsWith(".apk", ignoreCase = true) -> apkAssets += asset
            }
        }

        val checksums = checksumsOverride ?: if (sumsUrl != null) {
            runCatching { parseSha256Sums(readText(sumsUrl, "*/*", cancelled)) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val items = apkAssets.mapNotNull { asset ->
            val assetName = asset.optString("name")
            val url = asset.optString("browser_download_url")
            val size = asset.optLong("size", 0L)
            if (!isSafeAssetName(assetName) || url.isBlank()) return@mapNotNull null
            if (isArm32Asset(assetName)) return@mapNotNull null
            val id = parseRendererId(assetName) ?: return@mapNotNull null
            if (id !in ALLOWED_IDS) return@mapNotNull null
            val sha256 = (checksums[assetName] ?: fallbackSha256(assetName, tag))
                ?.trim()
                ?.lowercase(Locale.ROOT)
                ?.takeIf { SHA256_REGEX.matches(it) }
                ?: return@mapNotNull null
            val meta = KNOWN_METADATA[id]
            RemoteRendererPlugin(
                id = id,
                name = meta?.displayName ?: id.replaceFirstChar { it.uppercase(Locale.ROOT) },
                packageName = "dev.tml.renderer.$id",
                assetName = assetName,
                tag = tag,
                sizeBytes = size,
                downloadUrl = url,
                sha256 = sha256,
                note = meta?.note ?: "",
            )
        }
        return sortAndFilterAllowed(items)
    }

    private fun streamDownload(
        rawUrl: String,
        destination: File,
        expectedBytes: Long,
        cancelled: () -> Boolean,
        onProgress: (Int) -> Unit,
    ): Pair<String, Long> {
        val connection = openFollowingRedirects(rawUrl, "*/*", cancelled)
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IOException("HTTP $status")
            }
            val contentLength = connection.contentLengthLong
            if (contentLength > MAX_PLUGIN_APK_BYTES) {
                throw IOException("Renderer plugin archive exceeds the 128 MiB safety limit")
            }
            val total = contentLength.takeIf { it > 0L } ?: expectedBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastPercent = -1
            onProgress(0)
            connection.inputStream.use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        if (cancelled()) throw InterruptedIOException("Cancelled")
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (downloaded + count > MAX_PLUGIN_APK_BYTES) {
                            throw IOException("Renderer plugin archive exceeds the 128 MiB safety limit")
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (total > 0L) {
                            val pct = ((downloaded * 99L) / total).toInt().coerceIn(0, 99)
                            if (pct != lastPercent) {
                                lastPercent = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (contentLength > 0L && downloaded != contentLength) {
                throw IOException("Incomplete download (expected $contentLength bytes, got $downloaded bytes)")
            }
            if (expectedBytes > 0L && downloaded != expectedBytes) {
                throw IOException("Download size mismatch (expected $expectedBytes bytes, got $downloaded bytes)")
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return sha to downloaded
        } finally {
            connection.disconnect()
        }
    }

    private fun readText(rawUrl: String, accept: String, cancelled: () -> Boolean): String {
        val connection = openFollowingRedirects(rawUrl, accept, cancelled)
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("HTTP $status")
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    if (cancelled()) throw InterruptedIOException("Cancelled")
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > 2 * 1024 * 1024) throw IOException("Response too large")
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openFollowingRedirects(
        rawUrl: String,
        accept: String,
        cancelled: () -> Boolean,
    ): HttpURLConnection {
        var currentUrl = rawUrl
        repeat(6) {
            if (cancelled()) throw InterruptedIOException("Cancelled")
            val parsed = URL(currentUrl)
            check(parsed.protocol.equals("https", ignoreCase = true)) { "Only HTTPS download URLs are allowed" }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 25_000
                setRequestProperty("User-Agent", "tML-Pocket-Launcher")
                setRequestProperty("Accept", accept)
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) throw IOException("Empty redirect URL")
                currentUrl = URL(parsed, next).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects")
    }

    private fun readCachedCatalog(ignoreExpiry: Boolean): List<RemoteRendererPlugin>? = runCatching {
        if (!cacheFile.isFile) return null
        val root = JSONObject(cacheFile.readText())
        val savedAt = root.optLong("savedAt", 0L)
        if (!ignoreExpiry && System.currentTimeMillis() - savedAt > CACHE_TTL_MS) return null
        val arr = root.optJSONArray("items") ?: return null
        val list = mutableListOf<RemoteRendererPlugin>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.getString("id").lowercase(Locale.ROOT)
            val assetName = o.getString("assetName")
            if (id !in ALLOWED_IDS || isArm32Asset(assetName)) continue
            val sha256 = o.optString("sha256").trim().lowercase(Locale.ROOT)
                .takeIf { SHA256_REGEX.matches(it) } ?: continue
            list += RemoteRendererPlugin(
                id = id,
                name = o.getString("name"),
                packageName = o.getString("packageName"),
                assetName = assetName,
                tag = o.optString("tag", FALLBACK_TAG),
                sizeBytes = o.optLong("sizeBytes", 0L),
                downloadUrl = o.getString("downloadUrl"),
                sha256 = sha256,
                note = o.optString("note", ""),
            )
        }
        sortAndFilterAllowed(list).takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun writeCachedCatalog(items: List<RemoteRendererPlugin>) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val arr = JSONArray()
            items.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("packageName", p.packageName)
                        .put("assetName", p.assetName)
                        .put("tag", p.tag)
                        .put("sizeBytes", p.sizeBytes)
                        .put("downloadUrl", p.downloadUrl)
                        .put("sha256", p.sha256 ?: "")
                        .put("note", p.note),
                )
            }
            val payload = JSONObject()
                .put("savedAt", System.currentTimeMillis())
                .put("items", arr)
            cacheFile.writeText(payload.toString())
        }
    }

    private fun filterForAbis(
        items: List<RemoteRendererPlugin>,
        supportedAbis: List<String>,
    ): List<RemoteRendererPlugin> {
        val is64 = "arm64-v8a" in supportedAbis
        return sortAndFilterAllowed(items).filter { item ->
            val lower = item.assetName.lowercase(Locale.ROOT)
            when {
                isArm32Asset(lower) -> false
                "arm64" in lower -> is64
                else -> is64
            }
        }
    }

    private fun sortAndFilterAllowed(items: List<RemoteRendererPlugin>): List<RemoteRendererPlugin> =
        items
            .filter { it.id.lowercase(Locale.ROOT) in ALLOWED_IDS && !isArm32Asset(it.assetName) }
            .sortedBy { KNOWN_ORDER.indexOf(it.id.lowercase(Locale.ROOT)).let { idx -> if (idx < 0) 99 else idx } }

    private fun parseSha256Sums(text: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val re = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$")
        text.lineSequence().forEach { raw ->
            val match = re.matchEntire(raw.trim()) ?: return@forEach
            val digest = match.groupValues[1].lowercase(Locale.ROOT)
            val file = match.groupValues[2].trim().substringAfterLast('/')
            map[file] = digest
        }
        return map
    }

    private fun fallbackSha256(assetName: String, tag: String): String? =
        if (tag == FALLBACK_TAG) fallbackCatalog().firstOrNull { it.assetName == assetName }?.sha256 else null

    private data class RendererMeta(val displayName: String, val note: String)

    companion object {
        internal const val PRIMARY_REPO = "Khuraie/tML-Pocket-Renderers"
        internal const val ANGLE_FALLBACK_REPO = "FireworkSky/tML-Pocket-Renderers"
        private const val FALLBACK_TAG = "v1.1.0"
        private const val FALLBACK_BASE =
            "https://github.com/$ANGLE_FALLBACK_REPO/releases/download/$FALLBACK_TAG"
        private const val CACHE_TTL_MS = 15L * 60L * 1000L
        private const val MAX_PLUGIN_APK_BYTES = 128L * 1024L * 1024L
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
        private val VERSION_SUFFIX_REGEX = Regex("-v?\\d+(?:\\.\\d+)*(?:-[0-9a-z.]+)*$")

        internal fun isSafeAssetName(name: String): Boolean =
            name.isNotEmpty() && name.length <= 200 && File(name).name == name &&
                name != "." && name != ".." && '/' !in name && '\\' !in name && ".." !in name

        internal val KNOWN_ORDER = listOf("dxvk", "angle")
        internal val ALLOWED_IDS = setOf("dxvk", "angle")

        private val KNOWN_METADATA = mapOf(
            "angle" to RendererMeta("ANGLE", "OpenGL ES → Vulkan translator"),
            "dxvk" to RendererMeta("DXVK", "Vulkan backend (recommended on Adreno + Turnip)"),
            "gl4es" to RendererMeta("GL4ES", "Lightweight OpenGL → GLES translator"),
            "mobileglues" to RendererMeta("MobileGlues", "OpenGL 4.x compatibility layer"),
            "mobilegl" to RendererMeta("MobileGL", "Full desktop OpenGL translator"),
        )

        private fun isArm32Asset(assetName: String): Boolean {
            val lower = assetName.lowercase(Locale.ROOT)
            return "armeabi" in lower || "armv7" in lower
        }

        private fun stripAbiSuffix(name: String): String = name
            .removeSuffix("-arm64-v8a")
            .removeSuffix("-arm64")
            .removeSuffix("-armeabi-v7a")
            .removeSuffix("-armv7")
            .removeSuffix("-universal")

        internal fun parseRendererId(assetName: String): String? {
            val lower = assetName.lowercase(Locale.ROOT)
            if (!lower.endsWith(".apk")) return null
            val trimmed = lower.removeSuffix(".apk").removePrefix("tml-")
            val withoutAbi = stripAbiSuffix(trimmed)
            val withoutVersion = withoutAbi.replace(VERSION_SUFFIX_REGEX, "")
            val normalized = stripAbiSuffix(withoutVersion)
            return normalized.takeIf { it.isNotBlank() && it.all { ch -> ch in 'a'..'z' || ch in '0'..'9' } }
        }

        fun fallbackCatalog(): List<RemoteRendererPlugin> = listOf(
            RemoteRendererPlugin(
                id = "dxvk",
                name = "DXVK",
                packageName = "dev.tml.renderer.dxvk",
                assetName = "tml-dxvk-arm64.apk",
                tag = FALLBACK_TAG,
                sizeBytes = 14_846_446L,
                downloadUrl = "$FALLBACK_BASE/tml-dxvk-arm64.apk",
                sha256 = "59f0677beb0f476c6c382ccb5d8cbfa65af6fce02b591407c36ae34ae1bfc909",
                note = KNOWN_METADATA["dxvk"]!!.note,
            ),
            RemoteRendererPlugin(
                id = "angle",
                name = "ANGLE",
                packageName = "dev.tml.renderer.angle",
                assetName = "tml-angle-arm64.apk",
                tag = FALLBACK_TAG,
                sizeBytes = 8_145_126L,
                downloadUrl = "$FALLBACK_BASE/tml-angle-arm64.apk",
                sha256 = "ae0d894ede35d8f7df5a5924d7471826715718ce8081b30a5bb3a38682d67efc",
                note = KNOWN_METADATA["angle"]!!.note,
            ),
        )
    }
}
