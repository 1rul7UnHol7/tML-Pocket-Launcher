package app.com.tmlpocket.feature.installation.conversion

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveTexturePreviewTest {
    @get:Rule val temp = TemporaryFolder()

    /** One tall player sheet in an uncompressed LZX block spanning multiple XNB frames. */
    @Test fun readsTallPlayerSheetAcrossFrameBoundaries() {
        val pixels = ByteArray(40 * 784 * 4) { (it % 251).toByte() }
        val reader = "Microsoft.Xna.Framework.Content.Texture2DReader".toByteArray()
        val body = ByteBuffer.allocate(1 + 1 + reader.size + 4 + 2 + 20 + pixels.size)
            .order(ByteOrder.LITTLE_ENDIAN).apply {
                put(1); put(reader.size.toByte()); put(reader); putInt(0); put(0); put(1)
                putInt(0); putInt(40); putInt(784); putInt(1); putInt(pixels.size); put(pixels)
            }.array()
        val frames = ByteArrayOutputStream()
        var offset = 0
        while (offset < body.size) {
            val count = minOf(32768, body.size - offset)
            val prefix = if (offset == 0) {
                // Intel flag 0, block type 3, 24-bit decompressed size and 4 alignment bits.
                val bits = (3 shl 28) or (body.size shl 4)
                ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                    putShort((bits ushr 16).toShort()); putShort(bits.toShort())
                    repeat(3) { putInt(1) }
                }.array()
            } else byteArrayOf()
            val size = prefix.size + count
            frames.write(byteArrayOf((-1).toByte(), (count ushr 8).toByte(), count.toByte(), (size ushr 8).toByte(), size.toByte()))
            frames.write(prefix); frames.write(body, offset, count)
            offset += count
        }
        val file = temp.newFile("Player_Hair_17.xnb")
        frames.write(ByteArray(5)) // Official Windows XNB writes a zero-length terminal frame.
        val xnb = ByteBuffer.allocate(14 + frames.size()).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("XNBw".toByteArray()); put(5); put(0x80.toByte()); putInt(capacity()); putInt(body.size); put(frames.toByteArray())
        }.array()
        file.writeBytes(xnb)
        val image = ByteBuffer.wrap(ConvertedTexturePreview.rawImage(file)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, image.int)
        assertEquals(40, image.int)
        assertEquals(784, image.int)
        assertArrayEquals(pixels, ByteArray(image.remaining()).also { image.get(it) })
        xnb[xnb.lastIndex] = 1
        file.writeBytes(xnb)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { ConvertedTexturePreview.rawImage(file) }
    }
}
