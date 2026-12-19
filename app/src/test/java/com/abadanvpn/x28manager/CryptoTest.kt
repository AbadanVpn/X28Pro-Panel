package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoTest {
    @Test
    fun sha256MatchesKnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Crypto.sha256Hex("abc")
        )
    }

    @Test
    fun sessionIdIs64HexChars() {
        val id = Crypto.randomSessionId()
        assertEquals(64, id.length)
        assertTrue(id.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun diagnosticsMaskIdentifiers() {
        val input = JSONObject()
            .put("imei", "123456789012345")
            .put("wan_ip", "26.255.10.20")
            .put("network_type_str", "LTE")
        val masked = ModemClient.maskedCopy(input) as JSONObject
        assertEquals("***", masked.getString("imei"))
        assertEquals("26.255.x.x", masked.getString("wan_ip"))
        assertEquals("LTE", masked.getString("network_type_str"))
    }
}
