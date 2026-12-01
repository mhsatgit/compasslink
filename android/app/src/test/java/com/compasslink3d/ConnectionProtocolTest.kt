package com.compasslink3d

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionProtocolTest {
    private val now = 1_800_000_000_000L
    private val endpoint = ConnectionEndpoint.parse("192.168.50.8", NETWORK_PORT)
    private val fingerprint = "ab".repeat(32)

    private fun invite() = JSONObject().put("type", "compasslink.pair").put("version", PAIRING_INVITE_VERSION)
        .put("serverId", "128810fe-cbbc-4ba1-bd5a-a126f5a9a650").put("serverName", "Living room PC")
        .put("fingerprint", fingerprint).put("ticket", "12".repeat(32)).put("expiresAt", now + 120000)
        .put("endpoints", JSONArray().put(endpoint.json()))

    @Test fun validIpv4EndpointUsesNumericAddressWithoutDns() {
        val address = ConnectionEndpoint.parse(" 172.16.132.21 ", 1)
        assertEquals("172.16.132.21:1", address.toString())
        assertEquals("172.16.132.21", address.address.hostAddress)
        assertEquals(endpoint, ConnectionEndpoint.decode(endpoint.json()))
    }

    @Test fun invalidIpv4AndPortsAreRejected() {
        listOf("host.invalid", "192.168.00.1", "8.8.8.260", "192.168.0", "::1", "1.2.3.4:8766",
            "127.0.0.1", "224.0.0.251", "０.1.1.1", "0.0.0.0").forEach { value ->
            assertThrows(value, IllegalArgumentException::class.java) { ConnectionEndpoint.parse(value, 8766) }
        }
        listOf(0, -1, 65536).forEach { port ->
            assertThrows(IllegalArgumentException::class.java) { ConnectionEndpoint.parse("192.168.0.5", port) }
        }
    }

    @Test fun qrRequiresVersionIdentityBoundedFieldsAndFutureExpiry() {
        val parsed = PairingInvite.parse(invite().toString(), now)
        assertEquals(listOf(endpoint), parsed.endpoints)
        assertEquals(fingerprint, parsed.fingerprint)
        assertFalse(parsed.toString().contains(parsed.ticket))
        val edits = listOf<Pair<String, Any>>(
            "type" to "other.app", "version" to 1, "version" to "1", "expiresAt" to now,
            "expiresAt" to (now + 999999), "expiresAt" to (now + 120000).toString(),
            "serverId" to "invalid", "serverName" to "x".repeat(64), "serverName" to "invalid\nname",
            "fingerprint" to "xyz", "ticket" to "12", "endpoints" to JSONArray(),
            "endpoints" to JSONArray(List(9) { endpoint.json() }), "padding" to "x".repeat(2600),
        )
        for ((key, value) in edits) {
            assertThrows(key, IllegalArgumentException::class.java) {
                PairingInvite.parse(invite().put(key, value).toString(), now)
            }
        }
    }

    @Test fun manualPinHasAtLeast128BitsAndStoredPinRequiresItsFullLength() {
        assertTrue(pairingCode.matches("e7Q4m2T9"))
        assertFalse(pairingCode.matches("short"))
        assertTrue(matchesFingerprint(fingerprint, fingerprint))
        assertFalse(matchesFingerprint(fingerprint, fingerprint.dropLast(2) + "01"))
        assertFalse(matchesFingerprint(fingerprint, fingerprint.take(31)))
    }

    @Test fun reconnectBackoffGrowsAndStaysBounded() {
        assertEquals(listOf(500L, 1000L, 2000L, 4000L, 8000L, 8000L),
            (0..5).map { reconnectDelay(it, jitter = 0) })
        assertEquals(8249L, reconnectDelay(Int.MAX_VALUE, jitter = 500))
    }
}
