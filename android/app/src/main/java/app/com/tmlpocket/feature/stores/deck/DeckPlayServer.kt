package app.com.tmlpocket.feature.stores.deck

import android.content.Context
import android.net.LocalServerSocket
import android.os.Process
import android.system.Os
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal class DeckPlayGate(
    session: String,
    private val uid: Int,
    private val loggedIn: () -> Boolean,
) {
    private val claimed = AtomicBoolean()
    val frame = "TML1 1281930 $session\n".toByteArray(Charsets.US_ASCII)

    fun accept(sender: Int, message: ByteArray): Boolean =
        sender == uid && frame.contentEquals(message) && loggedIn() && claimed.compareAndSet(false, true)

    fun retry() = claimed.set(false)
}

/** One private endpoint per Steam session. The game path and arguments stay in Android. */
internal class DeckPlayServer(
    private val runtime: File,
    loggedIn: () -> Boolean,
    private val play: () -> Unit,
) : Closeable {
    private val session = UUID.randomUUID().toString()
    private val gate = DeckPlayGate(session, Process.myUid(), loggedIn)
    private val server = LocalServerSocket("tml-play-$session")
    private val endpoint = File(runtime, "play.endpoint")

    fun start(context: Context, client: File) {
        val tool = File(client, "compatibilitytools.d/tml-pocket-arm64")
        check(tool.isDirectory || tool.mkdirs())
        for (name in listOf("launch", "toolmanifest.vdf", "compatibilitytool.vdf")) {
            val temp = File.createTempFile("tml", ".tmp", tool)
            try {
                context.assets.open("steam/tool/$name").use { input ->
                    temp.outputStream().use { input.copyTo(it) }
                }
                Os.chmod(temp.path, if (name == "launch") 448 else 384)
                Os.rename(temp.path, File(tool, name).path)
            } finally {
                temp.delete()
            }
        }
        endpoint.writeText(session)
        thread(name = "deck-play", isDaemon = true) {
            while (true) {
                val peer = runCatching { server.accept() }.getOrNull() ?: break
                var accepted = false
                peer.use {
                    runCatching {
                        it.soTimeout = 3000
                        val frame = ByteArray(gate.frame.size)
                        DataInputStream(it.inputStream).readFully(frame)
                        if (!gate.accept(it.peerCredentials.uid, frame)) return@runCatching
                        try {
                            it.outputStream.write('A'.code)
                            accepted = true
                        } finally {
                            if (!accepted) gate.retry()
                        }
                    }
                }
                if (accepted) {
                    play()
                    break
                }
            }
        }
    }

    override fun close() {
        server.close()
        endpoint.delete()
    }
}
