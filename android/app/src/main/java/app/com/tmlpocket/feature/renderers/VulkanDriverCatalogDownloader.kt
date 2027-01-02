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

internal data class RemoteVulkanDriver(
    val id: String,
    val name: String,
    val tier: String,
    val vulkanVersion: String,
    val minApi: Int,
    val license: String,
    val pageSizeAligned16k: Boolean,
    val sizeBytes: Long,
    val sha256: String,
    val downloadUrl: String,
    val note: String,
) {
    /** Matches [ImportedVulkanDrivers.install]'s deterministic `"custom-<sha256>"` ID. */
    val installedDriverId: String
        get() = "custom-${sha256.lowercase(Locale.ROOT)}"
}

internal class VulkanDriverCatalogDownloader(
    private val context: Context? = null,
    private val cacheFile: File = File(
        requireNotNull(context) { "context or cacheFile is required" }.cacheDir,
        "vulkan-drivers-catalog.json",
    ),
    private val tempDirectory: File = File(
        requireNotNull(context) { "context or tempDirectory is required" }.cacheDir,
        "vulkan-driver-downloads",
    ),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) {
    fun cachedOrDefaultCatalog(): List<RemoteVulkanDriver> =
        readCachedCatalog(ignoreExpiry = true)?.takeIf { it.isNotEmpty() } ?: fallbackCatalog()

    fun fetchCatalog(
        forceRefresh: Boolean = false,
        cancelled: () -> Boolean = { false },
    ): List<RemoteVulkanDriver> {
        if (!forceRefresh) {
            readCachedCatalog(ignoreExpiry = false)?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val fetched = runCatching { fetchRemoteCatalog(cancelled) }.getOrNull()
        if (!fetched.isNullOrEmpty()) {
            writeCachedCatalog(fetched)
            return fetched
        }
        return readCachedCatalog(ignoreExpiry = true)?.takeIf { it.isNotEmpty() } ?: fallbackCatalog()
    }

    fun downloadAndInstall(
        driver: RemoteVulkanDriver,
        installer: ImportedVulkanDrivers,
        cancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {},
    ): ImportedVulkanDrivers.Driver {
        require(driver.minApi <= sdkInt) { "This Vulkan driver requires Android API ${driver.minApi}+" }
        require(isSafeDriverId(driver.id)) { "Invalid driver identifier" }
        val expectedSha = requireValidSha256(driver)
        requireHttpsUrl(driver.downloadUrl)

        tempDirectory.mkdirs()
        val temp = File(tempDirectory, ".${driver.id}.${System.nanoTime()}.zip.tmp")
        try {
            val (actualSha, downloadedBytes) = streamDownload(
                rawUrl = driver.downloadUrl,
                destination = temp,
                expectedBytes = driver.sizeBytes,
                cancelled = cancelled,
                onProgress = onProgress,
            )
            return installVerifiedArchive(
                archive = temp,
                actualSha = actualSha,
                downloadedBytes = downloadedBytes,
                driver = driver.copy(sha256 = expectedSha),
                installer = installer,
                cancelled = cancelled,
                onProgress = onProgress,
            )
        } finally {
            temp.delete()
        }
    }

    internal fun installVerifiedArchive(
        archive: File,
        actualSha: String,
        downloadedBytes: Long,
        driver: RemoteVulkanDriver,
        installer: ImportedVulkanDrivers,
        cancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {},
    ): ImportedVulkanDrivers.Driver {
        require(driver.minApi <= sdkInt) { "This Vulkan driver requires Android API ${driver.minApi}+" }
        val expectedSha = requireValidSha256(driver)
        if (driver.sizeBytes > 0L) {
            check(downloadedBytes == driver.sizeBytes) { "Driver file size mismatch (${driver.name})" }
        }
        check(actualSha.equals(expectedSha, ignoreCase = true)) { "SHA-256 verification failed (${driver.name})" }
        // Preserve the catalog's explicit display name so variants with identical internal meta.json
        // names (e.g. Turnip v27.0.0-R4 vs Turnip v27.0.0-R4 OneUI) stay distinguishable in UI.
        val installed = installer.install(archive, cancelled, displayNameOverride = driver.name)
        onProgress(100)
        return installed
    }

    private fun fetchRemoteCatalog(cancelled: () -> Boolean): List<RemoteVulkanDriver> {
        val body = readText(CATALOG_URL, "application/json", cancelled)
        return parseCatalogJson(body)
    }

    private fun readCachedCatalog(ignoreExpiry: Boolean): List<RemoteVulkanDriver>? = runCatching {
        if (!cacheFile.isFile) return null
        val root = JSONObject(cacheFile.readText())
        val savedAt = root.optLong("savedAt", 0L)
        if (!ignoreExpiry && System.currentTimeMillis() - savedAt > CACHE_TTL_MS) return null
        parseDriversArray(root.optJSONArray("drivers") ?: return null).takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun writeCachedCatalog(items: List<RemoteVulkanDriver>) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val arr = JSONArray()
            items.forEach { d ->
                arr.put(
                    JSONObject()
                        .put("id", d.id)
                        .put("name", d.name)
                        .put("tier", d.tier)
                        .put("vulkanVersion", d.vulkanVersion)
                        .put("minApi", d.minApi)
                        .put("license", d.license)
                        .put("pageSizeAligned16k", d.pageSizeAligned16k)
                        .put("sizeBytes", d.sizeBytes)
                        .put("sha256", d.sha256)
                        .put("downloadUrl", d.downloadUrl)
                        .put("note", d.note),
                )
            }
            cacheFile.writeText(
                JSONObject()
                    .put("savedAt", System.currentTimeMillis())
                    .put("drivers", arr)
                    .toString(),
            )
        }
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
            if (status !in 200..299) throw IOException("HTTP $status")
            val contentLength = connection.contentLengthLong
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
                        if (downloaded + count > ImportedVulkanDrivers.MAX_BYTES) {
                            throw IOException("Driver archive exceeds maximum allowed size")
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
                    if (out.size() + count > 1024 * 1024) throw IOException("Response exceeds maximum allowed size")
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
            val parsed = requireHttpsUrl(currentUrl)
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
                if (next.isNullOrBlank()) throw IOException("Redirect location is empty")
                currentUrl = URL(parsed, next).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects")
    }

    private fun requireValidSha256(driver: RemoteVulkanDriver): String {
        val sha = driver.sha256.trim().lowercase(Locale.ROOT)
        check(SHA256_REGEX.matches(sha)) { "Missing valid SHA-256 digest (${driver.name})" }
        return sha
    }

    private fun requireHttpsUrl(rawUrl: String): URL {
        val parsed = URL(rawUrl)
        check(parsed.protocol.equals("https", ignoreCase = true)) { "Only HTTPS download URLs are allowed" }
        return parsed
    }

    companion object {
        internal const val CATALOG_URL =
            "https://raw.githubusercontent.com/Khuraie/tML-Pocket-Renderers/main/drivers.json"
        private const val CACHE_TTL_MS = 15L * 60L * 1000L
        private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,128}$")
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
        private val OPEN_SOURCE_LICENSES = setOf("mit", "mesa", "apache-2.0", "bsd-2-clause", "bsd-3-clause")

        private fun isSafeDriverId(id: String): Boolean =
            SAFE_ID_REGEX.matches(id) && ".." !in id && id != "." && id != ".."

        internal fun parseCatalogJson(raw: String): List<RemoteVulkanDriver> {
            val root = JSONObject(raw)
            val drivers = root.optJSONArray("drivers") ?: return emptyList()
            return parseDriversArray(drivers)
        }

        private fun parseDriversArray(arr: JSONArray): List<RemoteVulkanDriver> {
            val out = mutableListOf<RemoteVulkanDriver>()
            val seenIds = hashSetOf<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val name = o.optString("name").trim()
                val sha256 = o.optString("sha256").trim().lowercase(Locale.ROOT)
                val url = o.optString("downloadUrl").trim()
                val license = o.optString("license").trim()
                val aligned16k = o.optBoolean("pageSizeAligned16k", false)
                if (!isSafeDriverId(id) || !seenIds.add(id)) continue
                if (name.isEmpty() || !SHA256_REGEX.matches(sha256)) continue
                if (!url.startsWith("https://", ignoreCase = true)) continue
                if (license.lowercase(Locale.ROOT) !in OPEN_SOURCE_LICENSES) continue
                if (!aligned16k) continue
                out += RemoteVulkanDriver(
                    id = id,
                    name = name,
                    tier = o.optString("tier").trim(),
                    vulkanVersion = o.optString("vulkanVersion").trim(),
                    minApi = o.optInt("minApi", 28).coerceAtLeast(24),
                    license = license,
                    pageSizeAligned16k = aligned16k,
                    sizeBytes = o.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                    sha256 = sha256,
                    downloadUrl = url,
                    note = o.optString("note").trim(),
                )
            }
            return out
        }

        fun fallbackCatalog(): List<RemoteVulkanDriver> = listOf(
            RemoteVulkanDriver(
                id = "turnip-v27-r4-unified",
                name = "StevenMXZ Turnip v27.0.0-R4 Unified",
                tier = "All-in-One Adreno (6xx / 7xx / 8xx)",
                vulkanVersion = "1.4.370",
                minApi = 28,
                license = "MIT",
                pageSizeAligned16k = true,
                sizeBytes = 2_621_110L,
                sha256 = "ca48c45e297cd8d946d07eadb06758d861d710fd58747b379357849f7218fb4e",
                downloadUrl = "https://github.com/StevenMXZ/freedreno_turnip-CI/releases/download/v27-r4/Turnip_v27.0.0-R4-Unified.zip",
                note = "Unified build for Adreno 6xx / 7xx / 8xx",
            ),
            RemoteVulkanDriver(
                id = "turnip-v27-r4",
                name = "StevenMXZ Turnip v27.0.0-R4",
                tier = "Flagship / High-end Adreno 7xx (A725–A750)",
                vulkanVersion = "1.4.370",
                minApi = 28,
                license = "MIT",
                pageSizeAligned16k = true,
                sizeBytes = 2_588_336L,
                sha256 = "d4405b137f5938ee5de11f70a718bd81786d1607420e205d62ad35d63ea4aed6",
                downloadUrl = "https://github.com/StevenMXZ/freedreno_turnip-CI/releases/download/v27-r4/Turnip_v27.0.0-R4.zip",
                note = "Flagship / high-end Adreno 7xx (A725-A750)",
            ),
            RemoteVulkanDriver(
                id = "turnip-v27-r4-oneui",
                name = "StevenMXZ Turnip v27.0.0-R4 OneUI",
                tier = "Samsung SD 8 Gen 2 / One UI (S23 / A740 UBWC fix)",
                vulkanVersion = "1.4.370",
                minApi = 28,
                license = "MIT",
                pageSizeAligned16k = true,
                sizeBytes = 2_588_479L,
                sha256 = "d76551863ced6e311bbaa906ba1213a09573b3f33b608f09f9de97fed1c6de51",
                downloadUrl = "https://github.com/StevenMXZ/freedreno_turnip-CI/releases/download/v27-r4/Turnip_v27.0.0-R4-Oneui.zip",
                note = "Samsung SD 8 Gen 2 / One UI (S23 / A740 UBWC fix)",
            ),
            RemoteVulkanDriver(
                id = "turnip-gen8-v41",
                name = "StevenMXZ Turnip Gen8 V41",
                tier = "Flagship Adreno 8xx (SD 8 Elite / 8s Gen 4)",
                vulkanVersion = "1.4.370",
                minApi = 28,
                license = "MIT",
                pageSizeAligned16k = true,
                sizeBytes = 2_589_370L,
                sha256 = "7de273e2f306beaa3134d64e922f15ddd0a4a841a062e81b1d8a4877b4ae6906",
                downloadUrl = "https://github.com/StevenMXZ/freedreno_turnip-CI/releases/download/v27-r4/Turnip_Gen8_V41.zip",
                note = "Flagship Adreno 8xx (SD 8 Elite / 8s Gen 4, A810-A840)",
            ),
            RemoteVulkanDriver(
                id = "turnip-v26-r7",
                name = "K11MCH1 Turnip v26.0.0-R7",
                tier = "Budget / Mid Adreno 6xx (A610–A660 stable)",
                vulkanVersion = "1.4.335",
                minApi = 27,
                license = "MIT",
                pageSizeAligned16k = true,
                sizeBytes = 3_481_059L,
                sha256 = "e6e10ef71c31b6117ba5163f48a873b7d32e66a687e8c2d06c407cc740d97387",
                downloadUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc07/Turnip_v26.0.0_R7.zip",
                note = "Budget / mid-range Adreno 6xx stable (A610-A660)",
            ),
            RemoteVulkanDriver(
                id = "turnip-v26-r7-gmem",
                name = "K11MCH1 Turnip v26.0.0-R7 GMEM",
                tier = "Budget / Mid Adreno 710 / 720 (GMEM compat)",
                vulkanVersion = "1.4.335",
                minApi = 27,
                license = "MIT",
                pageSizeAligned16k = true,
                sizeBytes = 3_481_189L,
                sha256 = "52e4f37bf38e0ef027df15922773798119abcba693df045abf49bdb3b66342f0",
                downloadUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc07/Turnip_v26.0.0_R7_Gmem.zip",
                note = "Adreno 710 / 720 compatibility build (GMEM mode)",
            ),
            RemoteVulkanDriver(
                id = "turnip-mrpurple-t31v2",
                name = "MrPurple T31v2 Unified",
                tier = "Alternate Unified (Adreno 6xx / 7xx / 8xx)",
                vulkanVersion = "1.4.368",
                minApi = 30,
                license = "MIT",
                pageSizeAligned16k = true,
                sizeBytes = 3_493_266L,
                sha256 = "f49f0b19e69220e7bd799094cc44c60cdea7451330c9c0ed43fb802095bfd610",
                downloadUrl = "https://github.com/MrPurple666/purple-turnip/releases/download/vturnip_mrpurple_T31v2-toasted.adpkg/turnip_mrpurple_T31v2-toasted.adpkg.zip",
                note = "Alternate unified build (Adreno 6xx / 7xx / 8xx, Android 11+)",
            ),
        )
    }
}
