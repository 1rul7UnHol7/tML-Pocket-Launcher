package app.com.tmlpocket.feature.stores.deck

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.net.Inet4Address
import java.util.UUID
import kotlin.concurrent.thread

/** Expose only Android's default connection to this Steam session. */
internal class DeckNetwork(context: Context) : Closeable {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val wifi = app.getSystemService(WifiManager::class.java)
    private val id = UUID.randomUUID().toString().replace("-", "")
    private val worker = HandlerThread("deck-network")
    private val peers = mutableMapOf<LocalSocket, DeckNetworkBus>()
    private var state = DeckNetworkState()
    private var server: LocalServerSocket? = null
    private var monitoring = false
    private var listening = false
    private var closed = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh()
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = refresh()
        override fun onLost(network: Network) = refresh()
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    fun start(steam: ProcessBuilder) {
        try {
            val endpoint = "deck-network-$id"
            val socket = LocalServerSocket(endpoint)
            server = socket
            state = snapshot()
            worker.start()
            val handler = Handler(worker.looper)
            connectivity?.registerDefaultNetworkCallback(callback, handler)
            monitoring = true
            val filter = IntentFilter(WifiManager.RSSI_CHANGED_ACTION)
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(receiver, filter, null, handler)
            }
            listening = true
            thread(name = "deck-bus", isDaemon = true) { accept(socket) }
            steam.environment()["DBUS_SYSTEM_BUS_ADDRESS"] = "unix:abstract=$endpoint"
        } catch (error: Exception) {
            // An unavailable status indicator must not prevent Steam from starting.
            Log.w("DeckNetwork", "Network status unavailable: ${error.javaClass.simpleName}")
            close()
        }
    }

    @Suppress("DEPRECATION")
    private fun snapshot(): DeckNetworkState {
        val manager = connectivity ?: return DeckNetworkState()
        val network = manager.activeNetwork ?: return DeckNetworkState()
        val caps = manager.getNetworkCapabilities(network) ?: return DeckNetworkState()
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> DeckTransport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> DeckTransport.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> DeckTransport.ETHERNET
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> DeckTransport.VPN
            else -> DeckTransport.OTHER
        }
        val info = if (transport == DeckTransport.WIFI) {
            val active = if (Build.VERSION.SDK_INT >= 29) caps.transportInfo as? WifiInfo else null
            active ?: try { wifi?.connectionInfo } catch (_: SecurityException) { null }
        } else null
        val rssi = info?.rssi ?: if (Build.VERSION.SDK_INT >= 29) caps.signalStrength else Int.MIN_VALUE
        val link = manager.getLinkProperties(network)
        val address = link?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        val router = link?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
        return DeckNetworkState(
            transport,
            validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            portal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
            metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            strength = if (transport == DeckTransport.WIFI) DeckNetworkState.signalPercent(rssi) else null,
            frequency = info?.frequency?.coerceAtLeast(0) ?: 0,
            bitrate = (info?.linkSpeed ?: 0).coerceIn(0, 100000) * 1000,
            deviceName = link?.interfaceName ?: "android",
            ip4 = address?.let { DeckIp4(it.address.hostAddress ?: return@let null, it.prefixLength, router?.hostAddress.orEmpty()) },
        )
    }

    private fun refresh() {
        val next = try { snapshot() } catch (_: SecurityException) { DeckNetworkState() }
        val clients = synchronized(peers) {
            if (closed || state == next) return
            state = next
            peers.toMap()
        }
        for ((socket, bus) in clients) {
            try { bus.update(next) } catch (_: java.io.IOException) { runCatching { socket.close() } }
        }
    }

    private fun accept(listener: LocalServerSocket) {
        var number = 0
        while (true) {
            val socket = runCatching { listener.accept() }.getOrNull() ?: return
            try {
                val bus = DeckNetworkBus(id, ":1.${++number}", socket.outputStream)
                val accepted = synchronized(peers) {
                    if (closed || peers.size >= 16 || socket.peerCredentials.uid != Process.myUid()) false
                    else {
                        bus.update(state)
                        peers[socket] = bus
                        true
                    }
                }
                if (accepted) thread(name = "deck-network-peer", isDaemon = true) { serve(socket, bus) }
                else socket.close()
            } catch (_: java.io.IOException) {
                runCatching { socket.close() }
            }
        }
    }

    private fun serve(socket: LocalSocket, bus: DeckNetworkBus) {
        try {
            socket.soTimeout = 3000
            val input = DataInputStream(socket.inputStream.buffered())
            bus.authenticate(input)
            socket.soTimeout = 0
            while (true) {
                val call = DeckBusCall.read(input) ?: continue
                bus.respond(call)
            }
        } catch (_: EOFException) {
            // Normal guest shutdown.
        } catch (error: Exception) {
            Log.d("DeckNetwork", "Network peer closed: ${error.javaClass.simpleName}")
        } finally {
            synchronized(peers) { peers.remove(socket) }
            runCatching { socket.close() }
        }
    }

    override fun close() {
        val sockets = synchronized(peers) {
            if (closed) return
            closed = true
            peers.keys.toList()
        }
        if (monitoring) connectivity?.unregisterNetworkCallback(callback)
        if (listening) app.unregisterReceiver(receiver)
        worker.quitSafely()
        runCatching { server?.close() }
        for (socket in sockets) runCatching { socket.close() }
    }
}
