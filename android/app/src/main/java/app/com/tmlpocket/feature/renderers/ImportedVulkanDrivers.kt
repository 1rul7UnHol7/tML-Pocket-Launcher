package app.com.tmlpocket.feature.renderers

import android.content.Context
import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.DataInputStream
import java.io.File
import java.io.InterruptedIOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipFile
import org.json.JSONObject

internal class ImportedVulkanDrivers(
    private val root: File,
    private val pageSizeBytes: Long = defaultPageSizeBytes(),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, "vulkan-drivers"))

    data class Driver(val id: String, val name: String, val library: File)

    companion object {
        const val MAX_BYTES = 256L * 1024 * 1024
        private const val DISPLAY_NAME_FILE = "catalog-name.txt"
        private val idPattern = Regex("custom-[0-9a-f]{64}")
        internal val libraryPattern = Regex("[A-Za-z0-9_][A-Za-z0-9_.+@-]{0,159}\\.so(?:\\.[0-9]+)*")

        private fun defaultPageSizeBytes(): Long = runCatching {
            Os.sysconf(OsConstants._SC_PAGESIZE)
        }.getOrDefault(4096L)

        internal fun JSONObject.optCleanString(key: String): String =
            if (!has(key) || isNull(key)) "" else optString(key, "").trim()
    }

    fun find(id: String): Driver? {
        if (!idPattern.matches(id)) return null
        val directory = File(root, id)
        return runCatching {
            val meta = JSONObject(File(directory, "meta.json").readText())
            val libraryName = meta.optCleanString("libraryName")
            require(libraryPattern.matches(libraryName))
            val library = File(directory, libraryName)
            check(library.isFile)
            val overrideName = File(directory, DISPLAY_NAME_FILE)
                .takeIf { it.isFile }
                ?.runCatching { readText().trim() }
                ?.getOrNull()
                ?.takeIf { it.isNotEmpty() }
            val name = overrideName ?: listOf(
                meta.optCleanString("name"),
                meta.optCleanString("driverVersion"),
            ).filter { it.isNotBlank() }.joinToString(" · ")
            require(name.isNotBlank())
            Driver(id, name, library)
        }.getOrNull()
    }

    fun list(): List<Driver> = root.list().orEmpty().mapNotNull(::find).sortedBy { it.name }

    fun delete(id: String): Boolean {
        if (!idPattern.matches(id)) return false
        val directory = File(root, id)
        return directory.isDirectory && directory.deleteRecursively()
    }

    fun install(
        archive: File,
        cancelled: () -> Boolean,
        displayNameOverride: String? = null,
    ): Driver {
        require(archive.length() in 1..MAX_BYTES) { "Driver package is empty or exceeds 256 MiB" }
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        archive.inputStream().use { input ->
            while (true) {
                if (cancelled()) throw InterruptedIOException("Cancelled")
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        val id = "custom-" + hash.digest().joinToString("") { "%02x".format(it) }
        val cleanOverride = displayNameOverride?.trim()?.takeIf { it.isNotEmpty() }
        find(id)?.let { existing ->
            if (cleanOverride != null && existing.name != cleanOverride) {
                runCatching {
                    val file = File(File(root, id), DISPLAY_NAME_FILE)
                    file.setWritable(true)
                    file.writeText(cleanOverride)
                    file.setReadOnly()
                }
                return find(id) ?: existing
            }
            return existing
        }
        check(root.isDirectory || root.mkdirs())
        val stage = Files.createTempDirectory(root.toPath(), ".import-").toFile()
        try {
            ZipFile(archive).use { zip ->
                require(zip.size() in 2..512) { "Invalid Vulkan driver package" }
                var remaining = MAX_BYTES
                for (entry in zip.entries()) {
                    val name = entry.name
                    if (name != "meta.json" && !libraryPattern.matches(name)) continue
                    val limit = if (name == "meta.json") minOf(remaining, 64 * 1024L) else remaining
                    require(entry.size in 1..limit) { "Invalid Vulkan driver package" }
                    val dest = File(stage, name)
                    require(dest.createNewFile()) { "Invalid Vulkan driver package" }
                    var copied = 0L
                    val crc = CRC32()
                    zip.getInputStream(entry).use { input ->
                        dest.outputStream().use { output ->
                            while (true) {
                                if (cancelled()) throw InterruptedIOException("Cancelled")
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                require(copied <= entry.size) { "Invalid Vulkan driver package" }
                                crc.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    require(copied == entry.size && crc.value == entry.crc) { "Invalid Vulkan driver package" }
                    if (name != "meta.json") {
                        val header = ByteArray(20)
                        require(copied >= 64) { "The driver must contain ARM64 shared libraries" }
                        DataInputStream(dest.inputStream()).use { it.readFully(header) }
                        require(header.copyOfRange(0, 6).contentEquals(byteArrayOf(127, 69, 76, 70, 2, 1)) &&
                            header[16] == 3.toByte() && header[17] == 0.toByte() &&
                            header[18] == 183.toByte() && header[19] == 0.toByte()) { "The driver must contain ARM64 shared libraries" }
                        if (pageSizeBytes > 4096L) {
                            require(TurnipDriver.isElfAlignedForPageSize(dest, pageSizeBytes)) {
                                "Driver library $name is not aligned for ${pageSizeBytes / 1024} KiB page size"
                            }
                        }
                    }
                    check(dest.setReadOnly())
                    remaining -= copied
                }
            }
            val metaFile = File(stage, "meta.json")
            require(metaFile.isFile) { "The driver ZIP must contain meta.json at its root" }
            val meta = JSONObject(metaFile.readText())
            val metaName = meta.optCleanString("name")
            require(meta.optInt("schemaVersion", 1) == 1 && metaName.isNotBlank()) { "Invalid Vulkan driver package" }
            require(meta.optInt("minApi", 0) <= sdkInt) { "This driver requires a newer Android version" }
            val library = meta.optCleanString("libraryName")
            require(libraryPattern.matches(library) && File(stage, library).isFile) { "The library named in the driver manifest is missing or invalid" }
            if (cleanOverride != null) {
                val overrideFile = File(stage, DISPLAY_NAME_FILE)
                overrideFile.writeText(cleanOverride)
                check(overrideFile.setReadOnly())
            }
            if (cancelled()) throw InterruptedIOException("Cancelled")
            val installed = File(root, id)
            if (installed.exists() && find(id) == null) installed.deleteRecursively()
            check(stage.renameTo(installed) || find(id) != null) { "Could not save the driver package" }
            return checkNotNull(find(id))
        } finally {
            if (stage.exists()) stage.deleteRecursively()
        }
    }
}
