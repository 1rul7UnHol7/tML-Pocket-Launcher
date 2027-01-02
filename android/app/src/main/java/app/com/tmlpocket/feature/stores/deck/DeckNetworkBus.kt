package app.com.tmlpocket.feature.stores.deck

import java.io.DataInputStream
import java.io.OutputStream

private const val BUS = "org.freedesktop.DBus"
private const val MANAGER = "$BUS.ObjectManager"
private const val PROPERTIES = "$BUS.Properties"
private const val OWNER = ":1.0"
private const val PARENT = "/org/freedesktop"

private fun DeckBusMessage.properties(items: DeckProperties) = dictionary(items) { variant(it) }
private fun DeckBusMessage.interfaces(items: DeckInterfaces) = dictionary(items) { properties(it) }

/** A private, single-service system bus. Do not forward messages or accept network mutations. */
internal class DeckNetworkBus(private val id: String, private val peer: String, private val output: OutputStream) {
    private var serial = 0
    private var hello = false
    private var state = DeckNetworkState()
    private var objects = state.objects()
    private val subscriptions = mutableSetOf<String>()

    fun authenticate(input: DataInputStream) {
        require(input.readUnsignedByte() == 0)
        var authorized = false
        var waitingForData = false
        repeat(12) {
            val line = StringBuilder()
            while (true) {
                val next = input.readUnsignedByte()
                if (next == 10) break
                require(line.length < 1024)
                line.append(next.toChar())
            }
            val command = line.toString().trimEnd().split(' ')
            val reply = when (command.first()) {
                "AUTH" -> {
                    // GLib can defer its EXTERNAL identity until a DATA challenge.
                    val external = command.getOrNull(1) == "EXTERNAL"
                    waitingForData = external && command.size == 2
                    authorized = external && !waitingForData
                    when { authorized -> "OK $id"; waitingForData -> "DATA"; else -> "REJECTED EXTERNAL" }
                }
                "DATA" -> {
                    require(waitingForData)
                    waitingForData = false
                    authorized = true
                    "OK $id"
                }
                "BEGIN" -> { require(authorized); return }
                "CANCEL" -> { authorized = false; waitingForData = false; "REJECTED EXTERNAL" }
                else -> "ERROR Unsupported command"
            }
            output.write("$reply\r\n".toByteArray())
        }
        error("No D-Bus handshake")
    }

    @Synchronized fun respond(call: DeckBusCall) {
        val bus = call.destination == BUS || call.api == BUS
        val sender = if (bus) BUS else OWNER
        fun reply(type: String = "", body: DeckBusMessage.() -> Unit = {}) {
            if (call.needsReply) DeckBusMessage().send(output, ++serial, sender, peer, call.serial, type = type, body = body)
        }
        fun fail(name: String) {
            if (call.needsReply) DeckBusMessage().send(output, ++serial, BUS, peer, call.serial, error = "$BUS.Error.$name")
        }
        val arg = call.args.firstOrNull()
        if (!hello) {
            require(bus && call.method == "Hello")
            hello = true
            reply("s") { string(peer) }
            return
        }
        if (bus) {
            val owner = when (arg) { NM, OWNER -> OWNER; BUS -> BUS; peer -> peer; else -> null }
            when (call.method) {
                "GetNameOwner" -> if (owner == null) fail("NameHasNoOwner") else reply("s") { string(owner) }
                "NameHasOwner" -> reply("b") { uint(if (owner != null) 1 else 0) }
                "GetId" -> reply("s") { string(id) }
                "ListNames" -> reply("as") { array(4) { listOf(BUS, OWNER, NM, peer).forEach { string(it) } } }
                "ListActivatableNames" -> reply("as") { array(4) {} }
                "AddMatch" -> {
                    if (arg?.contains("NetworkManager") == true || arg?.contains(OWNER) == true ||
                        arg?.contains(MANAGER) == true) subscriptions.add(arg)
                    reply()
                }
                "RemoveMatch" -> { subscriptions.remove(arg); reply() }
                "StartServiceByName" -> if (owner != null) reply("u") { uint(2) } else fail("ServiceUnknown")
                else -> fail("UnknownMethod")
            }
            return
        }
        if (call.destination != NM && call.destination != OWNER) return fail("ServiceUnknown")
        val at = objects[call.path]
        when (call.api to call.method) {
            MANAGER to "GetManagedObjects" -> reply("a{oa{sa{sv}}}") { dictionary(objects) { interfaces(it) } }
            PROPERTIES to "GetAll" -> reply("a{sv}") { properties(at?.get(arg).orEmpty()) }
            PROPERTIES to "Get" -> {
                val value = at?.get(arg)?.get(call.args.getOrNull(1)) ?: return fail("UnknownProperty")
                reply("v") { variant(value) }
            }
            NM to "GetPermissions" -> reply("a{ss}") { array(8) {} }
            NM to "CheckConnectivity" -> reply("u") { uint(state.connectivity) }
            NM to "GetDevices", NM to "GetAllDevices" -> reply("ao") { array(4) { string(state.device) } }
            "$NM.Settings" to "ListConnections" -> reply("ao") { array(4) { if (NM_PROFILE in objects) string(NM_PROFILE) } }
            "$NM.Settings.Connection" to "GetSettings" -> reply("a{sa{sv}}") { interfaces(state.settings()) }
            NM_WIRELESS to "GetAccessPoints", NM_WIRELESS to "GetAllAccessPoints" ->
                reply("ao") { array(4) { if (NM_AP in objects) string(NM_AP) } }
            NM_WIRELESS to "RequestScan", PROPERTIES to "Set" -> fail("AccessDenied")
            else -> fail("UnknownMethod")
        }
    }

    private fun signal(path: String, api: String, name: String, type: String, body: DeckBusMessage.() -> Unit) {
        DeckBusMessage().send(output, ++serial, OWNER, peer, path = path, api = api, signal = name, type = type, body = body)
    }

    @Synchronized fun update(next: DeckNetworkState) {
        if (state == next) return
        val previous = state
        val before = objects
        state = next
        objects = next.objects()
        if (!hello || subscriptions.isEmpty()) return
        for (path in before.keys - objects.keys) {
            signal(PARENT, MANAGER, "InterfacesRemoved", "oas") {
                string(path)
                array(4) { before.getValue(path).keys.forEach { string(it) } }
            }
        }
        for (path in objects.keys - before.keys) {
            signal(PARENT, MANAGER, "InterfacesAdded", "oa{sa{sv}}") {
                string(path)
                interfaces(objects.getValue(path))
            }
        }
        for (path in objects.keys.intersect(before.keys)) {
            for ((api, values) in objects.getValue(path)) {
                val changed = values.filter { (key, value) -> before[path]?.get(api)?.get(key) != value }
                if (changed.isNotEmpty()) signal(path, PROPERTIES, "PropertiesChanged", "sa{sv}as") {
                    string(api)
                    properties(changed)
                    array(4) {}
                }
            }
        }
        if (next.state != previous.state) signal(NM_ROOT, NM, "StateChanged", "u") { uint(next.state) }
        if (NM_PROFILE in objects && next.settings() != previous.settings()) {
            signal(NM_PROFILE, "$NM.Settings.Connection", "Updated", "") {}
        }
    }
}
