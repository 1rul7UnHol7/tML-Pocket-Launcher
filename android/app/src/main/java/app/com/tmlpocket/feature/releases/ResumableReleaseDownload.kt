package app.com.tmlpocket.feature.releases

import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadError
import app.com.tmlpocket.feature.releases.TmlReleaseClient.DownloadException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONException
import org.json.JSONObject

/** The .part length is the checkpoint; metadata describes its representation, never a byte count. */
internal class ResumableReleaseDownload(
    private val release: TmlRelease,
    cacheKey: String,
    private val cacheDir: File,
    private val connect: (String) -> HttpURLConnection,
    private val cancelled: () -> Boolean,
    private val progress: (Long, Long) -> Unit
) {
    private val partial = File(cacheDir, "tml-$cacheKey.part")
    private val metadata = File(cacheDir, "tml-$cacheKey.json")
    private val pendingMetadata = File(cacheDir, "tml-$cacheKey.json.tmp")

    fun download(): File = withCheckpoint { transfer() }

    // The digest covers the concatenated ranges. Its cache key is independent of full downloads.
    fun downloadRanges(ranges: List<LongRange>, sourceSize: Long): File = withCheckpoint {
        val expected = requireNotNull(release.digest).removePrefix("sha256:")
        require(expected.matches(Regex("[0-9a-f]{64}")))
        require(ranges.isNotEmpty() && ranges.all { !it.isEmpty() && it.first >= 0 && it.last < sourceSize })
        val total = ranges.sumOf { it.last - it.first + 1 }
        val hash = MessageDigest.getInstance("SHA-256")
        if (partial.length() > total) discardPartial()
        if (partial.isFile) rehash(hash)
        var received = partial.length()
        progress(received, total)
        var base = 0L
        for (range in ranges) {
            val length = range.last - range.first + 1
            while (received < base + length) {
                checkCancelled()
                val start = range.first + (received - base)
                val end = minOf(range.last, start + 4 * 1024 * 1024 - 1)
                val connection = connect(release.downloadUrl)
                try {
                    connection.setRequestProperty("Accept", "application/octet-stream")
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    connection.setRequestProperty("Range", "bytes=$start-$end")
                    val code = connection.responseCode
                    checkCancelled()
                    if (code != HttpURLConnection.HTTP_PARTIAL) {
                        throw DownloadException(DownloadError.HTTP, "Runtime range request failed (HTTP $code). Retry or change networks.", code)
                    }
                    validate(connection.url.protocol == "https", "Blocked a redirect to a non-HTTPS URL.")
                    val encoding = header(connection, "Content-Encoding")
                    validate(encoding == null || encoding.equals("identity", true), "Invalid range response encoding")
                    val actual = parseRange(header(connection, "Content-Range"))
                    validate(actual.start == start && actual.end <= end && actual.total == sourceSize, "Runtime download range mismatch")
                    val count = actual.end - start + 1
                    val declared = contentLength(connection)
                    validate(declared < 0 || declared == count, "Range response length mismatch")
                    appendResponse(connection, hash, received, total, count, append = true)
                    received += count
                } finally {
                    connection.disconnect()
                }
            }
            base += length
        }
        finish(hash, expected, total)
    }

    private fun withCheckpoint(action: () -> File): File {
        // Only writers of the same resumable checkpoint need to wait for one another.
        val checkpoint = partial.canonicalPath
        try {
            while (!activeCheckpoints.add(checkpoint)) {
                checkCancelled()
                Thread.sleep(100)
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw Cancelled()
        }
        try {
            checkCancelled()
            storage {
                Files.createDirectories(cacheDir.toPath())
            }
            return action()
        } catch (error: DownloadException) {
            if (error.reason == DownloadError.VALIDATION || error.reason == DownloadError.DIGEST) {
                try {
                    discardPartial()
                } catch (cleanup: IOException) {
                    error.addSuppressed(cleanup)
                }
            }
            throw error
        } catch (error: Cancelled) {
            throw error
        } catch (error: IOException) {
            throw DownloadException(DownloadError.NETWORK, "Download interrupted. Retry to resume.", cause = error)
        } finally {
            activeCheckpoints.remove(checkpoint)
        }
    }

    private fun transfer(): File {
        val expectedDigest = release.digest?.let {
            validate(it.matches(Regex("sha256:[0-9a-fA-F]{64}")), "Unsupported release asset checksum.")
            it.substringAfter(':').lowercase()
        }
        validate(release.size >= -1, "Invalid release asset length.")
        var state = readMetadata(expectedDigest)
        var received = if (state != null) partial.length() else 0L
        if (state != null && received > state.total) {
            invalid("The cached file exceeds the release asset length.")
        }
        // Without an If-Range validator, only a complete file authenticated by SHA-256 is reusable.
        if (state != null && state.validator == null && !(received == state.total && expectedDigest != null)) {
            discardPartial()
            state = null
            received = 0
        }
        val hash = MessageDigest.getInstance("SHA-256")
        if (state != null) {
            rehash(hash)
            progress(received, state.total)
            if (received == state.total && expectedDigest != null) {
                return finish(hash, expectedDigest, state.total)
            }
        }

        var restartedAfter416 = false
        while (true) {
            checkCancelled()
            val offset = received
            val previous = state
            val resume = offset > 0 && previous?.validator != null
            val connection = connect(release.downloadUrl)
            try {
                connection.setRequestProperty("Accept", "application/octet-stream")
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (resume) {
                    connection.setRequestProperty("Range", "bytes=$offset-")
                    connection.setRequestProperty("If-Range", previous.validator.value)
                }
                val code = connection.responseCode
                checkCancelled()
                validate(connection.url.protocol == "https", "Blocked a redirect to a non-HTTPS URL.")
                if (code == 416) {
                    validate(resume && !restartedAfter416, "The server returned an invalid range response.")
                    val total = Regex("bytes \\*/([0-9]+)").matchEntire(header(connection, "Content-Range") ?: "")
                        ?.groupValues?.get(1)?.toLongOrNull()
                    validate(total != null, "The range response has no valid total length.")
                    if (total == offset && total == previous!!.total && (release.size < 0 || total == release.size) &&
                        (expectedDigest != null || validatorMatches(connection, previous.validator!!))) {
                        return finish(hash, expectedDigest, total)
                    }
                    // A stale range is never proof of completion. Retry once as a fresh GET.
                    discardPartial()
                    state = null
                    received = 0
                    hash.reset()
                    restartedAfter416 = true
                    continue
                }
                if (code != 200 && code != 206) {
                    if (code in 200..299) invalid("Invalid download response (HTTP $code).")
                    throw DownloadException(
                        DownloadError.HTTP,
                        if (code == 403 || code == 429) "The download source is rate-limiting requests. Try again later or import a local ZIP."
                        else "Download source request failed (HTTP $code). Try again.",
                        httpStatus = code
                    )
                }
                val encoding = header(connection, "Content-Encoding")
                validate(encoding == null || encoding.equals("identity", true), "Unsupported content encoding in the download response.")
                val contentLength = contentLength(connection)
                val responseBytes: Long
                if (code == 206) {
                    validate(resume, "The server returned an unexpected partial response.")
                    val range = parseRange(header(connection, "Content-Range"))
                    validate(range.start == offset && range.total == previous!!.total &&
                        (release.size < 0 || range.total == release.size), "The download range does not match the cache or release asset.")
                    validate(validatorMatches(connection, previous!!.validator!!), "The download validator has changed or is missing.")
                    responseBytes = range.end - range.start + 1
                    validate(contentLength < 0 || contentLength == responseBytes, "The download range and response length do not match.")
                    state = previous
                } else {
                    validate(header(connection, "Content-Range") == null, "A full response contained a partial content range.")
                    validate(contentLength < 0 || release.size < 0 || contentLength == release.size,
                        "The download length does not match the release asset.")
                    val total = if (release.size >= 0) release.size else contentLength
                    validate(total >= 0, "The download response has no verifiable total length.")
                    // Remove old metadata BEFORE replacing bytes, so a crash cannot mix representations.
                    discardPartial()
                    received = 0
                    hash.reset()
                    state = Metadata(total, responseValidator(connection))
                    writeMetadata(state, expectedDigest)
                    responseBytes = total
                    progress(0, total)
                }
                val total = state.total
                appendResponse(connection, hash, received, total, responseBytes, append = code == 206)
                received += responseBytes
                if (received == total) return finish(hash, expectedDigest, total)
                // Some servers cap a valid 206 response. Continue from its exact end.
                if (state.validator == null) invalid("The partial response has no validator for resuming the download.")
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun appendResponse(
        connection: HttpURLConnection,
        hash: MessageDigest,
        offset: Long,
        total: Long,
        responseBytes: Long,
        append: Boolean,
    ) {
        var received = offset
        var bodyBytes = 0L
        connection.inputStream.use { input ->
            storage { FileOutputStream(partial, append) }.use { output ->
                try {
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkCancelled()
                        val count = input.read(buffer)
                        checkCancelled()
                        if (count < 0) break
                        validate(count.toLong() <= responseBytes - bodyBytes && count.toLong() <= total - received,
                            "Downloaded data exceeds the asset or response range length.")
                        storage { output.write(buffer, 0, count) }
                        hash.update(buffer, 0, count)
                        bodyBytes += count
                        received += count
                        progress(received, total)
                    }
                } finally {
                    // Persist bytes even when paused or disconnected. Metadata was committed first.
                    storage { output.fd.sync() }
                }
            }
        }
        checkCancelled()
        if (bodyBytes != responseBytes) {
            throw DownloadException(DownloadError.NETWORK, "Download incomplete. Retry to resume.")
        }
    }

    private fun rehash(hash: MessageDigest) = storage {
        partial.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkCancelled()
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
    }

    private fun finish(hash: MessageDigest, expectedDigest: String?, total: Long): File {
        checkCancelled()
        validate(partial.length() == total, "Download file length verification failed.")
        val actual = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        if (expectedDigest != null && actual != expectedDigest) {
            throw DownloadException(DownloadError.DIGEST, "SHA-256 verification failed. Try again.")
        }
        checkCancelled()
        return storage {
            // Unique handoff prevents a later download from changing a file still being imported.
            val result = File(cacheDir, "tml-${release.id}-${UUID.randomUUID()}.zip")
            Files.move(partial.toPath(), result.toPath(), ATOMIC_MOVE)
            // Stale metadata without a .part is ignored on the next attempt.
            metadata.delete()
            pendingMetadata.delete()
            result
        }
    }

    private data class Validator(val header: String, val value: String)
    private data class Metadata(val total: Long, val validator: Validator?)
    private data class ContentRange(val start: Long, val end: Long, val total: Long)

    private fun readMetadata(expectedDigest: String?): Metadata? {
        val saved = try {
            if (!partial.isFile || !metadata.isFile) null else storage {
                val bytes = metadata.inputStream().use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (output.size() <= MAX_METADATA_BYTES) {
                        val count = input.read(buffer, 0, minOf(buffer.size, MAX_METADATA_BYTES + 1 - output.size()))
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                if (bytes.size > MAX_METADATA_BYTES) return@storage null
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                if (json.getInt("version") != 1 || json.getString("releaseId") != release.id.toString() ||
                    json.getString("url") != release.downloadUrl || json.getString("size") != release.size.toString() ||
                    json.getString("digest") != (expectedDigest ?: "")) return@storage null
                val total = json.getString("total").toLongOrNull() ?: return@storage null
                if (total < 0 || (release.size >= 0 && total != release.size)) return@storage null
                val kind = json.getString("validatorHeader")
                val value = json.getString("validatorValue")
                val validator = when {
                    kind == "ETag" && isStrongEtag(value) -> Validator(kind, value)
                    kind == "Last-Modified" && httpDate(value) != null -> Validator(kind, value)
                    kind.isEmpty() && value.isEmpty() -> null
                    else -> return@storage null
                }
                Metadata(total, validator)
            }
        } catch (_: JSONException) {
            null
        }
        if (saved == null) discardPartial()
        return saved
    }

    private fun writeMetadata(state: Metadata, expectedDigest: String?) = storage {
        val json = JSONObject()
            .put("version", 1).put("releaseId", release.id.toString()).put("url", release.downloadUrl)
            .put("size", release.size.toString()).put("digest", expectedDigest ?: "")
            .put("total", state.total.toString()).put("validatorHeader", state.validator?.header ?: "")
            .put("validatorValue", state.validator?.value ?: "")
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        validate(bytes.size <= MAX_METADATA_BYTES, "Download metadata is too large.")
        FileOutputStream(pendingMetadata).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        Files.move(pendingMetadata.toPath(), metadata.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun discardPartial() = storage {
        for (file in listOf(metadata, partial, pendingMetadata)) {
            if (file.exists() && !file.delete()) throw IOException("Could not clear the download cache for ${file.name}.")
        }
    }

    private fun responseValidator(connection: HttpURLConnection): Validator? {
        val etag = header(connection, "ETag")
        if (etag != null) return if (isStrongEtag(etag)) Validator("ETag", etag) else null
        val modified = header(connection, "Last-Modified") ?: return null
        val modifiedAt = httpDate(modified) ?: return null
        val servedAt = header(connection, "Date")?.let(::httpDate) ?: return null
        // RFC 9110: a client may use the date for If-Range only when it is a strong validator.
        return if (modifiedAt <= servedAt - 60) Validator("Last-Modified", modified) else null
    }

    private fun validatorMatches(connection: HttpURLConnection, validator: Validator): Boolean =
        header(connection, validator.header) == validator.value

    private fun isStrongEtag(value: String): Boolean = value.length in 2..MAX_HEADER_LENGTH &&
        value.first() == '"' && value.last() == '"' &&
        value.substring(1, value.lastIndex).all { it == '\u0021' || it in '\u0023'..'\u007e' || it in '\u0080'..'\u00ff' }

    private fun httpDate(value: String): Long? = try {
        if (value.length > MAX_HEADER_LENGTH) null
        else ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
    } catch (_: DateTimeParseException) {
        null
    }

    private fun contentLength(connection: HttpURLConnection): Long {
        val value = header(connection, "Content-Length") ?: return -1
        validate(value.matches(Regex("[0-9]+")), "Invalid download response length.")
        return value.toLongOrNull() ?: invalid("The download response length is too large to represent.")
    }

    private fun parseRange(value: String?): ContentRange {
        val match = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(value ?: "")
            ?: invalid("Invalid download response range.")
        val start = match.groupValues[1].toLongOrNull() ?: invalid("The download range is too large to represent.")
        val end = match.groupValues[2].toLongOrNull() ?: invalid("The download range is too large to represent.")
        val total = match.groupValues[3].toLongOrNull() ?: invalid("The download range is too large to represent.")
        validate(start <= end && end < total, "The download range is out of bounds.")
        return ContentRange(start, end, total)
    }

    private fun header(connection: HttpURLConnection, name: String): String? {
        val value = connection.getHeaderField(name)?.trim() ?: return null
        validate(value.length <= MAX_HEADER_LENGTH && '\r' !in value && '\n' !in value, "Invalid download response headers.")
        return value
    }

    private fun checkCancelled() {
        if (cancelled() || Thread.currentThread().isInterrupted) throw Cancelled()
    }

    private class Cancelled : InterruptedIOException("Cancelled")

    private inline fun <T> storage(action: () -> T): T = try {
        action()
    } catch (error: DownloadException) {
        throw error
    } catch (error: Cancelled) {
        throw error
    } catch (error: IOException) {
        throw DownloadException(DownloadError.STORAGE, "Could not read or write the download cache.", cause = error)
    }

    private fun validate(valid: Boolean, message: String) {
        if (!valid) invalid(message)
    }

    private fun invalid(message: String): Nothing = throw DownloadException(DownloadError.VALIDATION, message)

    companion object {
        private val activeCheckpoints = ConcurrentHashMap.newKeySet<String>()
        private const val MAX_METADATA_BYTES = 16 * 1024
        private const val MAX_HEADER_LENGTH = 2048
    }
}
