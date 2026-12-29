package app.com.tmlpocket.feature.stores.deck

import android.os.FileObserver
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ

/** Observe only new tModLoader startup transitions. The Android launcher selects
 * and verifies the instance. Online launches wait for the cloud and stats stages. */
internal class DeckPlayMonitor(client: File, online: Boolean, play: () -> Unit) : Closeable {
    private val logs = File(client, "logs").apply { mkdirs() }
    private val file = File(logs, "console_log.txt")
    private val events = SteamPlayEvents(file, online)
    @Suppress("DEPRECATION")
    private val observer = object : FileObserver(logs.path, FileObserver.MODIFY or FileObserver.CREATE or FileObserver.MOVED_TO) {
        override fun onEvent(event: Int, path: String?) {
            if (path == file.name && events.readNewLines(event == MOVED_TO)) play()
        }
    }

    init {
        if (Files.isDirectory(logs.toPath(), NOFOLLOW_LINKS)) observer.startWatching()
    }

    override fun close() = observer.stopWatching()
}

internal class SteamPlayEvents(private val file: File, online: Boolean = false) {
    private val task = if (online) "ProcessingShaderCache" else "CheckShaderDepotManifest"
    private var offset = file.length()
    private val marker = Regex(
        """(?m)^\[[0-9: -]+] GameAction \[AppID 1281930, ActionID [0-9]+] : LaunchApp changed task to $task with ""\r?$"""
    )

    // Ignore previous sessions and bound work on the shared FileObserver thread.
    fun readNewLines(replaced: Boolean = false): Boolean {
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return false
        try {
            FileChannel.open(file.toPath(), READ, NOFOLLOW_LINKS).use { channel ->
                val end = channel.size()
                if (replaced) {
                    offset = end
                    return false
                }
                if (offset > end) offset = 0
                val start = maxOf(offset, end - 8192)
                if (start == end) return false
                val bytes = ByteArray((end - start).toInt())
                val count = channel.read(ByteBuffer.wrap(bytes), start)
                if (count <= 0) return false
                val complete = bytes.lastIndexOf('\n'.code.toByte()) + 1
                offset = start + complete
                return complete > 0 && marker.containsMatchIn(String(bytes, 0, complete, Charsets.US_ASCII))
            }
        } catch (_: IOException) {
            return false // The compatibility tool can still deliver the library request.
        }
    }
}
