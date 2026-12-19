package com.compasslink3d

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper

internal data class NearbyReceiver(val id: String, val name: String, val endpoints: List<ConnectionEndpoint>)

@Suppress("DEPRECATION")
internal class ReceiverDiscovery(context: Context, private val changed: () -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var listener: NsdManager.DiscoveryListener? = null
    private var epoch = 0L
    private val found = linkedMapOf<String, NearbyReceiver>()
    private val queued = linkedMapOf<String, NsdServiceInfo>()
    private val present = mutableSetOf<String>()
    private var resolving = false
    private val subscriptions = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    var message = "Looking for PCs on your network…"
        private set
    @Volatile var receivers = emptyList<NearbyReceiver>()
        private set

    fun start() {
        if (listener != null) return
        val current = ++epoch
        fun dispatch(action: () -> Unit) { main.post { if (epoch == current) action() } }
        val next = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                dispatch { unavailable() }
            }
            override fun onServiceFound(service: NsdServiceInfo) {
                dispatch {
                    val key = service.key()
                    if (present.size < 32 && present.add(key)) {
                        if (Build.VERSION.SDK_INT >= 34) subscribe(key, service, current)
                        else {
                            queued[key] = service
                            resolveNext()
                        }
                    }
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                dispatch {
                    val key = service.key()
                    present.remove(key)
                    queued.remove(key)
                    if (Build.VERSION.SDK_INT >= 34)
                        subscriptions.remove(key)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                    if (found.remove(key) != null) publish()
                }
            }
        }
        listener = next
        message = "Looking for PCs on your network…"
        try {
            nsd.discoverServices("_compasslink._tcp.", NsdManager.PROTOCOL_DNS_SD, next)
            main.postDelayed({
                if (epoch == current && receivers.isEmpty()) {
                    message = "No PCs found yet. You can still scan a QR code."
                    changed()
                }
            }, 3000)
        } catch (_: RuntimeException) {
            unavailable()
        }
    }

    private fun unavailable() {
        stop()
        message = "Discovery is unavailable. Use a QR code."
        changed()
    }

    fun stop() {
        if (listener == null && !resolving && found.isEmpty()) return
        epoch++
        resolving = false
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        if (Build.VERSION.SDK_INT >= 34)
            subscriptions.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        subscriptions.clear()
        queued.clear()
        present.clear()
        found.clear()
        receivers = emptyList()
    }

    private fun NsdServiceInfo.key() =
        if (Build.VERSION.SDK_INT >= 33) "$serviceName/$network" else serviceName

    private fun subscribe(key: String, service: NsdServiceInfo, current: Long) {
        if (Build.VERSION.SDK_INT < 34) return
        fun fallback(callback: NsdManager.ServiceInfoCallback) {
            if (epoch == current && subscriptions.remove(key, callback)) {
                queued[key] = service
                resolveNext()
            }
        }
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackUnregistered() = Unit
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = fallback(this)
            override fun onServiceLost() {
                if (epoch == current && subscriptions[key] === this && found.remove(key) != null) publish()
            }
            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                if (epoch == current && subscriptions[key] === this && present.contains(key)) update(key, serviceInfo)
            }
        }
        subscriptions[key] = callback
        try {
            nsd.registerServiceInfoCallback(service, contextExecutor, callback)
        } catch (_: RuntimeException) {
            fallback(callback)
        }
    }

    private val contextExecutor = java.util.concurrent.Executor { main.post(it) }

    private fun resolveNext() {
        if (resolving || listener == null) return
        val entry = queued.entries.firstOrNull() ?: return
        val key = entry.key
        val service = entry.value
        queued.remove(key)
        val current = epoch
        resolving = true
        val callback = object : NsdManager.ResolveListener {
            private fun finish(resolved: NsdServiceInfo?) {
                main.post {
                    if (current != epoch) return@post
                    resolving = false
                    if (present.contains(key) && resolved != null) update(key, resolved)
                    resolveNext()
                }
            }
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = finish(null)
            override fun onServiceResolved(info: NsdServiceInfo) = finish(info)
        }
        try {
            nsd.resolveService(service, callback)
        } catch (_: RuntimeException) {
            callback.onResolveFailed(service, NsdManager.FAILURE_INTERNAL_ERROR)
        }
    }

    private fun update(key: String, info: NsdServiceInfo) {
        fun attr(name: String) = info.attributes[name]?.toString(Charsets.UTF_8)
        val id = attr("id")?.takeIf(connectionId::matches) ?: return
        if (attr("version") != CONNECTION_VERSION.toString()) return
        val name = attr("name")?.takeIf(::validDeviceName) ?: "Nearby PC"
        val hosts = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        val endpoints = hosts.mapNotNull { host ->
            runCatching { ConnectionEndpoint.parse(host.hostAddress.orEmpty(), info.port) }.getOrNull()
        }.distinct().take(8)
        if (endpoints.isEmpty()) return
        val value = NearbyReceiver(id, name, endpoints)
        if (found.put(key, value) == value) return
        publish()
    }

    private fun publish() {
        receivers = found.values.groupBy { it.id }.values.map { matches ->
            matches.first().copy(endpoints = matches.flatMap { it.endpoints }.distinct().take(8))
        }.sortedBy { it.name.lowercase() }
        if (receivers.isEmpty()) message = "No PCs found yet. Use a QR code."
        changed()
    }
}
