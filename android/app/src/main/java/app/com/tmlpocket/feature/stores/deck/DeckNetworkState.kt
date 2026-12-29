package app.com.tmlpocket.feature.stores.deck

internal const val NM = "org.freedesktop.NetworkManager"
internal const val NM_ROOT = "/org/freedesktop/NetworkManager"
internal const val NM_SETTINGS = "$NM_ROOT/Settings"
internal const val NM_PROFILE = "$NM_SETTINGS/1"
internal const val NM_AP = "$NM_ROOT/AccessPoint/1"
internal const val NM_ACTIVE = "$NM_ROOT/ActiveConnection/1"
private const val NM_IP4 = "$NM_ROOT/IP4Config/1"
internal const val NM_WIRELESS = "$NM.Device.Wireless"

internal typealias DeckProperties = Map<String, DeckBusProperty>
internal typealias DeckInterfaces = Map<String, DeckProperties>
internal typealias DeckObjects = Map<String, DeckInterfaces>

internal enum class DeckTransport(val deviceType: Int, val type: String, val label: String) {
    NONE(14, "generic", "Android"),
    WIFI(2, "802-11-wireless", "Wi-Fi"),
    CELLULAR(8, "gsm", "Android"),
    ETHERNET(1, "802-3-ethernet", "Ethernet"),
    VPN(16, "tun", "VPN"),
    OTHER(14, "generic", "Android"),
}

private fun text(value: String) = DeckBusProperty("s", value)
private fun uint(value: Int) = DeckBusProperty("u", value)
private fun flag(value: Boolean) = DeckBusProperty("b", value)
private fun path(value: String) = DeckBusProperty("o", value)
private fun paths(value: String?) = DeckBusProperty("ao", listOfNotNull(value))

internal data class DeckIp4(val address: String, val prefix: Int, val gateway: String) {
    fun properties(): DeckProperties = mapOf(
        "AddressData" to DeckBusProperty("aa{sv}", mapOf("address" to text(address), "prefix" to uint(prefix))),
        "Gateway" to text(gateway),
    )
}

/** One read-only NetworkManager profile for the default Android network. Never export SSID or BSSID. */
internal data class DeckNetworkState(
    val transport: DeckTransport = DeckTransport.NONE,
    val validated: Boolean = false,
    val portal: Boolean = false,
    val metered: Boolean = false,
    val strength: Int? = null,
    val frequency: Int = 0,
    val bitrate: Int = 0,
    val deviceName: String = "android",
    val ip4: DeckIp4? = null,
) {
    private val online = transport != DeckTransport.NONE
    private val wifi = transport == DeckTransport.WIFI
    private val mobile = transport == DeckTransport.CELLULAR
    private val profileId = "30dd36b2-660f-4263-bdea-28dbf2577eb7"
    private val ssid = DeckBusProperty("ay", transport.label)
    private val cost = uint(when { !online -> 0; metered -> 1; else -> 2 })
    private val active = NM_ACTIVE.takeIf { online }
    private val profile = NM_PROFILE.takeIf { online }
    // A new path makes libnm replace the old device subclass when the transport changes.
    val device = "$NM_ROOT/Devices/${transport.deviceType}"
    private val ipConfig = path(if (online && ip4 != null) NM_IP4 else "/")
    val state = when { !online -> 20; validated -> 70; else -> 60 }
    val connectivity = when { !online -> 1; validated -> 4; portal -> 2; else -> 3 }

    private fun manager(): DeckProperties = mapOf(
        "Version" to text("1.46.0"), "Startup" to flag(false),
        "State" to uint(state), "Connectivity" to uint(connectivity), "Metered" to cost,
        "NetworkingEnabled" to flag(true),
        "WirelessEnabled" to flag(wifi), "WirelessHardwareEnabled" to flag(wifi),
        "WwanEnabled" to flag(mobile), "WwanHardwareEnabled" to flag(mobile),
        "Devices" to paths(device), "AllDevices" to paths(device),
        "ActiveConnections" to paths(active), "PrimaryConnection" to path(active ?: "/"),
        "PrimaryConnectionType" to text(if (online) transport.type else ""),
        "ActivatingConnection" to path("/"),
    )

    private fun deviceInterfaces(): DeckInterfaces = buildMap {
        val deviceState = if (online) 100 else 30
        put("$NM.Device", mapOf(
            "Interface" to text(deviceName), "IpInterface" to text(if (online) deviceName else ""),
            "DeviceType" to uint(transport.deviceType), "State" to uint(deviceState),
            // libnm consumes the device state and reason together.
            "StateReason" to DeckBusProperty("(uu)", deviceState to 0),
            "ActiveConnection" to path(active ?: "/"), "AvailableConnections" to paths(profile),
            "Managed" to flag(true), "Real" to flag(true), "Driver" to text("android"),
            "Metered" to cost, "Capabilities" to uint(1),
            "Ip4Config" to ipConfig, "Ip6Config" to path("/"),
        ))
        when (transport) {
            DeckTransport.WIFI -> put(NM_WIRELESS, mapOf(
                "Mode" to uint(2), "Bitrate" to uint(bitrate),
                "ActiveAccessPoint" to path(NM_AP), "AccessPoints" to paths(NM_AP),
            ))
            DeckTransport.ETHERNET -> put("$NM.Device.Wired", mapOf("Carrier" to flag(true)))
            DeckTransport.CELLULAR -> put("$NM.Device.Modem", mapOf("DeviceId" to text("android")))
            else -> Unit
        }
    }

    fun settings(): DeckInterfaces = buildMap {
        put("connection", mapOf(
            "id" to text(transport.label), "uuid" to text(profileId), "type" to text(transport.type),
            "interface-name" to text(deviceName), "metered" to cost,
        ))
        if (wifi) put(transport.type, mapOf("ssid" to ssid, "mode" to text("infrastructure")))
        if (mobile) put(transport.type, emptyMap())
    }

    fun objects(): DeckObjects = buildMap {
        put(NM_ROOT, mapOf(NM to manager()))
        put(NM_SETTINGS, mapOf("$NM.Settings" to mapOf("Connections" to paths(profile), "CanModify" to flag(false))))
        put(device, deviceInterfaces())
        if (!online) return@buildMap
        put(NM_PROFILE, mapOf("$NM.Settings.Connection" to mapOf("Unsaved" to flag(true), "Flags" to uint(0))))
        put(NM_ACTIVE, mapOf("$NM.Connection.Active" to mapOf(
            "Id" to text(transport.label), "Uuid" to text(profileId), "Type" to text(transport.type),
            "Connection" to path(NM_PROFILE), "SpecificObject" to path(if (wifi) NM_AP else "/"),
            "Devices" to paths(device), "State" to uint(2), "Default" to flag(ip4 != null),
            "Ip4Config" to ipConfig, "Ip6Config" to path("/"),
            "Vpn" to flag(transport == DeckTransport.VPN),
        )))
        if (ip4 != null) put(NM_IP4, mapOf("$NM.IP4Config" to ip4.properties()))
        if (wifi) put(NM_AP, mapOf("$NM.AccessPoint" to mapOf(
            "Ssid" to ssid, "Mode" to uint(2), "Frequency" to uint(frequency), "MaxBitrate" to uint(bitrate),
            "Strength" to DeckBusProperty("y", strength ?: 0),
        )))
    }

    companion object {
        // Same scale as WifiManager.calculateSignalLevel(rssi, 101). Invalid RSSI is not a measurement.
        fun signalPercent(rssi: Int): Int? =
            if (rssi in -126..-1) ((rssi + 100) * 100 / 45).coerceIn(0, 100) else null
    }
}
