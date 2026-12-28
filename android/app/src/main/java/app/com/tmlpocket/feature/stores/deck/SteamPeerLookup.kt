// Adapted from Deck Pocket (LGPL-3.0). See THIRD_PARTY_NOTICES.md.
package app.com.tmlpocket.feature.stores.deck

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import android.system.Os
import android.util.Log
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.FileDescriptor
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.concurrent.thread

internal class SteamPeerLookup : Closeable {
    private data class Owner(val pid: Int, val descriptor: Int, val inode: Long, val peerPort: Int) {
        fun stillOwnsSocket() = runCatching {
            Os.readlink("/proc/$pid/fd/$descriptor") == "socket:[$inode]"
        }.getOrDefault(false)
    }

    private var server: LocalServerSocket? = null

    fun start(): String {
        val endpoint = "deck-peer-" + UUID.randomUUID()
        val socket = LocalServerSocket(endpoint)
        server = socket
        thread(name = "steam-peer-lookup", isDaemon = true) {
            val owners = mutableMapOf<Int, Owner>()
            while (true) {
                val peer = runCatching { socket.accept() }.getOrNull() ?: break
                peer.use {
                    try {
                        if (it.peerCredentials.uid == Process.myUid()) handle(it, owners)
                    } catch (e: Exception) {
                        Log.d("DeckPocket", "Steam peer lookup failed: ${e.javaClass.simpleName}")
                    }
                }
            }
        }
        return endpoint
    }

    private fun handle(peer: LocalSocket, owners: MutableMap<Int, Owner>) {
        peer.soTimeout = 2000
        val input = DataInputStream(peer.inputStream)
        val high = input.readUnsignedByte()
        val rights = peer.ancillaryFileDescriptors.orEmpty()
        try {
            val port = (high shl 8) or input.readUnsignedByte()
            if (port == 0) {
                val fd = rights.singleOrNull() ?: return
                val descriptor = input.readInt()
                if (descriptor < 0) return
                val local = loopbackPort(Os.getsockname(fd)) ?: return
                val remote = loopbackPort(Os.getpeername(fd)) ?: return
                val owner = Owner(peer.peerCredentials.pid, descriptor, Os.fstat(fd).st_ino, remote)
                if (owner.stillOwnsSocket()) owners[local] = owner
                return
            }
            val owner = owners[port]
            if (owner == null || !owner.stillOwnsSocket()) {
                owners.remove(port)

                return
            }
            val parent = File("/proc/${owner.pid}/status").useLines { rows ->
                rows.first { it.startsWith("PPid:") }.substringAfter(':').trim().toInt()
            }
            val response = "p${owner.pid}\nR$parent\nu${Process.myUid()}\nn127.0.0.1:$port->127.0.0.1:${owner.peerPort}\n"
            peer.outputStream.write(response.toByteArray(Charsets.US_ASCII))

        } finally {
            rights.forEach { fd -> runCatching { Os.close(fd) } }
        }
    }

    private fun loopbackPort(address: java.net.SocketAddress?): Int? {
        val inet = address as? InetSocketAddress ?: return null
        return inet.port.takeIf { it > 0 && inet.address.hostAddress == "127.0.0.1" }
    }

    override fun close() {
        server?.close()
        server = null
    }
}
