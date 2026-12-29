package app.com.tmlpocket.feature.stores.deck

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream

class SteamVzTest {
    @get:Rule val temp = TemporaryFolder()
    private val body = ByteArray(90_000) { it.toByte() }

    private fun encoded(size: Int = body.size, dict: Int = 32 shl 20, crc: Int = 0): ByteArray {
        val buffer = ByteArrayOutputStream()
        val checksum = CRC32().apply { update(body) }.value.toInt()
        val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        header.put("VZa".toByteArray()).putInt(0).put(0x5d).putInt(dict)
        buffer.write(header.array())
        LZMAOutputStream(buffer, LZMA2Options(1), true).use { it.write(body) }
        buffer.write(ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(checksum xor crc).putInt(size).put("zv".toByteArray()).array())
        return buffer.toByteArray()
    }

    @Test fun validatesValveEnvelopeAndLimitsOutput() {
        val source = temp.newFile()
        val output = temp.newFile()
        source.writeBytes(encoded())
        SteamVz.unpack(source, output)
        assertArrayEquals(body, output.readBytes())
        for (invalid in listOf(encoded(crc = 1), encoded(size = body.size - 1), encoded(dict = 64 shl 20),
            encoded(size = Int.MAX_VALUE), encoded().dropLast(1).toByteArray())) {
            source.writeBytes(invalid)
            assertThrows(IOException::class.java) { SteamVz.unpack(source, output) }
        }
        source.writeBytes(encoded())
        try {
            Thread.currentThread().interrupt()
            assertThrows(InterruptedIOException::class.java) { SteamVz.unpack(source, output) }
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun onlyUseSmallerNamedAndHashedAlternatives() {
        val name = "resources_all"
        val sha = "a".repeat(64)
        fun parse(file: String, hash: String = sha) = SteamManifest.parse("test", """
            "version" "1"
            "$name" { "file" "normal.zip" "sha2" "$sha" "size" "100" "zipvz" "$file" "sha2vz" "$hash" }
        """.trimIndent())
        val file = "$name.zip.vz.example_70"
        val manifest = parse(file)
        val zip = manifest.parts.single()
        assertEquals(100L, zip.size)
        assertEquals(SteamPackage(name, file, 70, sha), manifest.compressed[zip])
        assertTrue(parse(file, "invalid").compressed.isEmpty())
        assertTrue(parse("../$file").compressed.isEmpty())
        assertTrue(parse(file + "0").compressed.isEmpty())
    }
}
