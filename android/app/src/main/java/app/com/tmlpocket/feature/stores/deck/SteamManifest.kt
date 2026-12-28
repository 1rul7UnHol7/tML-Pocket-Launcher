// Adapted from Deck Pocket (LGPL-3.0).
package app.com.tmlpocket.feature.stores.deck

import java.io.IOException

internal data class SteamPackage(
    val name: String,
    val file: String,
    val size: Long,
    val hash: String,
)

internal class SteamManifest(
    val version: String,
    val channel: String,
    val parts: List<SteamPackage>,
    val compressed: Map<SteamPackage, SteamPackage> = emptyMap(),
    val source: String? = null,
) {
    fun hasArmClient() = parts.any { it.name.endsWith("_linuxarm64_linuxarm64") }

    companion object {
        private val filename = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,254}")
        private val sha256 = Regex("[0-9a-f]{64}")

        fun parse(channel: String, source: String): SteamManifest {
            val compressed = mutableMapOf<SteamPackage, SteamPackage>()
            val version = Regex(""""version"\s+"([0-9]+)"""").find(source)?.groupValues?.get(1)
                ?: throw IOException("Missing Steam manifest version")
            require(version.toLongOrNull()?.let { it > 0 } == true)
            val block = Regex(""""([\w]+)"\s*\{([^{}]*)\}""")
            val field = Regex(""""(\w+)"\s+"([^"]*)"""")
            val parts = block.findAll(source).mapNotNull {
                val name = it.groupValues[1]
                if (!name.endsWith("_all") && !name.endsWith("_linuxarm64_linuxarm64")) return@mapNotNull null
                val fields = field.findAll(it.groupValues[2]).associate { m -> m.groupValues[1] to m.groupValues[2] }
                val file = requireNotNull(fields["file"])
                val hash = requireNotNull(fields["sha2"])
                val size = requireNotNull(fields["size"]?.toLongOrNull())
                require(filename.matches(file) && sha256.matches(hash) && size in 1..(2L shl 30))
                val part = SteamPackage(name, file, size, hash)
                val vz = fields["zipvz"].orEmpty()
                val vzHash = fields["sha2vz"].orEmpty()
                val vzSize = vz.substringAfterLast('_').toLongOrNull()
                if (vz.startsWith("$name.zip.vz.") && filename.matches(vz) && sha256.matches(vzHash) &&
                    vzSize != null && vzSize in 23 until size) {
                    compressed[part] = SteamPackage(name, vz, vzSize, vzHash)
                }
                part
            }.sortedBy { it.name }.toList()
            require(parts.size in 1..512 && parts.sumOf { it.size } <= 4L shl 30)
            require(parts.distinctBy { it.file }.size == parts.size)
            return SteamManifest(version, channel, parts, compressed, source)
        }
    }
}
