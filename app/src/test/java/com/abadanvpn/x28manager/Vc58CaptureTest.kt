package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc58: shapes from the full real-modem capture 2026-12-28
 * (X28-Full-Capture-Result.zip, ~170 cmds, secrets masked).
 */
class Vc58CaptureTest {

    @Test
    fun preservedUnknownKeepsConfigDropsStatusAndCounters() {
        val json = JSONObject(
            """{"success":true,"cmd":337,"limitSwitch":"0",""" +
                """"national_limit":"10","sms_notice_sw":"1",""" +
                """"mon_download_flow":"123","vpn_status":"1",""" +
                """"all_band_3g":"91","band_3g_switch":"0"}"""
        )
        val kept = preservedUnknownFields(setOf("limitSwitch"), json)
        assertEquals("10", kept["national_limit"])
        assertEquals("1", kept["sms_notice_sw"])
        assertEquals("0", kept["band_3g_switch"])
        assertFalse(kept.containsKey("mon_download_flow"))
        assertFalse(kept.containsKey("vpn_status"))
        assertFalse(kept.containsKey("all_band_3g"))
        assertFalse(kept.containsKey("success"))
    }

    @Test
    fun mergePreservedDoesNotOverwriteEdited() {
        val payload = JSONObject().put("limitSwitch", 1)
        val loaded = JSONObject(
            """{"limitSwitch":"0","roaming_limit":"5"}"""
        )
        val merged = mergePreserved(payload, loaded)
        assertEquals(1, merged.getInt("limitSwitch"))
        assertEquals("5", merged.getString("roaming_limit"))
    }

    @Test
    fun acceptAllStrict() {
        assertEquals(true, parseAcceptAll(true))
        assertEquals(false, parseAcceptAll("false"))
        assertEquals(true, parseAcceptAll("1"))
        assertEquals(false, parseAcceptAll(0))
        assertNull(parseAcceptAll("yes"))
        assertNull(parseAcceptAll(""))
        assertNull(parseAcceptAll(null))
        // Unknown acceptAll blocks enableLink derivation.
        val bad = JSONObject(
            """{"success":true,"datas":[{"acceptAll":"yes"}]}"""
        )
        assertNull(ModemClient.defaultFilterEnableLink(bad))
        val empty = JSONObject("""{"success":true,"message":""}""")
        assertEquals(false, ModemClient.defaultFilterEnableLink(empty))
    }

    @Test
    fun ssidListShapesDecode() {
        // base64 "Home" = SG9tZQ==
        val obj = JSONObject("""{"0":"SG9tZQ==","1":"R3Vlc3Q="}""")
        assertEquals(listOf("Home", "Guest"), parseSsidList(obj))
        val arr = org.json.JSONArray("""["SG9tZQ=="]""")
        assertEquals(listOf("Home"), parseSsidList(arr))
        val arrObj = org.json.JSONArray("""[{"ssid":"SG9tZQ=="}]""")
        assertEquals(listOf("Home"), parseSsidList(arrObj))
        assertTrue(parseSsidList(null).isEmpty())
    }

    @Test
    fun apnIpVersionRoundTrip() {
        val raw = JSONObject(
            """{"name":"a","apnName":"mtnirancell","ipVersion":"IPV4V6"}"""
        )
        val same = apnItemPayload(
            "a", "mtnirancell", "0", "0", "", "", true, true, true, raw,
            ipVersion = "IPV4V6", loadedIpVersion = "IPV4V6"
        )
        assertEquals("IPV4V6", same.getString("ipVersion"))
        val changed = apnItemPayload(
            "a", "mtnirancell", "0", "0", "", "", true, true, true, raw,
            ipVersion = "IPV6", loadedIpVersion = "IPV4V6"
        )
        assertEquals("IPV6", changed.getString("ipVersion"))
    }

    @Test
    fun capturedOffStateShapesLoad() {
        // cmd 372: no warmValue, fan fields present.
        val temp = JSONObject(
            """{"success":true,"cmd":372,"warmSwitch":"0",""" +
                """"windSpeed":"2","fanSpeedStatus":""}"""
        )
        assertFalse(ModemClient.hasErrorIndicators(temp))
        // cmd 458: empty MACs, mode present.
        val multi = JSONObject(
            """{"success":true,"cmd":458,"ipPassFlag1":"0",""" +
                """"mode1":"0","ipPassMac1":"","multiPassNum":"3"}"""
        )
        assertFalse(ModemClient.hasErrorIndicators(multi))
        // cmd 334 http_type 3 with both ports.
        val remote = JSONObject(
            """{"success":true,"cmd":334,"remotePort":"80",""" +
                """"remoteHttpsPort":"443","http_type":"3"}"""
        )
        assertFalse(ModemClient.hasErrorIndicators(remote))
    }
}
