package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal data class Portrait(val variant: Int, val hair: Int, val hairColor: Int, val skinColor: Int, val eyeColor: Int)
internal data class SavePreviewMetadata(val name: String, val portrait: Portrait? = null, val worldIcon: String? = null)

/** Reads just the menu fields. Terraria 1.4.4.9 writes revision 279. */
internal object SaveMetadataReader {
    fun read(save: File): SavePreviewMetadata {
        val fallback = SavePreviewMetadata(save.nameWithoutExtension)
        return try {
            val player = when (save.extension.lowercase()) {
                "plr" -> true
                "wld" -> false
                else -> return fallback
            }
            val path = save.toPath()
            require(Files.isRegularFile(path, NOFOLLOW_LINKS))
            val size = Files.size(path)
            require(size > 0 && (!player || size % 16 == 0L))
            val prefix = ByteArray(minOf(size, if (player) 4096L else 16384L).toInt())
            Files.newInputStream(path, NOFOLLOW_LINKS).use { java.io.DataInputStream(it).readFully(prefix) }
            val bytes = if (player) {
                val key = "h3y_gUyZ".toByteArray(Charsets.UTF_16LE)
                Cipher.getInstance("AES/CBC/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
                }.doFinal(prefix)
            } else prefix
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val version = buffer.int
            require(version in 1..279)
            if (version >= 135) {
                require(ByteArray(7).also { buffer.get(it) }.contentEquals("relogic".toByteArray(Charsets.US_ASCII)))
                require(buffer.u8() == if (player) 3 else 2)
                buffer.skip(12) // Revision and favorite flags
            }
            if (!player && version >= 88) {
                val sections = buffer.short.toInt()
                require(sections in 2..64)
                val header = buffer.int
                val next = buffer.int
                buffer.skip((sections - 2) * 4)
                val tiles = buffer.short.toInt()
                require(tiles >= 0 && header == buffer.position() + (tiles + 7) / 8)
                require(header < next && next <= size && header < buffer.limit())
                buffer.limit(minOf(next, buffer.limit())).position(header)
            }
            val name = buffer.string().also { require(it.isNotBlank() && it.none(Char::isISOControl)) }
            try {
                when {
                    player && version >= 138 -> SavePreviewMetadata(name, portrait = portrait(buffer, version))
                    !player && version in 269..279 -> SavePreviewMetadata(name, worldIcon = worldIcon(buffer))
                    else -> SavePreviewMetadata(name)
                }
            } catch (_: Exception) { SavePreviewMetadata(name) }
        } catch (_: Exception) { fallback }
    }

    private fun portrait(b: ByteBuffer, version: Int): Portrait {
        require(b.u8() in 0..3)
        b.skip(8) // Play time
        val hair = b.int.also { require(it in 0..255) }
        b.skip(4) // Hair dye and accessory visibility
        val variant = b.u8().also { require(it in 0..15) }
        b.skip(4 * 4) // Current/base life and mana
        b.flag() // Extra accessory slot
        if (version >= 229) repeat(2) { b.flag() } // Biome torches
        if (version >= 256) b.flag() // Artisan bread
        if (version >= 260) repeat(6) { b.flag() } // Shimmer upgrades
        if (version >= 182) b.flag() // DD2 completion
        b.skip(4) // Tax money
        if (version >= 254) b.skip(8) // Death counters
        return Portrait(variant, hair, b.rgb(), b.rgb(), b.rgb())
    }

    private fun worldIcon(b: ByteBuffer): String {
        b.string() // Seed text
        b.skip(8 + 16 + 7 * 4) // Generator version, GUID, world id, bounds and dimensions
        require(b.int in 0..3)
        val drunk = b.flag()
        val worthy = b.flag()
        val anniversary = b.flag()
        val constant = b.flag()
        val bees = b.flag()
        val remix = b.flag()
        val traps = b.flag()
        val everything = b.flag()
        b.skip(8 + 1 + 19 * 4 + 3 * 8) // Creation time, moon type, backgrounds, spawn, layers and time
        b.flag()
        b.skip(4) // Moon phase
        repeat(2) { b.flag() }
        b.skip(8) // Dungeon coordinates
        val crimson = b.flag()
        repeat(20) { b.flag() } // Bosses, rescued NPCs, invasions, orb and meteor
        b.skip(1 + 4) // Shadow orb count, altar count
        val hallow = if (b.flag()) "Hallow" else ""
        val evil = if (crimson) "Crimson" else "Corruption"
        val variant = when {
            everything -> "Everything"
            drunk -> "CorruptionCrimson"
            worthy -> evil + "FTW"
            bees -> evil + "NotTheBees"
            anniversary -> evil + "Anniversary"
            constant -> evil + "DontStarve"
            remix -> evil + "Remix"
            traps -> evil + "Traps"
            else -> evil
        }
        return "Images/UI/Icon$hallow$variant"
    }

    private fun ByteBuffer.u8() = get().toInt() and 255
    private fun ByteBuffer.flag() = u8().also { require(it <= 1) } == 1
    private fun ByteBuffer.skip(bytes: Int) { position(position() + bytes) }
    private fun ByteBuffer.rgb() = (0xff shl 24) or (u8() shl 16) or (u8() shl 8) or u8()
    private fun ByteBuffer.string(): String {
        var count = u8()
        if (count >= 128) count = (count and 127) or (u8() shl 7)
        require(count <= 1024 && count <= remaining())
        val view = slice().also { it.limit(count) }
        skip(count)
        return Charsets.UTF_8.newDecoder().decode(view).toString()
    }
}
