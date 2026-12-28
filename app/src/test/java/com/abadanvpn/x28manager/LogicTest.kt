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
    fun validatorsSignedTimeDaysAndHostname() {
        // Signed clock/day parts are invalid even when in range.
        assertFalse(Validators.isValidTimeOfDay("+1:30"))
        assertFalse(Validators.isValidTimeOfDay("12:+5"))
        assertFalse(Validators.isValidTimeOfDay("-1:30"))
        assertFalse(Validators.isValidTimeOfDay("12:-5"))
        assertTrue(Validators.isValidTimeOfDay("1:30"))
        assertTrue(Validators.isValidTimeOfDay("۲۳:۵۹"))
        assertFalse(Validators.isValidScheduleDays("+1,2"))
        assertFalse(Validators.isValidScheduleDays("-0"))
        assertFalse(Validators.isValidScheduleDays("0,+6"))
        assertTrue(Validators.isValidScheduleDays("0,1,6"))
        assertTrue(Validators.isValidScheduleDays("۰,۱,۶"))
        // Unicode hostname labels are invalid; punycode is allowed.
        assertFalse(Validators.isValidHost("مثال.com"))
        assertFalse(Validators.isValidHost("exämple.com"))
        assertTrue(Validators.isValidHost("xn--bcher-kva.example"))
        assertTrue(Validators.isValidDomain("xn--bcher-kva.example"))
        // Numeric TLD is neither hostname nor IPv4.
        assertFalse(Validators.isValidHost("example.123"))
        assertFalse(Validators.isValidHost("host.999"))
        assertFalse(Validators.isValidDomain("example.123"))
        assertTrue(Validators.isValidHost("vpn.example.com"))
        assertTrue(Validators.isValidHost("192.168.70.1"))
    }

    @Test
    fun trafficCalibrateKeepsDecimal() {
        assertEquals("1.1", trafficCalibrateUsedFlow("1.1", "0"))
        assertEquals("1536", trafficCalibrateUsedFlow("1.5", "1"))
        assertEquals("1126.4", trafficCalibrateUsedFlow("1.1", "1"))
        assertEquals("1048576", trafficCalibrateUsedFlow("1", "2"))
        assertEquals(null, trafficCalibrateUsedFlow("abc", "1"))
        assertEquals(null, trafficCalibrateUsedFlow("0", "1"))
    }

    @Test
    fun logSizeKeepsDecimalKb() {
        assertEquals("1.5", logSizeKbText("1500"))
        assertEquals("2", logSizeKbText("2000"))
        assertEquals("0.5", logSizeKbText("500"))
        assertEquals(null, logSizeKbText("abc"))
        assertEquals(1500L, logSizeBytesFromKb("1.5"))
        assertEquals(1234L, logSizeBytesFromKb("1.234"))
        assertEquals(2000000L, logSizeBytesFromKb("2000"))
        assertEquals(null, logSizeBytesFromKb("1.2345"))
        assertEquals(null, logSizeBytesFromKb("0.5"))
        assertEquals(null, logSizeBytesFromKb("2001"))
        // Round trip never truncates.
        assertEquals("1.5", logSizeKbText(logSizeBytesFromKb("1.5").toString()))
    }

    @Test
    fun macListOnlyAbsentIsEmpty() {
        assertTrue(macListLoadOk(JSONObject("{}")))
        assertTrue(
            macListLoadOk(
                JSONObject(
                    "{\"datas\":{\"macfilter\":\"close\"}}"
                )
            )
        )
        assertTrue(
            macListLoadOk(
                JSONObject(
                    "{\"datas\":{\"macfilter\":\"allow\"," +
                        "\"maclist\":[{\"mac\":\"AA:BB:CC:DD:EE:FF\"}]}}"
                )
            )
        )
        // Present-but-wrong-typed datas/maclist blocks saving.
        assertFalse(macListLoadOk(JSONObject("{\"datas\":null}")))
        assertFalse(macListLoadOk(JSONObject("{\"datas\":[]}")))
        assertFalse(macListLoadOk(JSONObject("{\"datas\":\"x\"}")))
        assertFalse(
            macListLoadOk(
                JSONObject(
                    "{\"datas\":{\"macfilter\":\"close\"," +
                        "\"maclist\":null}}"
                )
            )
        )
        assertFalse(
            macListLoadOk(
                JSONObject(
                    "{\"datas\":{\"macfilter\":\"close\"," +
                        "\"maclist\":{}}}"
                )
            )
        )
        assertFalse(
            macListLoadOk(
                JSONObject(
                    "{\"datas\":{\"macfilter\":\"close\"," +
                        "\"maclist\":[\"AA\"]}}"
                )
            )
        )
        assertFalse(macListLoadOk(null))
    }

    @Test
    fun vlanSuccessIsModeCorrect() {
        fun result(json: String) =
            CmdResult(290, "VLAN", ok = true, json = JSONObject(json))
        // Non-bridge: flag 0 only, success truthy does not count.
        assertTrue(vlanSuccess(result("{\"flag\":\"0\"}"), "1"))
        assertFalse(vlanSuccess(result("{\"success\":true}"), "1"))
        assertFalse(vlanSuccess(result("{\"flag\":\"1\"}"), "5"))
        // Bridge: success truthy only, flag 0 does not count.
        assertTrue(vlanSuccess(result("{\"success\":true}"), "7"))
        assertTrue(vlanSuccess(result("{\"success\":1}"), "7"))
        assertFalse(vlanSuccess(result("{\"flag\":\"0\"}"), "7"))
        // Strict base and unknown mode.
        assertFalse(
            vlanSuccess(
                result("{\"flag\":\"0\",\"message\":\"3\"}"), "1"
            )
        )
        assertFalse(vlanSuccess(result("{\"flag\":\"0\"}"), null))
        assertFalse(
            vlanSuccess(
                CmdResult(290, "VLAN", ok = false, error = "x"), "7"
            )
        )
    }

    @Test
    fun esimOnlyEmptyOrUnsupportedIsNeutral() {
        assertTrue(
            esimNeutralNotice(
                CmdResult(
                    247, "eSIM", ok = false, error = "empty",
                    unsupported = true
                )
            )
        )
        assertTrue(
            esimNeutralNotice(
                CmdResult(247, "eSIM", ok = true, json = JSONObject("{}"))
            )
        )
        assertTrue(
            esimNeutralNotice(
                CmdResult(
                    247, "eSIM", ok = true,
                    json = JSONObject("{\"esim_status\":\"\"}")
                )
            )
        )
        // Network / session / error replies are errors, not neutral.
        assertFalse(
            esimNeutralNotice(
                CmdResult(247, "eSIM", ok = false, error = "timeout")
            )
        )
        assertFalse(
            esimNeutralNotice(
                CmdResult(
                    247, "eSIM", ok = false, error = "expired",
                    sessionExpired = true
                )
            )
        )
        assertFalse(
            esimNeutralNotice(
                CmdResult(
                    247, "eSIM", ok = true,
                    json = JSONObject("{\"message\":\"NO_AUTH\"}")
                )
            )
        )
        assertFalse(
            esimNeutralNotice(
                CmdResult(
                    247, "eSIM", ok = true,
                    json = JSONObject("{\"esim_status\":\"1\"}")
                )
            )
        )
    }

    @Test
    fun wifiAdvancedAbsentThresholdsAndLoadedRanges() {
        val base = mapOf(
            "maxNum" to "32", "connectNum" to "", "eliminateNum" to "",
            "txPower" to "100", "countryCode" to "IR",
            "channel" to "auto", "wifiWorkMode" to "1",
            "dfsSwitch" to "0"
        )
        val loaded = base.mapValues { it.value as String? } +
            mapOf("connectNum" to null, "eliminateNum" to null)
        // Absent thresholds are optional.
        assertEquals(null, wifiAdvancedProblem(base, loaded, false, null))
        // Loaded values outside assumed ranges do not block saving.
        val odd = base + mapOf(
            "maxNum" to "64", "connectNum" to "-100",
            "eliminateNum" to "5", "txPower" to "2000",
            "channel" to "200", "wifiWorkMode" to "123"
        )
        assertEquals(
            null,
            wifiAdvancedProblem(
                odd, odd.mapValues { it.value as String? }, true, 32
            )
        )
        // Changed values keep panel ranges.
        assertTrue(
            wifiAdvancedProblem(
                base + ("connectNum" to "-100"), loaded, false, null
            ) != null
        )
        assertTrue(
            wifiAdvancedProblem(
                base + mapOf(
                    "connectNum" to "-90", "eliminateNum" to "-80"
                ),
                loaded, false, null
            ) != null
        )
        assertTrue(
            wifiAdvancedProblem(
                base + ("maxNum" to "65"), loaded, false, null
            ) != null
        )
    }

    @Test
    fun emptyPostDoesNotSucceedExceptUnchecked() {
        assertFalse(ModemClient.successCheck(2, JSONObject("{}"), true))
        assertFalse(ModemClient.successCheck(27, JSONObject("{}"), true))
        assertTrue(ModemClient.successCheck(332, JSONObject("{}"), true))
        assertTrue(ModemClient.successCheck(17, JSONObject("{}"), true))
    }
}

class WifiAdvanceDropdownTest {
    @org.junit.Test fun countryAndChannelOptions() {
        val countries = wifiCountryOptions()
        org.junit.Assert.assertTrue(countries.contains("IR" to "IRAN"))
        org.junit.Assert.assertTrue(countries.size == 114)
        org.junit.Assert.assertEquals(
            listOf("auto", "1", "13"),
            listOf(wifiChannelOptions(false).first().first,
                wifiChannelOptions(false)[1].first,
                wifiChannelOptions(false).last().first)
        )
        org.junit.Assert.assertEquals(
            listOf("auto","36","40","44","48","52","56","60","64","100","104","108","112","116","120","124","128","132","136","140"),
            wifiChannelOptions(true).map { it.first }
        )
    }

    @org.junit.Test fun workModeOptions() {
        // Exact tmp_wlan_para.json tables captured 2026-12-27.
        org.junit.Assert.assertEquals(
            listOf("0" to "11b only","1" to "11g only","2" to "11n only","3" to "11b/g","4" to "11g/n","5" to "11b/n","6" to "11b/g/n","16" to "11g/n/ax"),
            wifiWorkModeOptions(false)
        )
        org.junit.Assert.assertEquals(
            listOf("7" to "11a only","8" to "11n only","9" to "11ac only","10" to "11a/n","11" to "11n/ac","12" to "11a/ac","13" to "11a/n/ac","17" to "11n/ac/ax","14" to "11n/ac/ax"),
            wifiWorkModeOptions(true)
        )
        org.junit.Assert.assertEquals(114, wifiCountryOptions().size)
        org.junit.Assert.assertTrue(wifiCountryOptions().contains("IR" to "IRAN"))
    }
}
