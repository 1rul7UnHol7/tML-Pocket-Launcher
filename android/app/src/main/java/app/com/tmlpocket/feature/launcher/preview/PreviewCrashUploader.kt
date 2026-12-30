package app.com.tmlpocket.feature.launcher.preview

import android.content.Context
import app.com.tmlpocket.BuildConfig
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Preview-only direct crash diagnostic uploader (`POST /api/reports/upload`).
 * Authenticates with the tester's stored online preview key + bound deviceId and streams
 * a multipart/form-data request directly to the Cloudflare Worker (HTTPS only, no redirects).
 */
internal object PreviewCrashUploader {
    const val UPLOAD_URL = "https://tml-bot.giancedeic.workers.dev/api/reports/upload"
    const val MAX_UPLOAD_BYTES = 12L * 1024L * 1024L

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_RESPONSE_BYTES = 16 * 1024

    sealed class UploadResult {
        data class Success(
            val reportNo: Int?,
            val caseCode: String?,
            val verdict: String,
            val suggestion: String,
            val vaultUrl: String?,
        ) : UploadResult()

        data class Failure(val reason: String) : UploadResult()
    }

    internal fun defaultReleaseTag(versionName: String = BuildConfig.VERSION_NAME): String {
        val trimmed = versionName.trim()
        return if ('-' in trimmed) trimmed else "$trimmed-preview"
    }

    internal fun sanitizeFilename(name: String): String {
        val clean = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(100)
        return clean.ifBlank { "tML-crash.zip" }
    }

    internal fun writeMultipartBody(
        out: OutputStream,
        boundary: String,
        fields: Map<String, String>,
        fileFieldName: String,
        fileName: String,
        fileContentType: String,
        file: File,
    ) {
        val crlf = "\r\n"
        val safeName = sanitizeFilename(fileName)
        for ((k, v) in fields) {
            if (v.isEmpty()) continue
            val header = "--$boundary$crlf" +
                "Content-Disposition: form-data; name=\"$k\"$crlf$crlf" +
                "$v$crlf"
            out.write(header.toByteArray(Charsets.UTF_8))
        }
        val fileHeader = "--$boundary$crlf" +
            "Content-Disposition: form-data; name=\"$fileFieldName\"; filename=\"$safeName\"$crlf" +
            "Content-Type: $fileContentType$crlf$crlf"
        out.write(fileHeader.toByteArray(Charsets.UTF_8))
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
            }
        }
        out.write("$crlf--$boundary--$crlf".toByteArray(Charsets.UTF_8))
        out.flush()
    }

    internal fun parseUploadResponse(code: Int, text: String): UploadResult {
        val json = runCatching { JSONObject(text) }.getOrNull()
        if (code in 200..299 && json?.optBoolean("ok", false) == true) {
            val reportNo = json.optInt("reportNo", -1).takeIf { it > 0 }
            val caseCode = json.optString("caseCode").trim().takeIf { it.isNotEmpty() && it != "null" }
            val verdict = json.optString("verdict").trim().ifEmpty { "Crash diagnostic bundle uploaded" }
            val suggestion = json.optString("suggestion").trim()
            val vaultUrl = json.optString("vaultUrl").trim().takeIf { it.isNotEmpty() && it != "null" }
            return UploadResult.Success(
                reportNo = reportNo,
                caseCode = caseCode,
                verdict = verdict,
                suggestion = suggestion,
                vaultUrl = vaultUrl,
            )
        }
        val serverErr = json?.optString("error")?.trim().orEmpty()
        return when {
            code == 413 -> UploadResult.Failure("Diagnostic bundle exceeds the 12 MB upload limit. Please use Share ZIP File instead.")
            code == 429 -> UploadResult.Failure(serverErr.ifEmpty { "Too many uploads. Please try again later." })
            code == 401 || code == 403 -> UploadResult.Failure(serverErr.ifEmpty { "Tester key or device verification failed. Check your Preview key status." })
            serverErr.isNotEmpty() -> UploadResult.Failure(serverErr)
            else -> UploadResult.Failure("Upload failed (HTTP $code). Check your connection or use Share ZIP File.")
        }
    }

    suspend fun upload(
        context: Context,
        zipFile: File,
        note: String = "",
        category: String = "bug",
        releaseTag: String = defaultReleaseTag(),
        endpointUrl: String = UPLOAD_URL,
    ): UploadResult = withContext(Dispatchers.IO) {
        if (!BuildConfig.PREVIEW_CHANNEL) {
            return@withContext UploadResult.Failure("One-tap upload to tML Bot is only available in Preview builds.")
        }
        val key = PreviewKeyManager.storedToken(context)
            ?: return@withContext UploadResult.Failure("No verified Preview tester key found.")
        val deviceId = PreviewKeyManager.deviceId(context)
            ?: return@withContext UploadResult.Failure("Unable to read device identifier.")
        if (!zipFile.isFile || zipFile.length() <= 0L) {
            return@withContext UploadResult.Failure("Diagnostic archive is missing or empty.")
        }
        if (zipFile.length() > MAX_UPLOAD_BYTES) {
            return@withContext UploadResult.Failure("Diagnostic bundle exceeds the 12 MB upload limit. Please use Share ZIP File instead.")
        }

        val url = runCatching { URL(endpointUrl) }.getOrNull()
            ?: return@withContext UploadResult.Failure("Invalid upload URL.")
        if (!url.protocol.equals("https", ignoreCase = true)) {
            return@withContext UploadResult.Failure("Only HTTPS uploads are allowed.")
        }

        val boundary = "----TmlPocketBoundary${UUID.randomUUID().toString().replace("-", "")}"
        var connection: HttpURLConnection? = null
        try {
            connection = (url.openConnection() as? HttpURLConnection)
                ?: return@withContext UploadResult.Failure("Unable to connect to the upload server.")
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.useCaches = false
            connection.setChunkedStreamingMode(16 * 1024)
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "tML-Pocket-Launcher/${BuildConfig.VERSION_NAME}")

            val fields = linkedMapOf(
                "key" to key,
                "deviceId" to deviceId,
                "category" to category.ifBlank { "bug" },
                "note" to note.trim().take(1500),
                "releaseTag" to releaseTag.trim().take(55),
                "appVersion" to BuildConfig.VERSION_NAME,
            )

            BufferedOutputStream(connection.outputStream).use { out ->
                writeMultipartBody(
                    out = out,
                    boundary = boundary,
                    fields = fields,
                    fileFieldName = "file",
                    fileName = zipFile.name,
                    fileContentType = "application/zip",
                    file = zipFile,
                )
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = PreviewKeyManager.readBoundedUtf8(stream, MAX_RESPONSE_BYTES)
            parseUploadResponse(code, body)
        } catch (_: Throwable) {
            UploadResult.Failure("Network error while uploading to tML Bot. Retry or use Share ZIP File.")
        } finally {
            connection?.disconnect()
        }
    }
}
