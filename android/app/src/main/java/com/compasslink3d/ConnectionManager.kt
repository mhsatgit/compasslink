package com.compasslink3d

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import java.io.IOException
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal enum class LinkPhase { DISCONNECTED, CONNECTING, VERIFYING, CONNECTED, RECONNECTING, FAILED }
internal data class LinkStatus(
    val phase: LinkPhase,
    val message: String,
    val retry: Int = 0,
    val rttMs: Long? = null,
)

internal class ConnectionManager(
    context: Context,
    private val requestBluetooth: (Boolean, (Boolean) -> Unit) -> Unit,
    private val changed: (targetChanged: Boolean) -> Unit,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val preferences = app.getSharedPreferences("connection-selection", Context.MODE_PRIVATE)
    private val loading = PairedComputerStore.open(app.noBackupFilesDir)
    private val store get() = loading.get()
    private var closed = false
    private val secure = SecureConnection(app)
    private val discovery = ReceiverDiscovery(app) { changed(false) }
    private var browsing = false
    private var foreground = false
    @Volatile private var bluetoothPermissionDeclined = false
    private var operation: PairingOperation? = null
    private var transportStatus = LinkStatus(LinkPhase.DISCONNECTED, "Choose a PC to connect.")
    var pairedStatus: LinkStatus? = null
        private set
    var computer: PairedComputer? = null
        private set
    var legacy: ControllerGrant? = null
        private set
    var connector: SessionConnector? = null
        private set
    @Volatile var endpoint: ConnectionEndpoint? = null
        private set
    var lastDisconnect: String? = null
        private set
    var connectedSince: Long? = null
        private set
    val status get() = pairedStatus ?: transportStatus
    val computers get() = loading.getNow(null)?.computers.orEmpty()
    val receivers get() = discovery.receivers
    val discoveryMessage get() = discovery.message
    val storageError get() = loading.getNow(null)?.loadFailed == true
    val pairing get() = operation != null

    init {
        loading.thenAccept { saved ->
            main.post {
                if (closed) return@post
                val selected = preferences.getString("computer", null)
                val device = saved.computers.firstOrNull { it.id == selected }
                val restore = device != null && connector == null && !pairing
                if (restore) {
                    computer = device
                    connector = connectorFor(device)
                }
                changed(restore)
            }
        }
    }

    fun close() {
        closed = true
        cancelPairing()
    }

    private class PairingOperation {
        val socket = AtomicReference<Socket?>()
        @Volatile var cancelled = false
        var worker: Thread? = null
        fun track(value: Socket) {
            socket.set(value)
            if (cancelled) {
                runCatching { value.close() }
                throw InterruptedException()
            }
        }
        fun close() {
            cancelled = true
            socket.getAndSet(null)?.let { runCatching { it.close() } }
            worker?.interrupt()
        }
    }

    private fun connectorFor(device: PairedComputer, first: ConnectionEndpoint? = null) =
        SecureConnector(secure, device, {
            val nearby = discovery.receivers.firstOrNull { it.id == device.id }?.endpoints.orEmpty()
            listOfNotNull(endpoint ?: first ?: device.endpoint) + nearby
        }, { allowBluetooth(false) })

    fun visibility(active: Boolean, onConnect: Boolean) {
        foreground = active
        browsing = onConnect
        secure.monitor(active)
        if (!browsing) cancelPairing()
        if (!foreground && connector != null)
            transportStatus = LinkStatus(LinkPhase.CONNECTING, "Connecting to the PC…")
        updateDiscovery()
    }

    fun refreshDiscovery() {
        discovery.stop()
        updateDiscovery()
        changed(false)
    }

    private fun updateDiscovery() {
        if (foreground && (browsing || transportStatus.phase == LinkPhase.RECONNECTING))
            discovery.start()
        else discovery.stop()
    }

    fun select(device: PairedComputer, first: ConnectionEndpoint? = null) {
        cancelPairing()
        val previousId = computer?.id
        computer = device
        legacy = null
        endpoint = first ?: if (previousId == device.id) endpoint else null
        connector = connectorFor(device, first ?: device.endpoint)
        preferences.edit().putString("computer", device.id).apply()
        connecting()
        changed(true)
    }

    fun selectLegacy(grant: ControllerGrant) {
        cancelPairing()
        computer = null
        endpoint = null
        legacy = grant
        connector = LegacyAdbConnector(grant)
        connecting()
        changed(true)
    }

    fun connecting() {
        if (connector != null) transportStatus = LinkStatus(LinkPhase.CONNECTING, "Connecting to the PC…")
        changed(false)
    }

    fun disconnect() {
        cancelPairing()
        preferences.edit().remove("computer").apply()
        connector = null
        computer = null
        legacy = null
        endpoint = null
        transportStatus = LinkStatus(LinkPhase.DISCONNECTED, "Disconnected. Choose a PC to connect.")
        connectedSince = null
        updateDiscovery()
        changed(true)
    }

    fun forget(device: PairedComputer) {
        editStore { store.forget(device.id) }
        if (computer?.id == device.id) disconnect() else changed(false)
    }

    fun rename(device: PairedComputer, name: String) {
        require(validDeviceName(name)) { "Use a name between 1 and 63 characters." }
        val renamed = store.computers.first { it.id == device.id }.copy(name = name.trim())
        editStore { store.remember(renamed) }
        if (computer?.id == renamed.id) computer = renamed
        changed(false)
    }

    private fun editStore(action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            throw IOException("Could not update saved computers on this phone.", failure)
        }
    }

    fun report(value: LinkStatus, address: ConnectionEndpoint?) {
        val previous = transportStatus
        transportStatus = value
        if (value.phase == LinkPhase.CONNECTED && previous.phase != LinkPhase.CONNECTED)
            connectedSince = SystemClock.elapsedRealtime()
        else if (value.phase != LinkPhase.CONNECTED)
            connectedSince = null
        if (value.phase == LinkPhase.CONNECTED && address != null) {
            endpoint = address
            val selected = computer
            if (selected != null) {
                val updated = selected.connectedAt(address, previous.phase == LinkPhase.CONNECTED, System.currentTimeMillis())
                if (updated !== selected) {
                    store.rememberConnection(updated)
                    computer = updated
                }
            }
        } else if (previous.phase == LinkPhase.CONNECTED) {
            lastDisconnect = value.message
        }
        updateDiscovery()
        changed(false)
    }

    fun beginPairing(invite: PairingInvite) = pair { name, track ->
        secure.pair(invite, name, track) { allowBluetooth(false) }
    }

    fun beginDirectPairing(endpoint: ConnectionEndpoint, code: String) = pair { name, track ->
        secure.pairByCode(code, listOf(endpoint), name, track)
    }

    fun beginCodePairing(code: String) = pair { name, track ->
        val deadline = SystemClock.elapsedRealtime() + 2200
        while (receivers.isEmpty() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
        val candidates = receivers.flatMap { it.endpoints }
        val network = if (candidates.isEmpty()) discoverPairingReceiver() else candidates
        val failure = try {
            return@pair secure.pairByCode(code, network, name, track)
        } catch (error: LinkException) { error }
        if (network.isNotEmpty() && !failure.canRetry) throw failure
        if (!allowBluetooth(true)) throw failure
        val bonded = secure.radio.bondedComputers()
        if (bonded.isNotEmpty()) try {
            return@pair secure.pairByCode(code, bonded, name, track)
        } catch (_: LinkException) { }
        val nearby = secure.radio.discover().filterNot { it in bonded }
        if (nearby.isEmpty()) throw failure
        secure.pairByCode(code, nearby, name, track)
    }

    private fun allowBluetooth(discovery: Boolean): Boolean {
        if (!secure.radio.supported) return false
        if (secure.radio.available(discovery)) return true
        if (bluetoothPermissionDeclined) return false
        val allowed = ArrayBlockingQueue<Boolean>(1)
        main.post {
            if (foreground) requestBluetooth(discovery) {
                bluetoothPermissionDeclined = !it
                allowed.offer(it)
            } else allowed.offer(false)
        }
        return allowed.poll(50, TimeUnit.SECONDS) == true
    }

    private fun pair(connect: (String, (Socket) -> Unit) -> PairedComputer) {
        cancelPairing()
        val job = PairingOperation()
        operation = job
        pairedStatus = LinkStatus(LinkPhase.VERIFYING, "Connecting to your PC…")
        changed(false)
        val name = Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME)
            ?.trim()?.take(63)?.takeIf(::validDeviceName)
            ?: Build.MODEL.take(63).takeIf(::validDeviceName) ?: "Android phone"
        job.worker = thread(name = "CompassLink-pairing", isDaemon = true) {
            try {
                val paired = connect(name, job::track)
                main.post {
                    if (operation !== job) return@post
                    operation = null
                    pairedStatus = null
                    try {
                        editStore { store.remember(paired) }
                        select(paired)
                    } catch (failure: IOException) {
                        pairedStatus = LinkStatus(LinkPhase.FAILED, failure.message.orEmpty())
                        changed(false)
                    }
                }
            } catch (failure: Exception) {
                main.post {
                    if (operation !== job) return@post
                    operation = null
                    pairedStatus = LinkStatus(LinkPhase.FAILED, (failure as? LinkException)?.message
                        ?: "The pairing connection ended. Open a new pairing window and try again.")
                    changed(false)
                }
            }
        }
    }

    fun cancelPairing(): Boolean {
        val active = operation != null
        operation?.close()
        operation = null
        if (pairedStatus != null) {
            pairedStatus = null
            changed(false)
        }
        return active
    }
}
