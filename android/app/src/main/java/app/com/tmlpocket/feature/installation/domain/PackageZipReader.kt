package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipException
import org.apache.commons.compress.archivers.zip.ZipFile

/** API 25 needs the platform ZIP reader and a separate bounded directory inspection. */
internal enum class PackageZipReader {
    LEGACY,
    COMMONS;

    fun extract(
        archive: File,
        staging: File,
        cancelled: () -> Boolean,
        progress: (String, Int) -> Unit,
    ) {
        if (!archive.isFile || archive.length() > MAX_ARCHIVE_BYTES)
            throw IOException("Invalid or oversized ZIP archive")
        if (this == LEGACY) {
            val count = ZipDirectory.inspect(archive, archive.length(), MAX_ARCHIVE_BYTES, MAX_ENTRIES) { checkCancelled(cancelled) }
            java.util.zip.ZipFile(archive).use { zip ->
                val entries = zip.entries().toList()
                if (entries.size != count) throw IOException("Inconsistent ZIP directory")
                extractEntries(entries, staging, cancelled, progress, zip::getInputStream) { entry ->
                    if (entry.method != java.util.zip.ZipEntry.STORED && entry.method != java.util.zip.ZipEntry.DEFLATED)
                        throw IOException("Unsupported ZIP compression")
                }
            }
            return
        }
        ZipFile.builder().setFile(archive).get().use { zip ->
            extractEntries(zip.entries.toList(), staging, cancelled, progress, zip::getInputStream) { entry ->
                val mode = entry.unixMode and 0xF000
                if (entry.isUnixSymlink || mode !in listOf(0, 0x8000, 0x4000))
                    throw IOException("ZIP links and special files are unsupported")
                if (!zip.canReadEntryData(entry)) throw IOException("Unsupported ZIP compression or encryption")
            }
        }
    }

    private fun <T : java.util.zip.ZipEntry> extractEntries(
        entries: List<T>, staging: File, cancelled: () -> Boolean,
        progress: (String, Int) -> Unit, open: (T) -> java.io.InputStream, validate: (T) -> Unit,
    ) {
        if (entries.isEmpty() || entries.size > MAX_ENTRIES) throw IOException("ZIP has an invalid entry count")
        val paths = mutableMapOf<String, String>()
        val explicitPaths = mutableSetOf<String>()
        var declaredTotal = 0L
        for (entry in entries) {
            checkCancelled(cancelled)
            val name = checkedPath(entry.name)
            validate(entry)
            if (!explicitPaths.add(name.lowercase(Locale.ROOT)))
                throw IOException("Duplicate ZIP path: $name")
            var parent = ""
            for (segment in name.split('/')) {
                parent = if (parent.isEmpty()) segment else "$parent/$segment"
                val key = parent.lowercase(Locale.ROOT)
                val previous = paths.putIfAbsent(key, parent)
                if (previous != null && previous != parent)
                    throw IOException("ZIP contains conflicting case: $parent")
            }
            if (entry.size < 0 || entry.size > MAX_FILE_BYTES)
                throw IOException("ZIP entry has an invalid size")
            declaredTotal += entry.size
            if (declaredTotal > MAX_EXTRACTED_BYTES)
                throw IOException("ZIP expands beyond the package size limit")
        }
        if (staging.usableSpace < declaredTotal + SPACE_RESERVE)
            throw IOException("Insufficient space to import package")
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        for ((index, entry) in entries.withIndex()) {
            checkCancelled(cancelled)
            val output = File(staging, checkedPath(entry.name))
            if (entry.isDirectory) {
                requireDirectory(output)
            } else {
                requireDirectory(requireNotNull(output.parentFile))
                var count = 0L
                val crc = CRC32()
                open(entry).use { input ->
                    output.outputStream().use { stream ->
                        while (true) {
                            checkCancelled(cancelled)
                            val read = input.read(buffer)
                            if (read < 0) break
                            count += read
                            total += read
                            if (
                                count > entry.size ||
                                    count > MAX_FILE_BYTES ||
                                    total > MAX_EXTRACTED_BYTES
                            ) {
                                throw IOException("ZIP exceeds its declared or permitted size")
                            }
                            stream.write(buffer, 0, read)
                            crc.update(buffer, 0, read)
                        }
                    }
                }
                if (count != entry.size || crc.value != entry.crc)
                    throw ZipException("ZIP entry checksum or length mismatch: ${entry.name}")
            }
            progress("Extracting ${entry.name}", ((index + 1L) * 85 / entries.size).toInt())
        }
    }

    private fun checkedPath(raw: String): String {
        val name = raw.removeSuffix("/")
        if (
            name.isEmpty() ||
                name.length > 1024 ||
                name.startsWith('/') ||
                name.contains('\\') ||
                name.contains(':')
        ) {
            throw IOException("Unsafe ZIP path: $raw")
        }
        for (segment in name.split('/')) {
            if (
                segment.isEmpty() ||
                    segment == "." ||
                    segment == ".." ||
                    segment.endsWith('.') ||
                    segment.endsWith(' ') ||
                    segment.any { it.code < 32 } ||
                    WINDOWS_DEVICE.matches(segment.substringBefore('.'))
            ) {
                throw IOException("Unsafe ZIP path: $raw")
            }
        }
        return name
    }

    companion object {
        private const val MAX_ENTRIES = 100_000
        private const val MAX_ARCHIVE_BYTES = 8L * 1024 * 1024 * 1024
        private const val MAX_EXTRACTED_BYTES = 16L * 1024 * 1024 * 1024
        private const val MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024
        private const val SPACE_RESERVE = 32L * 1024 * 1024
        private val WINDOWS_DEVICE = Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])")
    }
}
