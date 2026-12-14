package app.com.tmlpocket.feature.installation

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Published by the game process on return to title. A cache miss always works offline. */
internal object WorldPreviews {
    private const val FORMAT = 1
    private fun fingerprint(file: File, mod: File?, check: () -> Unit): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        for (part in listOfNotNull(file, mod)) {
            require(Files.isRegularFile(part.toPath(), NOFOLLOW_LINKS))
            val size = part.length()
            require(size in 1..(512L shl 20))
            digest.update("$size:".toByteArray())
            Files.newInputStream(part.toPath(), NOFOLLOW_LINKS).use { stream ->
                var total = 0L
                while (true) {
                    check()
                    val n = stream.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= size)
                    digest.update(buffer, 0, n)
                }
                require(total == size)
            }
        }
        return digest.digest()
    }

    // WorldPreviewCapture publishes RGB blocks, not the player's exploration map. Stream
    // them straight into the scene so even a large world needs no second full RGB array.
    fun readGameMap(file: File, check: () -> Unit,
                    draw: (Int, Int, Int, Int, IntArray) -> Unit): WorldHeader? {
        val worlds = file.parentFile ?: return null
        if (!worlds.name.equals("Worlds", true)) return null
        val dir = File(worlds.parentFile, ".world-previews").toPath()
        val path = dir.resolve(file.name + ".gz")
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        return try {
            val h = WorldFile.read(file)
            require(h.width.toLong() * h.height <= 40_000_000 && Files.size(path) in 1..(128L shl 20))
            val mod = File(worlds, file.nameWithoutExtension + ".twld").takeIf { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
            val key = fingerprint(file, mod, check)
            DataInputStream(GZIPInputStream(Files.newInputStream(path, NOFOLLOW_LINKS).buffered(65536), 65536)).use { input ->
                require(input.readInt() == 0x574d5031 && ByteArray(32).also(input::readFully).contentEquals(key))
                require(input.readInt() == h.width && input.readInt() == h.height)
                val block = 512
                val bytes = ByteArray(block * block * 3)
                val colors = IntArray(block * block)
                for (x in 0 until h.width step block) for (y in 0 until h.height step block) {
                    check()
                    val w = minOf(block, h.width - x)
                    val height = minOf(block, h.height - y)
                    input.readFully(bytes, 0, w * height * 3)
                    var p = 0
                    for (i in 0 until w * height) {
                        colors[i] = -0x1000000 or ((bytes[p++].toInt() and 255) shl 16) or
                            ((bytes[p++].toInt() and 255) shl 8) or (bytes[p++].toInt() and 255)
                    }
                    draw(x, y, w, height, colors)
                }
                require(input.read() == -1)
            }
            h
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null } // Discard the partial scene; use the offline renderer.
    }

    fun load(cacheDir: File, file: File, check: () -> Unit): WorldAtlas {
        val sidecar = File(file.parentFile, file.nameWithoutExtension + ".twld")
        val mod = sidecar.takeIf { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
        val key = fingerprint(file, mod, check)
        val name = MessageDigest.getInstance("SHA-256").digest(file.canonicalPath.toByteArray()).joinToString("") { "%02x".format(it) }
        val path = File(cacheDir, "world-$name.gz").toPath()
        if (Files.isRegularFile(path, NOFOLLOW_LINKS)) try {
            val atlas = DataInputStream(GZIPInputStream(Files.newInputStream(path, NOFOLLOW_LINKS).buffered(65536), 65536)).use { input ->
                require(input.readInt() == FORMAT && ByteArray(32).also { input.readFully(it) }.contentEquals(key))
                WorldAtlas.restore(WorldFile.read(file), input)
            }
            check()
            return atlas
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* Rebuild stale or truncated previews. */ }
        val atlas = WorldAtlas.load(file, mod, check)
        require(key.contentEquals(fingerprint(file, mod, check)) && (mod != null) == Files.isRegularFile(sidecar.toPath(), NOFOLLOW_LINKS))
        if (!atlas.incomplete) try {
            val tmp = Files.createTempFile(cacheDir.toPath(), "world-", ".part")
            try {
                DataOutputStream(GZIPOutputStream(Files.newOutputStream(tmp, NOFOLLOW_LINKS).buffered(65536), 65536)).use { output ->
                    output.writeInt(FORMAT)
                    output.write(key)
                    output.writeInt(atlas.modBlocks)
                    output.write(atlas.pixels)
                }
                check()
                Files.move(tmp, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally { Files.deleteIfExists(tmp) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* Cache storage is optional. */ }
        return atlas
    }
}
