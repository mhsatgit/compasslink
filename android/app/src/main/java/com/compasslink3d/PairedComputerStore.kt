package com.compasslink3d

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class PairedComputer(
    val id: String,
    val name: String,
    val fingerprint: String,
    val endpoint: ConnectionEndpoint,
    val deviceId: String,
    val credential: String,
    val lastConnected: Long = 0,
    val bluetoothPeer: ConnectionEndpoint? = null,
) {
    override fun toString() = "PairedComputer(id=$id, name=$name)"

    fun connectedAt(address: ConnectionEndpoint, alreadyConnected: Boolean, now: Long): PairedComputer {
        if (alreadyConnected && address == (if (address.bluetooth) bluetoothPeer else endpoint)) return this
        return if (address.bluetooth) copy(bluetoothPeer = address, lastConnected = now)
            else copy(endpoint = address, lastConnected = now)
    }

    fun json() = JSONObject().put("id", id).put("name", name).put("fingerprint", fingerprint)
        .put("endpoint", endpoint.json()).put("deviceId", deviceId).put("credential", credential)
        .put("lastConnected", lastConnected).put("bluetoothPeer", bluetoothPeer?.host)
}

internal class PairedComputerStore private constructor(directory: File) {
    // Keep encrypted writes in order across activity recreation. Explicit edits
    // wait for durable storage, while last-seen metadata can be superseded.
    companion object {
        private val disk = Executors.newSingleThreadExecutor()
        fun open(directory: File) = java.util.concurrent.CompletableFuture.supplyAsync({ PairedComputerStore(directory) }, disk)
    }
    private val file = AtomicFile(File(directory, "paired-computers"))
    private val alias = "compasslink.paired-computers.v1"
    var loadFailed = false
        private set
    @Volatile var computers = load()
        private set

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "The credential key is missing." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    private fun load(): List<PairedComputer> = try {
        val data = file.openRead().use { it.readBounded(65536) }
        require(data.size > 29 && data[0] == CONNECTION_VERSION.toByte())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data.copyOfRange(1, 13)))
        val entries = JSONArray(cipher.doFinal(data, 13, data.size - 13).toString(Charsets.UTF_8))
        require(entries.length() <= 32)
        List(entries.length()) { index ->
            val item = entries.getJSONObject(index)
            val id = item.connectionString("id")
            val name = item.connectionString("name")
            val pin = item.connectionString("fingerprint")
            val device = item.connectionString("deviceId")
            val credential = item.connectionString("credential")
            require(connectionId.matches(id) && connectionId.matches(device) && validDeviceName(name) &&
                connectionSecret.matches(pin) && connectionSecret.matches(credential))
            PairedComputer(id, name, pin, ConnectionEndpoint.decode(item.getJSONObject("endpoint")),
                device, credential, item.optLong("lastConnected"),
                item.optString("bluetoothPeer").takeIf(bluetoothAddress::matches)?.let(ConnectionEndpoint::forBluetooth))
        }.also { loaded -> require(loaded.distinctBy { it.id }.size == loaded.size) }
    } catch (_: FileNotFoundException) {
        emptyList()
    } catch (_: Exception) {
        loadFailed = true
        emptyList()
    }

    private fun persist(next: List<PairedComputer>) {
        require(next.size <= 32) { "Forget a saved computer before adding another." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        require(cipher.iv.size == 12)
        val json = JSONArray(next.map(PairedComputer::json)).toString().toByteArray(Charsets.UTF_8)
        val encoded = byteArrayOf(CONNECTION_VERSION.toByte()) + cipher.iv + cipher.doFinal(json)
        val stream = file.startWrite()
        try {
            stream.write(encoded)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    private fun save(next: List<PairedComputer>) {
        disk.submit { persist(next) }.get()
        computers = next
        loadFailed = false
    }

    fun rememberConnection(computer: PairedComputer) {
        val next = listOf(computer) + computers.filterNot { it.id == computer.id }
        computers = next
        disk.execute {
            if (computers === next) runCatching { persist(next) }
        }
    }

    fun remember(computer: PairedComputer) = save(listOf(computer) + computers.filterNot { it.id == computer.id })
    fun forget(id: String) = save(computers.filterNot { it.id == id })
}
