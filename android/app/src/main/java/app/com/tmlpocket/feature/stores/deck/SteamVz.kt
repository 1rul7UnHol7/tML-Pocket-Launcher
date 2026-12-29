package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import org.tukaani.xz.LZMAInputStream

/** Valve VZa wraps a stored ZIP. Keep its central directory for Unix links and executable modes. */
internal object SteamVz {
    private const val HEADER = 12
    private const val TRAILER = 10

    fun unpack(source: File, zip: File) {
        val header = ByteArray(HEADER)
        val trailer = ByteBuffer.allocate(TRAILER).order(ByteOrder.LITTLE_ENDIAN)
        RandomAccessFile(source, "r").use { file ->
            file.readFully(header)
            file.seek(file.length() - TRAILER)
            file.readFully(trailer.array())
        }
        val crc = trailer.int
        val size = trailer.int
        val dict = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(8)
        if (String(header, 0, 3, Charsets.US_ASCII) != "VZa" || trailer.get().toInt() != 'z'.code ||
            trailer.get().toInt() != 'v'.code || size !in 1..(512 shl 20) || dict !in 1..(32 shl 20) ||
            header[7] != 0x5d.toByte()) throw IOException("Invalid Steam VZ header or trailer")
        val checksum = CRC32()
        source.inputStream().buffered(65536).use { input ->
            java.io.DataInputStream(input).readFully(header)
            // Valve includes an end marker. Bound output independently and cap small dictionaries.
            LZMAInputStream(input, -1L, header[7], minOf(size, dict)).use { decoded ->
                zip.outputStream().use { output ->
                    var remaining = size
                    val buffer = ByteArray(65536)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                        val n = decoded.read(buffer)
                        if (n < 0) break
                        if (n > remaining) throw IOException("Steam VZ exceeds declared length")
                        output.write(buffer, 0, n)
                        checksum.update(buffer, 0, n)
                        remaining -= n
                    }
                    if (remaining != 0 || checksum.value.toInt() != crc) throw IOException("Steam VZ checksum mismatch")
                }
            }
        }
    }
}
