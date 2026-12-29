package app.com.tmlpocket.feature.installation.domain

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

/** Per installer, accessed under installLock. Only successful UI validation results are retained. */
internal class PackageStatusCache<T : Any> {
    private var transaction: String? = null
    private val entries = mutableMapOf<File, Pair<Inputs, T>>()

    fun begin(generation: String) {
        if (transaction != generation) {
            entries.clear()
            transaction = generation
        }
    }

    fun invalidate(directory: File) {
        entries.remove(directory)
    }

    fun get(directory: File, validate: (Inputs) -> T): T {
        val cached = entries[directory]
        if (cached != null && cached.first.current()) return cached.second
        invalidate(directory)
        val inputs = Inputs()
        val result = validate(inputs)
        if (inputs.reusable && entries.size < 32) entries[directory] = inputs to result
        return result
    }

    // Directory stamps catch added, removed and replaced children, including new symbolic links.
    // In-place writes also matter for metadata, assemblies, sound banks and the content samples
    // used by validate(). Retaining every texture would make resume scale with the entire tree.
    internal class Inputs {
        private data class Stamp(val file: File, val attrs: BasicFileAttributes, val digest: ByteArray?)
        private val stamps = mutableListOf<Stamp>()
        private var remainingMetadataBytes = 32L * 1024 * 1024
        var reusable = true
            private set

        fun watchPackageFiles(files: List<File>) {
            for (file in files) {
                if (!reusable) return
                val name = file.name
                when {
                    name.endsWith(".dll", true) || name.endsWith(".exe", true) ||
                        name in banks -> watch(file)
                    name in metadata -> watch(file, hash = true)
                }
            }
        }

        fun watch(file: File, hash: Boolean = false) {
            if (!reusable) return
            if (stamps.size >= 4096) {
                reusable = false
                return
            }
            try {
                val attrs = attributes(file)
                if (hash) {
                    remainingMetadataBytes -= attrs.size()
                    if (remainingMetadataBytes < 0) {
                        reusable = false
                        return
                    }
                }
                stamps.add(Stamp(file, attrs, if (hash) digest(file) else null))
            } catch (_: Exception) {
                // Unreadable or unsupported stamps must never change the validation result.
                reusable = false
            }
        }

        fun current(): Boolean = try {
            stamps.all { (file, old, hash) ->
                val now = attributes(file)
                // Directory sizes are unspecified and can vary between reads on Windows.
                now.isDirectory == old.isDirectory && now.fileKey() == old.fileKey() &&
                    now.lastModifiedTime() == old.lastModifiedTime() &&
                    (now.isDirectory || now.size() == old.size()) &&
                    (hash == null || hash.contentEquals(digest(file)))
            }
        } catch (_: Exception) {
            false
        }

        private fun attributes(file: File): BasicFileAttributes =
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).also {
                if (!it.isDirectory && !it.isRegularFile) throw IOException("Unsupported package entry")
            }

        // Even a same-length manifest rewrite with its original timestamp can change requirements.
        private fun digest(file: File): ByteArray {
            val sha = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { stream ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 16 * 1024 * 1024) throw IOException("Oversized metadata")
                    sha.update(buffer, 0, count)
                }
            }
            return sha.digest()
        }

        private companion object {
            val metadata = setOf("tModLoader.deps.json", "tModLoader.runtimeconfig.json",
                "conversion-report.json", "launcher-package.json", "gameinfo")
            val banks = setOf("Wave Bank.xwb", "Sound Bank.xsb", "TerrariaMusic.xgs")
        }
    }
}
