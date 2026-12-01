package com.compasslink3d

import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress

internal const val CONNECTION_VERSION = 1
internal const val PAIRING_INVITE_VERSION = 2
internal val pairingCode = Regex("[A-Za-z0-9]{8}")
internal const val NETWORK_PORT = 8766
internal val connectionId = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
internal val connectionSecret = Regex("[a-f0-9]{64}")
internal val bluetoothAddress = Regex("(?:[A-F0-9]{2}:){5}[A-F0-9]{2}")

internal data class ConnectionEndpoint(val host: String, val port: Int) {
    val bluetooth: Boolean get() = port == 0
    val address: InetAddress get() = InetAddress.getByAddress(host.split('.').map { it.toInt().toByte() }.toByteArray())
    override fun toString() = if (bluetooth) "Bluetooth" else "$host:$port"
    fun json() = JSONObject().put("host", host).put("port", port)

    companion object {
        fun parse(host: String, port: Int): ConnectionEndpoint {
            val parts = host.trim().split('.')
            require(parts.size == 4 && parts.all { part ->
                part.length in 1..3 && part.all { it in '0'..'9' } &&
                    (part.length == 1 || part.first() != '0') && part.toInt() in 0..255
            }) { "Enter a PC IPv4 address, such as 192.168.1.20." }
            require(parts.first().toInt() in 1..223 && parts.first() != "127") {
                "Enter a reachable PC address from the dashboard."
            }
            require(port in 1..65535) { "Enter a port from 1 to 65535." }
            return ConnectionEndpoint(parts.joinToString("."), port)
        }

        fun forBluetooth(address: String): ConnectionEndpoint {
            require(bluetoothAddress.matches(address))
            return ConnectionEndpoint(address, 0)
        }

        fun decode(data: JSONObject): ConnectionEndpoint {
            val host = data.connectionString("host")
            val port = data.connectionInt("port")
            return if (port == 0) forBluetooth(host) else parse(host, port)
        }
    }
}

internal data class PairingInvite(
    val serverId: String,
    val name: String,
    val fingerprint: String,
    val endpoints: List<ConnectionEndpoint>,
    val ticket: String,
    val expiresAt: Long,
) {
    override fun toString() = "PairingInvite(serverId=$serverId)"

    companion object {
        fun parse(text: String, now: Long = System.currentTimeMillis()): PairingInvite {
            require(text.length in 1..2500) { "Invalid CompassLink QR code." }
            val data = JSONObject(text)
            require(data.connectionString("type") == "compasslink.pair") { "This QR code is for a different app." }
            require(data.connectionInt("version") == PAIRING_INVITE_VERSION) { "Update CompassLink to scan this pairing code." }
            val id = data.connectionString("serverId")
            val name = data.connectionString("serverName")
            val fingerprint = data.connectionString("fingerprint")
            val ticket = data.connectionString("ticket")
            val expiry = data.get("expiresAt")
            require(expiry is Int || expiry is Long) { "Invalid pairing expiration." }
            val expiresAt = (expiry as Number).toLong()
            require(expiresAt > now) { "This QR code expired. Generate a new code on the PC." }
            require(expiresAt - now <= 5 * 60_000L) { "Check the date and time on your phone and PC." }
            require(connectionId.matches(id) && validDeviceName(name) &&
                connectionSecret.matches(fingerprint) && connectionSecret.matches(ticket)
            ) { "The pairing code contains invalid receiver details." }
            val entries = data.getJSONArray("endpoints")
            require(entries.length() in 0..8) { "Invalid receiver addresses in the QR code." }
            val endpoints = List(entries.length()) {
                ConnectionEndpoint.decode(entries.getJSONObject(it)).also { require(!it.bluetooth) }
            }.distinct().toMutableList()
            if (data.has("bluetoothAddress")) endpoints.add(ConnectionEndpoint.forBluetooth(data.connectionString("bluetoothAddress")))
            require(endpoints.isNotEmpty()) { "The PC has no available connection." }
            return PairingInvite(id, name, fingerprint, endpoints, ticket, expiresAt)
        }
    }
}

internal fun validDeviceName(name: String) =
    name.length in 1..63 && name.isNotBlank() && name.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

internal fun JSONObject.connectionString(key: String) = get(key) as? String
    ?: throw IllegalArgumentException("Invalid $key")

internal fun JSONObject.connectionInt(key: String) = get(key) as? Int
    ?: throw IllegalArgumentException("Invalid $key")

internal fun linkMessage(type: String) = JSONObject().put("type", "link.$type").put("version", CONNECTION_VERSION)

internal class LinkException(message: String, val canRetry: Boolean = false) : IOException(message)
