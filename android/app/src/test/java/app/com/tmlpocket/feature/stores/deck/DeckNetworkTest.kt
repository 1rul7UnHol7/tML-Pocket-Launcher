package app.com.tmlpocket.feature.stores.deck

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class DeckNetworkTest {
    private val wifi = DeckNetworkState(
        DeckTransport.WIFI, validated = true, strength = 82, frequency = 5785, bitrate = 866000,
        ip4 = DeckIp4("192.0.2.7", 24, "192.0.2.1"),
    )

    @Test fun rssiUsesTheAndroidScaleAndRejectsMissingReadings() {
        assertEquals(100, DeckNetworkState.signalPercent(-42))
        assertEquals(55, DeckNetworkState.signalPercent(-75))
        assertEquals(0, DeckNetworkState.signalPercent(-105))
        for (rssi in listOf(-127, Int.MIN_VALUE, 0, 127)) assertNull(DeckNetworkState.signalPercent(rssi))
    }

    @Test fun activeConnectionAndDeviceReferenceTheSameAddress() {
        val objects = wifi.objects()
        val device = objects.getValue(wifi.device).getValue("$NM.Device")
        val active = objects.getValue(NM_ACTIVE).getValue("$NM.Connection.Active")
        val config = active.getValue("Ip4Config")
        assertEquals(config, device["Ip4Config"])
        val path = config.value as String
        val ip = objects.getValue(path).getValue("$NM.IP4Config")
        assertEquals(DeckBusProperty("s", "192.0.2.1"), ip["Gateway"])
        assertEquals("aa{sv}", ip.getValue("AddressData").type)
        val down = wifi.copy(transport = DeckTransport.NONE).objects()
        assertFalse(path in down)
        assertEquals(DeckBusProperty("(uu)", 100 to 0), device["StateReason"])
        val offline = DeckNetworkState()
        assertEquals(DeckBusProperty("(uu)", 30 to 0), offline.objects()[offline.device]?.get("$NM.Device")?.get("StateReason"))
    }

    @Test fun connectedAccessPointHasAByteSignalAndNoHardwareAddress() {
        val objects = wifi.objects()
        val device = objects.getValue(wifi.device).getValue(NM_WIRELESS)
        val ap = objects.getValue(NM_AP).getValue("$NM.AccessPoint")
        assertEquals(DeckBusProperty("o", NM_AP), device["ActiveAccessPoint"])
        assertEquals(DeckBusProperty("y", 82), ap["Strength"])
        assertEquals(DeckBusProperty("ay", "Wi-Fi"), ap["Ssid"])
        assertFalse("HwAddress" in ap)
        assertEquals(DeckBusProperty("o", NM_ACTIVE), objects[NM_ROOT]?.get(NM)?.get("PrimaryConnection"))
        assertEquals(70, wifi.state)
        assertEquals(4, wifi.connectivity)
    }

    @Test fun lossAndCellularHandoffDropTheAccessPoint() {
        val disconnected = DeckNetworkState()
        assertEquals(20, disconnected.state)
        assertEquals(1, disconnected.connectivity)
        assertEquals(2, wifi.copy(validated = false, portal = true).connectivity)
        assertEquals(3, wifi.copy(validated = false).connectivity)
        assertFalse(NM_ACTIVE in disconnected.objects())
        assertFalse(NM_PROFILE in disconnected.objects())
        for (transport in DeckTransport.entries.filter { it != DeckTransport.WIFI }) {
            val changed = wifi.copy(transport = transport)
            assertFalse(NM_AP in changed.objects())
            assertFalse(wifi.device in changed.objects())
            assertFalse(NM_WIRELESS in changed.objects().getValue(changed.device))
        }
    }

    private val output = ByteArrayOutputStream()
    private val bus = DeckNetworkBus("test", ":1.1", output)
    private val dbus = "org.freedesktop.DBus"

    @Test fun acceptsDeferredExternalIdentityFromGlib() {
        val commands = "AUTH\r\nAUTH EXTERNAL\r\nDATA\r\nNEGOTIATE_UNIX_FD\r\nBEGIN\r\n"
        bus.authenticate(DataInputStream((byteArrayOf(0) + commands.toByteArray()).inputStream()))
        assertEquals("REJECTED EXTERNAL\r\nDATA\r\nOK test\r\nERROR Unsupported command\r\n", output.toString("UTF-8"))
    }

    private fun call(api: String, method: String, vararg args: String, path: String = NM_ROOT): ByteArray {
        output.reset()
        bus.respond(DeckBusCall(123, if (api == dbus) dbus else NM, path, api, method, args.toList(), true))
        return output.toByteArray()
    }

    private fun body(frame: ByteArray): ByteBuffer {
        val bytes = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(2, bytes.get(1).toInt())
        val offset = 16 + ((bytes.getInt(12) + 7) and -8)
        assertEquals(frame.size - offset, bytes.getInt(4))
        bytes.position(offset)
        return bytes
    }

    @Test fun servesLibnmDiscoveryAndReadOnlyProperties() {
        val auth = byteArrayOf(0) + "AUTH EXTERNAL 31\r\nNEGOTIATE_UNIX_FD\r\nBEGIN\r\n".toByteArray()
        bus.authenticate(DataInputStream(auth.inputStream()))
        assertTrue(output.toString("UTF-8").startsWith("OK test\r\nERROR "))
        call(dbus, "Hello")
        bus.update(wifi)
        val objects = body(call("$dbus.ObjectManager", "GetManagedObjects"))
        assertEquals(objects.remaining() - 8, objects.int)
        val strength = body(call("$dbus.Properties", "Get", "$NM.AccessPoint", "Strength", path = NM_AP))
        assertArrayEquals(byteArrayOf(1, 'y'.code.toByte(), 0, 82), ByteArray(4).also { strength.get(it) })
        assertEquals(3, call("$dbus.Properties", "Set")[1].toInt())
        assertEquals(3, call(NM_WIRELESS, "RequestScan")[1].toInt())
    }

    @Test fun libnmReadsAlignedDeviceStateAcrossHandoffAndReconnect() {
        call(dbus, "Hello")
        val mobile = DeckNetworkState(DeckTransport.CELLULAR, validated = true, metered = true)
        for (next in listOf(wifi, mobile, DeckNetworkState(), wifi.copy(strength = 39))) {
            bus.update(next)
            val offline = next.transport == DeckTransport.NONE
            val reason = body(call("$dbus.Properties", "Get", "$NM.Device", "StateReason", path = next.device))
            val signature = byteArrayOf(4) + "(uu)".toByteArray() + byteArrayOf(0, 0, 0)
            assertArrayEquals(signature, ByteArray(8).also { reason.get(it) })
            assertEquals(if (offline) 30 else 100, reason.int)
            assertEquals(0, reason.int)
            assertEquals(0, reason.remaining())
            assertEquals(if (offline) 1 else 4, body(call(NM, "CheckConnectivity")).int)
            val ap = call("$dbus.Properties", "Get", "$NM.AccessPoint", "Strength", path = NM_AP)
            if (next.transport == DeckTransport.WIFI) {
                assertEquals(next.strength, body(ap).get(ap.lastIndex).toInt())
            } else {
                assertEquals(3, ap[1].toInt())
            }
        }
    }

    @Test fun readsAlignedPropertyQueriesAndPreservesFrameBoundaries() {
        val api = "$dbus.Properties"
        DeckBusMessage().send(output, 87, ":1.1", NM, path = NM_AP, api = api, signal = "Get", type = "ss") {
            string("$NM.AccessPoint")
            string("Strength")
        }
        // Calls and signals use the same path, interface and member headers.
        val frame = output.toByteArray().apply { this[1] = 1; this[2] = 0 }
        val input = DataInputStream((frame + frame).inputStream())
        repeat(2) {
            val request = DeckBusCall.read(input)
            assertEquals(DeckBusCall(87, NM, NM_AP, api, "Get", listOf("$NM.AccessPoint", "Strength"), true), request)
        }
        assertEquals(-1, input.read())
    }

    @Test fun changesEmitSignalsOnceAndStopWhenUnsubscribed() {
        call(dbus, "Hello")
        bus.update(wifi)
        val match = "type='signal',sender=':1.0'"
        call(dbus, "AddMatch", match)
        output.reset()
        bus.update(wifi)
        assertEquals(0, output.size())
        bus.update(wifi.copy(strength = 23))
        assertEquals(4, output.toByteArray()[1].toInt())
        assertTrue(output.toString("UTF-8").contains("PropertiesChanged"))
        assertTrue(output.toString("UTF-8").contains("Strength"))
        output.reset()
        bus.update(DeckNetworkState())
        assertTrue(output.toString("UTF-8").contains("InterfacesRemoved"))
        call(dbus, "RemoveMatch", match)
        output.reset()
        bus.update(wifi)
        assertEquals(0, output.size())
    }

    @Test fun invalidFramesAndMissingAuthenticationAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            val begin = byteArrayOf(0) + "BEGIN\r\n".toByteArray()
            bus.authenticate(DataInputStream(begin.inputStream()))
        }
        val huge = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x0100016c).putInt(Int.MAX_VALUE).putInt(1).putInt(0)
        assertThrows(IllegalArgumentException::class.java) {
            DeckBusCall.read(DataInputStream(huge.array().inputStream()))
        }
    }
}
