package com.compasslink3d

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal data class OpenedLink(
    val socket: Socket,
    val reader: BufferedReader,
    val writer: BufferedWriter,
    val token: String?,
    val endpoint: ConnectionEndpoint? = null,
) {
    override fun toString() = "OpenedLink(endpoint=$endpoint)"
}

internal interface SessionConnector {
    val mode: String
    val network: Boolean get() = mode == "network"
    fun open(purpose: String, track: (Socket) -> Unit): OpenedLink
}

internal class LegacyAdbConnector(private val grant: ControllerGrant) : SessionConnector {
    override val mode = grant.mode
    override fun open(purpose: String, track: (Socket) -> Unit): OpenedLink {
        val socket = Socket()
        try {
            track(socket)
            socket.connect(InetSocketAddress("127.0.0.1", 8765), 1500)
            socket.tcpNoDelay = true
            return socket.streams(grant.token)
        } catch (failure: Exception) {
            runCatching { socket.close() }
            throw failure
        }
    }
}

internal fun connectionAttempts(endpoints: List<ConnectionEndpoint>): List<ConnectionEndpoint> {
    val unique = endpoints.distinct()
    if (unique.size <= 8) return unique
    val first = unique.take(8)
    val bluetooth = unique.firstOrNull { it.bluetooth } ?: return first
    return if (first.any { it.bluetooth }) first else first.take(7) + bluetooth
}

internal class SecureConnector(
    private val local: SecureConnection,
    private val device: PairedComputer,
    private val candidates: () -> List<ConnectionEndpoint>,
    private val allowBluetooth: () -> Boolean,
) : SessionConnector {
    override val mode = "network"
    override fun open(purpose: String, track: (Socket) -> Unit): OpenedLink {
        val endpoints = (candidates() + device.endpoint + listOfNotNull(device.bluetoothPeer)).distinct().sortedBy { it.bluetooth }
        return local.firstAvailable(endpoints, device.fingerprint, track, retryMismatch = true, allowBluetooth = allowBluetooth) { link ->
            val reply = link.request(linkMessage("authenticate")
                .put("serverId", device.id).put("deviceId", device.deviceId)
                .put("credential", device.credential).put("purpose", purpose))
            requireReply(reply, "authenticated")
            val token = reply.optString("token")
            if (!connectionSecret.matches(token) || !connectionId.matches(reply.optString("sessionId")))
                throw LinkException("Invalid authentication reply.")
            link.copy(token = token)
        }
    }
}

internal class SecureConnection(private val context: Context) {
    val radio = BluetoothLink(context)
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val routes = ConcurrentHashMap<Network, LinkProperties>()
    @Volatile private var monitor: ConnectivityManager.NetworkCallback? = null

    fun monitor(active: Boolean) {
        if (active == (monitor != null)) return
        if (!active) {
            monitor?.let { runCatching { manager.unregisterNetworkCallback(it) } }
            monitor = null
            routes.clear()
            return
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                if (monitor === this) routes[network] = properties
            }

            override fun onLost(network: Network) {
                if (monitor === this) routes.remove(network)
            }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (Build.VERSION.SDK_INT >= 31) request.addTransportType(NetworkCapabilities.TRANSPORT_USB)
        monitor = callback
        try {
            manager.registerNetworkCallback(request.build(), callback)
        } catch (_: RuntimeException) {
            monitor = null
        }
    }

    fun pair(invite: PairingInvite, phoneName: String, track: (Socket) -> Unit, allowBluetooth: () -> Boolean): PairedComputer =
        firstAvailable(invite.endpoints, invite.fingerprint, track, allowBluetooth = allowBluetooth) { link ->
            link.socket.use {
                val (id, name, bluetooth) = link.identity()
                if (id != invite.serverId) throw LinkException("This QR code belongs to a different PC.")
                val accepted = link.request(linkMessage("pair").put("serverId", id).put("name", phoneName)
                    .put("ticket", invite.ticket))
                paired(link, id, name, bluetooth, accepted)
            }
        }

    fun pairByCode(code: String, endpoints: List<ConnectionEndpoint>, phoneName: String,
        track: (Socket) -> Unit): PairedComputer {
        if (endpoints.isEmpty()) throw LinkException("No PC found. Join the same Wi-Fi or hotspot, or scan the QR code.", canRetry = true)
        var problem: LinkException? = null
        PairingCodeClient(context).use { client ->
            for (endpoint in endpoints.distinct().take(12)) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                try {
                    val first = client.exchange(code)
                    val link = open(endpoint, null, track)
                    link.socket.use {
                        val (id, name, bluetooth) = link.identity()
                        // No device credential or password is sent until OPAQUE authenticates the actual TLS public key.
                        val nonce = linkMessage("code.start").put("serverId", id).put("name", phoneName)
                            .put("startLoginRequest", first.getString("startLoginRequest"))
                        val challenge = link.request(nonce)
                        requireReply(challenge, "code.challenge")
                        val confirmed = client.exchange(code, challenge.getString("loginResponse"),
                            first.getString("clientLoginState"), link.fingerprint())
                        val proof = confirmed.optString("finishLoginRequest")
                        if (proof.isEmpty()) throw LinkException("That pairing code did not match. Check uppercase and lowercase letters.")
                        return paired(link, id, name, bluetooth, link.request(linkMessage("code.finish")
                            .put("serverId", id).put("finishLoginRequest", proof)))
                    }
                } catch (failure: LinkException) {
                    problem = failure
                } catch (_: IOException) {
                    // Try the next address advertised by a nearby receiver.
                }
            }
        }
        throw problem ?: LinkException("No PC replied. Check the network or scan the QR code.", canRetry = true)
    }

    private fun OpenedLink.identity(): Triple<String, String, ConnectionEndpoint?> {
        val info = request(linkMessage("identity"))
        requireReply(info, "identity")
        val id = info.optString("serverId")
        val name = info.optString("serverName")
        if (!connectionId.matches(id) || !validDeviceName(name)) throw LinkException("Invalid PC identity.")
        val bluetooth = info.optString("bluetoothAddress").takeIf(bluetoothAddress::matches)?.let(ConnectionEndpoint::forBluetooth)
        return Triple(id, name, bluetooth)
    }

    private fun OpenedLink.fingerprint() =
        keyFingerprint((socket as SSLSocket).session.peerCertificates.first() as X509Certificate)

    private fun paired(link: OpenedLink, id: String, name: String, bluetooth: ConnectionEndpoint?, reply: JSONObject): PairedComputer {
        requireReply(reply, "paired")
        val credential = reply.optString("credential")
        val deviceId = reply.optString("deviceId")
        if (!connectionId.matches(deviceId) || !connectionSecret.matches(credential))
            throw LinkException("Invalid paired device credential.")
        return PairedComputer(id, name, link.fingerprint(), checkNotNull(link.endpoint), deviceId, credential,
            bluetoothPeer = bluetooth)
    }

    fun <T> firstAvailable(
        endpoints: List<ConnectionEndpoint>,
        fingerprint: String,
        track: (Socket) -> Unit,
        retryMismatch: Boolean = false,
        allowBluetooth: () -> Boolean = { radio.available(false) },
        use: (OpenedLink) -> T,
    ): T {
        var mismatch: LinkException? = null
        var bluetoothFailure: IOException? = null
        for (endpoint in connectionAttempts(endpoints)) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val link = try {
                if (endpoint.bluetooth && !allowBluetooth()) continue
                open(endpoint, fingerprint, track)
            } catch (_: SSLHandshakeException) {
                mismatch = LinkException("PC identity changed or could not be verified. Pair again using the code shown on the PC.", retryMismatch)
                continue
            } catch (failure: IOException) {
                if (endpoint.bluetooth) bluetoothFailure = failure
                continue
            }
            try {
                return use(link)
            } catch (failure: Exception) {
                runCatching { link.socket.close() }
                throw failure
            }
        }
        throw mismatch ?: bluetoothFailure?.let {
            LinkException("Bluetooth could not connect. Keep Bluetooth enabled on both devices.", canRetry = true)
        } ?: LinkException(
            "PC unreachable. Check the address, network and Windows Firewall.", canRetry = true,
        )
    }

    private fun open(endpoint: ConnectionEndpoint, fingerprint: String?, track: (Socket) -> Unit): OpenedLink {
        val raw = if (endpoint.bluetooth) radio.open(endpoint.host, track) else tcp(endpoint, track)
        return secure(raw, endpoint, fingerprint)
    }

    private fun tcp(endpoint: ConnectionEndpoint, track: (Socket) -> Unit): Socket {
        val address = endpoint.address
        val route = routes.entries.mapNotNull { (network, properties) ->
            val prefix = properties.routes.filter { !it.isDefaultRoute && it.matches(address) }
                .maxOfOrNull { it.destination.prefixLength }
            prefix?.let { network to it }
        }.maxByOrNull { it.second }?.first
        fun connect(raw: Socket): Socket {
            try {
                track(raw)
                raw.connect(InetSocketAddress(address, endpoint.port), 1500)
                raw.tcpNoDelay = true
                raw.soTimeout = 4000
                return raw
            } catch (failure: Exception) {
                runCatching { raw.close() }
                throw failure
            }
        }
        return if (route == null) connect(Socket()) else try {
            connect(route.socketFactory.createSocket())
        } catch (_: IOException) {
            connect(Socket())
        }
    }

    private fun secure(raw: Socket, endpoint: ConnectionEndpoint, fingerprint: String?): OpenedLink {
        try {
            val tls = SSLContext.getInstance("TLS")
            tls.init(null, arrayOf(PinnedReceiver(fingerprint)), null)
            val peer = if (endpoint.bluetooth) "compasslink.local" else endpoint.host
            val socket = tls.socketFactory.createSocket(raw, peer, raw.port, true) as SSLSocket
            socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
            socket.soTimeout = 4000
            socket.startHandshake()
            return socket.streams(null).copy(endpoint = endpoint)
        } catch (failure: Exception) {
            runCatching { raw.close() }
            throw failure
        }
    }
}

private class PinnedReceiver(private val expected: String?) : X509TrustManager {
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Client certificates are not used")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val server = chain?.firstOrNull() ?: throw CertificateException("Receiver certificate missing")
        server.checkValidity()
        if (server.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.1") != true ||
            (expected != null && !matchesFingerprint(keyFingerprint(server), expected)))
            throw CertificateException("Receiver fingerprint mismatch")
        try {
            // A provisional handshake is used only for OPAQUE. All saved sessions use the verified pin.
            val anchors = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("receiver", server)
            }
            val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(anchors) }
            trust.trustManagers.filterIsInstance<X509TrustManager>().first()
                .checkServerTrusted(chain, authType)
        } catch (failure: GeneralSecurityException) {
            throw CertificateException("Receiver certificate validation failed", failure)
        } catch (failure: IOException) {
            throw CertificateException("Receiver trust store could not be loaded", failure)
        }
    }
}

internal fun matchesFingerprint(actual: String, expected: String) =
    expected.length == 64 && actual.length == 64 &&
        MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII),
            expected.toByteArray(Charsets.US_ASCII))

private fun keyFingerprint(cert: X509Certificate) =
    MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded).joinToString("") { "%02x".format(it) }

private fun Socket.streams(token: String?) =
    OpenedLink(this, getInputStream().bufferedReader(Charsets.UTF_8), getOutputStream().bufferedWriter(Charsets.UTF_8), token)

internal fun OpenedLink.send(packet: JSONObject) {
    writer.write(packet.toString())
    writer.newLine()
    writer.flush()
}

private fun OpenedLink.reply(): JSONObject {
    val line = reader.readControllerReply() ?: throw LinkException("The PC closed the connection.", canRetry = true)
    return try {
        JSONObject(line)
    } catch (_: JSONException) {
        throw LinkException("Invalid reply from the PC.")
    }
}

private fun OpenedLink.request(packet: JSONObject): JSONObject {
    send(packet)
    return reply()
}

private fun requireReply(reply: JSONObject, expected: String) {
    if (reply.optInt("version") != CONNECTION_VERSION) throw LinkException("Incompatible PC receiver version.")
    if (reply.optString("type") == "link.$expected") return
    val message = when (reply.optString("code")) {
        "authorization" -> "This PC no longer accepts this phone. Pair again from Connect."
        "pairing-unavailable" -> "Open a new pairing window on the PC and try again."
        "pairing-closed", "expired" -> "Pairing closed. Open a new pairing window on the PC."
        "invalid-code" -> "That pairing code did not match."
        "code-locked" -> "Too many attempts. Open a new pairing code on the PC."
        "storage" -> "The PC could not save the connection."
        else -> "The PC sent an unexpected connection reply."
    }
    throw LinkException(message)
}
