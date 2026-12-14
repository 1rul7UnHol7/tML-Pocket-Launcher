package app.com.tmlpocket.feature.installation

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavePreviewMetadataTest {
    @get:Rule val temp = TemporaryFolder()

    private fun header(type: Int, version: Int = 279): ByteBuffer = ByteBuffer.allocate(512)
        .order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(version)
            put("relogic".toByteArray())
            put(type.toByte())
            putInt(7)
            putLong(0)
        }

    private fun ByteBuffer.string(value: String) {
        val bytes = value.toByteArray()
        if (bytes.size >= 128) put((bytes.size or 128).toByte())
        put((if (bytes.size >= 128) bytes.size ushr 7 else bytes.size).toByte())
        put(bytes)
    }

    private fun player(name: String): File {
        val b = header(3).apply {
            string(name)
            put(0); putLong(42); putInt(16); putInt(0); put(7)
            listOf(100, 100, 20, 20).forEach { putInt(it) }
            repeat(11) { put(0) }
            putInt(10000); putInt(2); putInt(1)
            put(byteArrayOf(11,12,13, 21,22,23, 31,32,33))
        }
        val key = "h3y_gUyZ".toByteArray(Charsets.UTF_16LE)
        val encrypted = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(b.array(), 0, b.position())
        return temp.newFile("disk-name.plr").apply { writeBytes(encrypted) }
    }

    @Test fun decryptsPlayerNameAndSavedColors() {
        val name = "蓝".repeat(44)
        val result = SaveMetadataReader.read(player(name))
        assertEquals(name, result.name)
        assertEquals(Portrait(7, 16, 0xff0b0c0d.toInt(), 0xff151617.toInt(), 0xff1f2021.toInt()), result.portrait)
    }

    private fun world(flags: ByteArray, crimson: Boolean, hardmode: Boolean): ByteArray {
        val b = header(2)
        b.putShort(2); b.putInt(40); b.putInt(512); b.putShort(32); b.putInt(0)
        b.string("The Quiet Hollow"); b.string("seed")
        b.putLong(0); b.put(ByteArray(16)); repeat(7) { b.putInt(0) }; b.putInt(1)
        b.put(flags); b.putLong(0); b.put(0); repeat(19) { b.putInt(0) }; repeat(3) { b.putDouble(0.0) }
        b.put(1); b.putInt(0); b.put(0); b.put(0); b.putInt(0); b.putInt(0)
        b.put(if (crimson) 1.toByte() else 0.toByte()); repeat(20) { b.put(0) }; b.put(0); b.putInt(0)
        b.put(if (hardmode) 1.toByte() else 0.toByte())
        return b.array()
    }

    @Test fun selectsWorldArtFromProgressionAndSeedFlags() {
        val file = temp.newFile("different.wld")
        fun icon(flags: ByteArray, crimson: Boolean, hardmode: Boolean): String? {
            file.writeBytes(world(flags, crimson, hardmode))
            return SaveMetadataReader.read(file).also { assertEquals("The Quiet Hollow", it.name) }.worldIcon
        }
        assertEquals("Images/UI/IconCrimson", icon(ByteArray(8), true, false))
        assertEquals("Images/UI/IconHallowCorruptionRemix", icon(ByteArray(8).apply { this[5] = 1 }, false, true))
        assertEquals("Images/UI/IconHallowEverything", icon(ByteArray(8) { 1 }, true, true))
    }

    @Test fun rejectsMismatchedTypesFutureHeadersAndInvalidSectionPointers() {
        val save = temp.newFile("damaged.wld")
        val data = world(ByteArray(8), true, false)
        for (bad in listOf(header(3).array(), header(2, 999).array(), data.copyOf(25),
            data.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(26, Int.MAX_VALUE) })) {
            save.writeBytes(bad)
            assertEquals(SavePreviewMetadata("damaged"), SaveMetadataReader.read(save))
        }
    }

    @Test fun keepsReadableNameIfAppearanceIsCorrupt() {
        val save = temp.newFile("safe.wld")
        val bytes = world(ByteArray(8) { 127 }, true, false)
        save.writeBytes(bytes)
        val result = SaveMetadataReader.read(save)
        assertEquals("The Quiet Hollow", result.name)
        assertNull(result.worldIcon)
    }
}
