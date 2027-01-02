package app.com.tmlpocket.feature.stores.deck

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ

/** Capture the boundary before Steam starts. Read only on library requests and handoff. */
internal class SteamLoginEvents(private val file: File) {
    private val sessionStart = file.length()

    fun isLoggedIn(): Boolean {
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return false
        try {
            FileChannel.open(file.toPath(), READ, NOFOLLOW_LINKS).use { channel ->
                val end = channel.size()
                val start = maxOf(sessionStart, end - 65536)
                if (end <= start) return false
                val buffer = ByteBuffer.allocate((end - start).toInt())
                channel.position(start)
                while (buffer.hasRemaining()) {
                    if (channel.read(buffer) <= 0) return false
                }
                val lines = String(buffer.array(), Charsets.US_ASCII)
                if (!lines.endsWith('\n')) return false
                var loggedIn = false
                for (line in lines.lineSequence()) {
                    val event = line.substringAfter(" ] ", "")
                    when {
                        event == "Received logon success response" -> loggedIn = true
                        event == "Received logon failure response" ||
                            event.startsWith("SetLoginState: WaitingForCredentials") ||
                            event.startsWith("UI Request: sign out") ||
                            event.startsWith("UI Request: restart") ||
                            event.startsWith("UI Request: cancel login") ||
                            event.startsWith("UI Request: go offline") ||
                            line.contains("] Client version: ") -> loggedIn = false
                    }
                }
                return loggedIn
            }
        } catch (_: IOException) {
            return false
        }
    }
}
