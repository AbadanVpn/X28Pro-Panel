package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {

    @Test
    fun validators() {
        assertTrue(Validators.isValidIpv4("۱۹۲٫۱۶۸٫۷۰٫۱"))
        assertFalse(Validators.isValidIpv4("192.168.70.256"))
        assertFalse(Validators.isValidIpv4("192.168.070.1"))
        assertTrue(Validators.isValidIpv4OrRange("192.168.70.10-192.168.70.20"))
        assertFalse(Validators.isValidIpv4OrRange("192.168.70.20-192.168.70.10"))
        assertTrue(Validators.isIpRangeOrdered("10.0.0.2", "10.0.0.10"))
        assertTrue(Validators.isValidMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", Validators.normalizeMac("aabbccddeeff"))
        assertFalse(Validators.isValidMac("AA:BB:CC:DD:EE"))
        assertTrue(Validators.isValidPort("۸۰"))
        assertFalse(Validators.isValidPort("0"))
        assertFalse(Validators.isValidPort("65536"))
        assertEquals("80", Validators.normalizePort("+080"))
        assertTrue(Validators.isValidSsid("Home"))
        assertFalse(Validators.isValidSsid("a;b"))
        assertFalse(Validators.isValidSsid("x".repeat(33)))
        assertTrue(Validators.isValidWifiKey("12345678", false))
        assertFalse(Validators.isValidWifiKey("1234;678", false))
        assertFalse(Validators.isValidWifiKey("", false))
        assertTrue(Validators.isValidWifiKey("", true))
        assertTrue(Validators.isValidMtu("۱۵۰۰", "IP"))
        assertFalse(Validators.isValidMtu("575", "IP"))
        assertFalse(Validators.isValidMtu("1279", "IPV4V6"))
        assertTrue(Validators.isValidPciList("0,503,1007"))
        assertFalse(Validators.isValidPciList("1008"))
        assertEquals("5,12", Validators.normalizePciList("+005, ۱۲"))
        assertTrue(Validators.isValidHost("vpn.example.com"))
        assertFalse(Validators.isValidHost("999.999.999.999"))
        assertTrue(Validators.isValidHost("192.168.70.1"))
        assertFalse(Validators.isValidHost("-bad.example.com"))
        assertTrue(Validators.isValidDomain("*.example.com"))
        assertFalse(Validators.isValidDomain("localhost"))
        assertTrue(Validators.isValidTimeOfDay("۲۳:۵۹"))
        assertFalse(Validators.isValidTimeOfDay("24:00"))
        assertTrue(Validators.isValidScheduleDays("0,1,6"))
        assertFalse(Validators.isValidScheduleDays("0,0"))
        assertTrue(Validators.isValidPanelPassword("abc123!x"))
        assertFalse(Validators.isValidPanelPassword("abcdefgh"))
        assertFalse(Validators.isValidPanelPassword("abc 123!"))
    }

    @Test
    fun mergedJsonPreservesUnknownFields() {
        val original = JSONObject("""{"a":"1","unknown":"keep"}""")
        val merged = Validators.mergedJson(original, JSONObject("""{"a":"2"}"""))
        assertEquals("2", merged.getString("a"))
        assertEquals("keep", merged.getString("unknown"))
        assertEquals("1", original.getString("a"))
    }

    @Test
    fun bandMaskRoundTrip() {
        for (bands in listOf(
            setOf(1), setOf(3, 7, 20), setOf(28, 38, 41),
            setOf(1, 3, 7, 20, 28, 38, 41, 78), setOf(128)
        )) {
            assertEquals(bands, supportedBands(bandsToHex(bands)).toSet())
        }
        assertEquals("", bandsToHex(emptySet()))
        assertTrue(isValidBandHex("1aF", false))
        assertFalse(isValidBandHex("1aF ", false))
        assertFalse(isValidBandHex("xyz", false))
        assertFalse(isValidBandHex("", false))
        assertTrue(isValidBandHex("", true))
    }

    @Test
    fun ussdDecode() {
        assertEquals("1234", decodeUssdMessage("1234"))
        assertEquals("ABCD", decodeUssdMessage("ABCD"))
        assertEquals("CAFE", decodeUssdMessage("CAFE"))
        // UCS-2 for "سلام" + "!"
        val ucs2 = "06330644062706450021"
        assertEquals("سلام!", decodeUssdMessage(ucs2))
        assertEquals("hello", decodeUssdMessage("hello"))
        assertEquals("", decodeUssdMessage(""))
    }

    @Test
    fun networkModeListExact() {
        assertEquals(
            listOf("2", "4", "40", "20", "6", "C", "10", "1C", "1E"),
            NETWORK_MODES.map { it.first }
        )
    }

    @Test
    fun formPayloadRequiresAllWritableFields() {
        val spec = FormSpec(
            title = "t", cmd = 1,
            fields = listOf(
                FField("a", "A"),
                FField("b", "B", FType.SWITCH),
                FField("ro", "RO", FType.READONLY)
            )
        )
        assertTrue(formPayloadOk(spec, JSONObject("""{"a":"1","b":"0"}""")))
        assertFalse(formPayloadOk(spec, JSONObject("""{"a":"1"}""")))
        assertFalse(formPayloadOk(spec, JSONObject("""{"ro":"x"}""")))
        assertFalse(formPayloadOk(spec, JSONObject("""{}""")))
        assertFalse(formPayloadOk(spec, null))
        assertFalse(
            formPayloadOk(
                spec,
                JSONObject("""{"a":"1","b":"0","message":"error"}""")
            )
        )
    }

    @Test
    fun privateIpPersianDigitsNoCrash() {
        assertTrue(ModemClient.isPrivateIp("۱۹۲٫۱۶۸٫۷۰٫۱"))
        assertFalse(ModemClient.isPrivateIp("۸٫۸٫۸٫۸"))
    }

    @Test
    fun emptyPostDoesNotSucceedExceptUnchecked() {
        assertFalse(ModemClient.successCheck(2, JSONObject("{}"), true))
        assertFalse(ModemClient.successCheck(27, JSONObject("{}"), true))
        assertTrue(ModemClient.successCheck(332, JSONObject("{}"), true))
        assertTrue(ModemClient.successCheck(17, JSONObject("{}"), true))
    }
}
