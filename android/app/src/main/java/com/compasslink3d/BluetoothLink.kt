package com.compasslink3d

import android.Manifest.permission
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal val compassBluetoothService = UUID.fromString("114730fe-5a24-4b37-8f31-4511b6c30c99")

internal fun bluetoothPermissions(discovery: Boolean): Array<String> = when {
    Build.VERSION.SDK_INT >= 31 && discovery -> arrayOf(permission.BLUETOOTH_CONNECT, permission.BLUETOOTH_SCAN)
    Build.VERSION.SDK_INT >= 31 -> arrayOf(permission.BLUETOOTH_CONNECT)
    discovery -> arrayOf(permission.ACCESS_FINE_LOCATION)
    else -> emptyArray()
}

@SuppressLint("MissingPermission")
internal class BluetoothLink(private val context: Context) {
    val supported get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    fun available(discovery: Boolean) = bluetoothPermissions(discovery).all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    fun bondedComputers(): List<ConnectionEndpoint> = if (!available(false)) emptyList() else
        adapter?.bondedDevices.orEmpty().filter {
            it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER
        }.map { ConnectionEndpoint.forBluetooth(it.address) }

    @Suppress("DEPRECATION")
    fun discover(): List<ConnectionEndpoint> {
        val radio = adapter?.takeIf { it.isEnabled && available(true) } ?: return emptyList()
        val found = ConcurrentHashMap.newKeySet<ConnectionEndpoint>()
        val done = CountDownLatch(1)
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent) {
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND -> if (device?.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER)
                        device.fetchUuidsWithSdp()
                    BluetoothDevice.ACTION_UUID -> if (device != null &&
                        intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)?.contains(ParcelUuid(compassBluetoothService)) == true) {
                        found.add(ConnectionEndpoint.forBluetooth(device.address))
                        done.countDown()
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> done.countDown()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_UUID)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(listener, filter, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(listener, filter)
        try {
            if (radio.startDiscovery()) done.await(14, TimeUnit.SECONDS)
            return found.toList()
        } finally {
            radio.cancelDiscovery()
            context.unregisterReceiver(listener)
        }
    }

    /** A private loopback socket lets the existing TLS client carry encrypted bytes over RFCOMM. */
    fun open(address: String, track: (Socket) -> Unit): Socket {
        val radio = adapter?.takeIf { it.isEnabled && available(false) }
            ?: throw IOException("Bluetooth is unavailable")
        val device = radio.getRemoteDevice(address)
        // TLS and the pairing exchange authenticate this stream independently of the OS bond.
        val rfcomm = device.createInsecureRfcommSocketToServiceRecord(compassBluetoothService)
        val client = object : Socket() {
            override fun close() {
                super.close()
                runCatching { rfcomm.close() }
            }
        }
        try {
            track(client)
            val timeout = thread(isDaemon = true, name = "CompassLink Bluetooth deadline") {
                try {
                    Thread.sleep(18000)
                    client.close()
                } catch (_: InterruptedException) { }
            }
            try {
                rfcomm.connect()
            } finally {
                timeout.interrupt()
            }
            val loopback = InetAddress.getByName("127.0.0.1")
            val bridge = ServerSocket(0, 1, loopback).use { acceptor ->
                client.connect(InetSocketAddress(loopback, acceptor.localPort), 1000)
                acceptor.soTimeout = 1000
                acceptor.accept().also {
                    if (it.port != client.localPort) {
                        it.close()
                        throw IOException("Unexpected Bluetooth tunnel peer")
                    }
                }
            }
            client.tcpNoDelay = true
            bridge.tcpNoDelay = true
            fun pump(name: String, copy: () -> Unit) = thread(isDaemon = true, name = name) {
                try { copy() } catch (_: IOException) {} finally {
                    runCatching { bridge.close() }
                    runCatching { client.close() }
                }
            }
            pump("CompassLink Bluetooth receive") { rfcomm.inputStream.copyTo(bridge.getOutputStream(), 4096) }
            pump("CompassLink Bluetooth send") { bridge.getInputStream().copyTo(rfcomm.outputStream, 4096) }
            return client
        } catch (failure: Exception) {
            runCatching { client.close() }
            throw failure
        }
    }
}
