package com.compasslink3d

import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.SecureRandom

internal fun discoverPairingReceiver(): List<ConnectionEndpoint> {
    val nonce = ByteArray(12).apply { SecureRandom().nextBytes(this) }
        .joinToString("") { "%02x".format(it) }
    val query = "CLINK2 $nonce".toByteArray(Charsets.US_ASCII)
    val targets = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { network ->
            network.interfaceAddresses.mapNotNull { it.broadcast }
        }
    }.getOrDefault(emptyList()).plus(InetAddress.getByName("255.255.255.255")).distinct()
    return try {
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 250
            val deadline = SystemClock.elapsedRealtime() + 900
            val addresses = linkedSetOf<ConnectionEndpoint>()
            val response = Regex("CLINK2 $nonce ([0-9]{1,5})")
            for (target in targets) runCatching { socket.send(DatagramPacket(query, query.size, target, NETWORK_PORT)) }
            val bytes = ByteArray(96)
            while (SystemClock.elapsedRealtime() < deadline && addresses.size < 8) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val packet = DatagramPacket(bytes, bytes.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) { continue }
                val port = response.matchEntire(String(bytes, 0, packet.length, Charsets.US_ASCII))
                    ?.groupValues?.get(1)?.toIntOrNull() ?: continue
                runCatching { ConnectionEndpoint.parse(packet.address.hostAddress.orEmpty(), port) }
                    .getOrNull()?.let(addresses::add)
            }
            addresses.toList()
        }
    } catch (_: IOException) {
        emptyList()
    }
}
