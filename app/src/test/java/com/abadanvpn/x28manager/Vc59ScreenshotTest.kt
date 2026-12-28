package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** vc59: user screenshots 2026-12-28 (DHCP info, WPS, EN leftovers). */
class Vc59ScreenshotTest {

    @Test
    fun emptyMultiWanHasNoVisibleValue() {
        // cmd 291 capture shape: success, every field empty.
        val json = JSONObject(
            """{"success":true,"cmd":291,"interfaceName1":"","wanIp1":"","apnName1":""}"""
        )
        assertFalse(hasVisibleJsonValue(json))
        val lan = JSONObject(
            """{"success":true,"cmd":208,"lan_ip":"192.168.70.1","lan_dhcp_enable":"1"}"""
        )
        assertTrue(hasVisibleJsonValue(lan))
    }

    @Test
    fun lanLabelsAndDhcpValueHuman() {
        val wasEn = Lang.en
        try {
            Lang.en = true
            assertEquals("LAN MAC address", labelFor("lan_mac"))
            assertEquals("LAN DHCP enabled", labelFor("lan_dhcp_enable"))
            assertEquals("DHCP start IP", labelFor("dhcp_start_ip"))
            assertEquals("WAN 2 IP", labelFor("wanIp2"))
            assertEquals("Yes", formatInfoValue("lan_dhcp_enable", "1"))
            assertEquals("No", formatInfoValue("lan_dhcp_enable", "0"))
            // EN leftovers from screenshots: formatted labels translate.
            assertEquals("Path 1 mode", tr("حالت مسیر %s").format(1))
            assertEquals(
                "Path 1 device MAC",
                tr("مک‌آدرس دستگاه مسیر %s").format(1)
            )
            assertEquals(
                "HTTP (panel type 3)",
                tr("HTTP (نوع %s پنل)").format("3")
            )
        } finally {
            Lang.en = wasEn
        }
    }
}
