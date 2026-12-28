package com.abadanvpn.x28manager

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** vc55 write-path audit: unknown state blocks, missing fields preserved. */
class Vc55AuditTest {

    private fun json(text: String) = JSONObject(text)

    @Test
    fun unknownSwitchValuesAreNotOff() {
        for (known in listOf<Any>(true, false, 0, 1, "0", "1", "true", " FALSE ")) {
            assertTrue("$known", isKnownSwitchValue(known))
        }
        for (unknown in listOf<Any?>("2", "", "yes", 2, null, JSONObject())) {
            assertFalse("$unknown", isKnownSwitchValue(unknown))
            assertNull(knownSwitchOn(unknown))
        }
        assertEquals(true, knownSwitchOn("1"))
        assertEquals(true, knownSwitchOn(1))
        assertEquals(false, knownSwitchOn("false"))
    }

    @Test
    fun scalarAndSwitchGatesRunBesideLoadedCheck() {
        val spec = FormSpec(
            title = "t", cmd = 1,
            fields = listOf(
                FField("sw", "s", FType.SWITCH),
                FField("name", "n", FType.TEXT),
                FField(
                    "mode", "m", FType.CHOICE,
                    options = listOf("0" to "off", "1" to "on")
                )
            )
        )
        assertTrue(formScalarFieldsOk(spec, json("""{"sw":"1","name":"x","mode":"0"}""")))
        // Object value in a text field: scalar gate blocks even when a
        // custom loadedCheck only names the switch.
        assertFalse(formScalarFieldsOk(spec, json("""{"sw":"1","name":{}}""")))
        assertFalse(formScalarFieldsOk(spec, json("""{"sw":"1","name":[]}""")))
        // Unknown switch / binary-choice values block, never read as off.
        assertFalse(formSwitchFieldsOk(spec, json("""{"sw":"2"}""")))
        assertFalse(formSwitchFieldsOk(spec, json("""{"sw":""}""")))
        assertFalse(formSwitchFieldsOk(spec, json("""{"mode":"yes"}""")))
        assertTrue(formSwitchFieldsOk(spec, json("""{"sw":true,"mode":0}""")))
        assertFalse(formPayloadOk(spec, json("""{"sw":"2","name":"x","mode":"0"}""")))
        assertTrue(formPayloadOk(spec, json("""{"sw":"1","name":"x","mode":"0"}""")))
    }

    @Test
    fun ruleCheckboxNormalizesZeroOne() {
        assertTrue(checkboxValueOrDefault(true))
        assertTrue(checkboxValueOrDefault("true"))
        assertTrue(checkboxValueOrDefault(1))
        assertTrue(checkboxValueOrDefault("1"))
        assertFalse(checkboxValueOrDefault(false))
        assertFalse(checkboxValueOrDefault("false"))
        assertFalse(checkboxValueOrDefault(0))
        assertFalse(checkboxValueOrDefault("0"))
        assertTrue(checkboxValueOrDefault(null))
        assertFalse(checkboxValueOrDefault(null, default = false))
        assertTrue(rulesCheckboxOk(JSONArray("""[{"enableRule":1},{"enableRule":"0"},{}]"""), "enableRule"))
        assertFalse(rulesCheckboxOk(JSONArray("""[{"enableRule":"2"}]"""), "enableRule"))
        assertFalse(rulesCheckboxOk(JSONArray("""[{"valid":""}]"""), "valid"))
    }

    @Test
    fun emptyMessageOnlySuccessWherePanelAllows() {
        // Panel pages accepting "" message.
        for (cmd in listOf(226, 340, 372, 251, 458)) {
            assertTrue("$cmd", ModemClient.successCheck(cmd, json("""{"message":""}"""), true))
        }
        // Everywhere else an empty message alone is not success.
        for (cmd in listOf(212, 344, 480, 1, 98, 11)) {
            assertFalse("$cmd", ModemClient.successCheck(cmd, json("""{"message":""}"""), true))
        }
        // Unchecked POST pages still pass; explicit success still passes.
        assertTrue(ModemClient.successCheck(332, json("""{"message":""}"""), true))
        assertTrue(ModemClient.successCheck(212, json("""{"success":true,"message":""}"""), true))
        // Wrong flag still fails even with empty message.
        assertFalse(ModemClient.successCheck(251, json("""{"flag":"1","message":""}"""), true))
    }

    @Test
    fun turnOffAllowedWhenDependentFieldsAbsent() {
        val loaded = json("""{"enabled":"1"}""")
        val required = setOf("url", "userName", "passwd")
        // Off: never blocked by absent dependents.
        assertFalse(switchOnMissingFields(mapOf("enabled" to "0"), loaded, "enabled", required))
        // On with absent dependents: blocked (would blank stored values).
        assertTrue(switchOnMissingFields(mapOf("enabled" to "1"), loaded, "enabled", required))
        val full = json("""{"enabled":"1","url":"u","userName":"a","passwd":"p"}""")
        assertFalse(switchOnMissingFields(mapOf("enabled" to "1"), full, "enabled", required))
    }

    @Test
    fun wifiSuccessTruthyAcceptsTrueString() {
        fun result(body: String) = CmdResult(1, "t", true, json(body))
        assertTrue(wifiSuccessTruthy(result("""{"success":true}""")))
        assertTrue(wifiSuccessTruthy(result("""{"success":"true"}""")))
        assertTrue(wifiSuccessTruthy(result("""{"success":"1"}""")))
        assertTrue(wifiSuccessTruthy(result("""{"success":2}""")))
        assertFalse(wifiSuccessTruthy(result("""{"success":"false"}""")))
        assertFalse(wifiSuccessTruthy(result("""{"success":"0"}""")))
        assertFalse(wifiSuccessTruthy(result("""{"success":0}""")))
    }

    @Test
    fun apnMissingFieldsPreservedNotDefaulted() {
        val raw = json("""{"name":"a","apnName":"internet","unknown":"keep"}""")
        val payload = apnItemPayload(
            "a", "internet", auth = "0", loadedAuth = "0",
            user = "", password = "", editable = false,
            isDefault = false, loadedIsDefault = false, raw = raw
        )
        assertFalse(payload.has("selectAuthtication"))
        assertFalse(payload.has("apnUserName"))
        assertFalse(payload.has("apnUserPassword"))
        assertFalse(payload.has("edit_flag"))
        assertFalse(payload.has("default_flag"))
        assertEquals("keep", payload.optString("unknown"))
        // Changed auth/default are written; present fields round-trip.
        val changed = apnItemPayload(
            "a", "internet", auth = "2", loadedAuth = "0",
            user = "", password = "", editable = false,
            isDefault = true, loadedIsDefault = false, raw = raw
        )
        assertEquals("2", changed.optString("selectAuthtication"))
        assertEquals("1", changed.optString("default_flag"))
        val full = json(
            """{"name":"a","apnName":"i","selectAuthtication":"1",""" +
                """"apnUserName":"u","apnUserPassword":"p","edit_flag":"1","default_flag":"0"}"""
        )
        val roundTrip = apnItemPayload(
            "a", "i", "1", "1", "u", "p",
            editable = true, isDefault = false, loadedIsDefault = false,
            raw = full
        )
        assertEquals("u", roundTrip.optString("apnUserName"))
        assertEquals("p", roundTrip.optString("apnUserPassword"))
        assertEquals("1", roundTrip.optString("edit_flag"))
        // New item gets the full field set.
        val created = apnItemPayload(
            "n", "i", "0", "0", "", "",
            editable = true, isDefault = false, loadedIsDefault = false,
            raw = null
        )
        assertTrue(created.has("selectAuthtication"))
        assertTrue(created.has("default_flag"))
    }

    @Test
    fun dmzOffPreservesLoadedIp() {
        val off = dmzPayload(false, "192.168.70.99", "192.168.70.50")
        assertEquals("0", off.optString("enabled"))
        assertEquals("192.168.70.50", off.optString("ip"))
        val on = dmzPayload(true, "192.168.70.99", "192.168.70.50")
        assertEquals("1", on.optString("enabled"))
        assertEquals("192.168.70.99", on.optString("ip"))
    }

    @Test
    fun macMustBeValidUnicast() {
        assertTrue(Validators.isValidUnicastMac("AA:BB:CC:DD:EE:FF"))
        assertTrue(Validators.isValidUnicastMac("02-00-00-00-00-01"))
        assertTrue(Validators.isValidUnicastMac("AABBCCDDEEFF"))
        assertFalse(Validators.isValidUnicastMac("FF:FF:FF:FF:FF:FF"))
        assertFalse(Validators.isValidUnicastMac("00:00:00:00:00:00"))
        assertFalse(Validators.isValidUnicastMac("01:00:5E:00:00:01"))
        assertFalse(Validators.isValidUnicastMac("AA BB CC DD EE FF"))
        assertFalse(Validators.isValidUnicastMac("GG:BB:CC:DD:EE:FF"))
    }

    @Test
    fun ipPassthroughNeedsModeAndMac() {
        assertNull(ipPassthroughProblem(false, null, ""))
        assertNotNull(ipPassthroughProblem(true, "2", "AA:BB:CC:DD:EE:FF"))
        assertNotNull(ipPassthroughProblem(true, "0", ""))
        assertNotNull(ipPassthroughProblem(true, "0", "FF:FF:FF:FF:FF:FF"))
        assertNull(ipPassthroughProblem(true, "0", "AA:BB:CC:DD:EE:FF"))
        assertNull(ipPassthroughProblem(true, "1", ""))
        assertNull(ipPassthroughProblem(true, null, "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun l2tpv3PanelRules() {
        fun tunnel(
            name: String = "t1", local: String = "192.168.70.2",
            peer: String = "10.0.0.2", tunnelId: String = "10",
            peerTunnelId: String = "11"
        ) = json(
            """{"name":"$name","localIP":"$local","peerIP":"$peer",""" +
                """"tunnelID":"$tunnelId","peertunnelID":"$peerTunnelId",""" +
                """"sessionID":"20","peersessionID":"21"}"""
        )
        assertNull(l2tpv3TunnelProblem(tunnel(), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(name = "a b"), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(local = "127.0.0.1"), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(peer = "224.0.0.1"), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(peer = "10.0.0.255"), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(peer = "192.168.70.2"), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(tunnelId = "+10"), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(tunnelId = "65537"), emptyList()))
        assertNotNull(l2tpv3TunnelProblem(tunnel(), listOf(tunnel(name = "other"))))
        assertNotNull(
            l2tpv3TunnelProblem(
                tunnel(name = "t2", local = "192.168.70.3", peer = "10.0.0.3"),
                listOf(tunnel())
            )
        )
        // Crosswise tunnel-ID collision.
        assertNotNull(
            l2tpv3TunnelProblem(
                tunnel(
                    name = "t2", local = "192.168.70.3", peer = "10.0.0.3",
                    tunnelId = "99", peerTunnelId = "10"
                ),
                listOf(tunnel())
            )
        )
    }

    @Test
    fun dhcpIpv6Validation() {
        assertNull(dhcpIpv6Problem("0", "", "", "", ""))
        assertNull(dhcpIpv6Problem("2", "", "", "fd00::1", ""))
        assertNull(dhcpIpv6Problem("1", "fd00::10", "fd00::20", "", ""))
        assertNotNull(dhcpIpv6Problem("", "", "", "", ""))
        assertNotNull(dhcpIpv6Problem("3", "", "", "", ""))
        assertNotNull(dhcpIpv6Problem("1", "", "fd00::20", "", ""))
        assertNotNull(dhcpIpv6Problem("1", "fd00::20", "fd00::10", "", ""))
        assertNotNull(dhcpIpv6Problem("1", "::", "fd00::10", "", ""))
        assertNotNull(dhcpIpv6Problem("0", "", "", "ff02::1", ""))
        assertNotNull(dhcpIpv6Problem("0", "", "", "not-ip", ""))
    }

    @Test
    fun multiDhcpValidation() {
        fun lan(
            i: Int, ip: String, begin: String = "", end: String = "",
            on: String = "0", expire: String = "24",
            dns: String = "", bindPort: String = "",
            mode: String = "", v6Start: String = "", v6End: String = ""
        ) = mapOf(
            "lanIp$i" to ip, "netMask$i" to "255.255.255.0",
            "dhcpServer$i" to on, "ipBegin$i" to begin, "ipEnd$i" to end,
            "expireTime$i" to expire, "mainDns$i" to dns, "viceDns$i" to "",
            "bindPort$i" to bindPort, "ipv6_mode$i" to mode,
            "ipv6_startIp$i" to v6Start, "ipv6_endIp$i" to v6End,
            "ipv6_main_dns$i" to "", "ipv6_vice_dns$i" to ""
        )
        val good = lan(1, "192.168.70.1", "192.168.70.100", "192.168.70.200", on = "1")
        assertNull(multiDhcpProblem(good, 1))
        // Pool reversed / outside subnet / containing LAN ip.
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", "192.168.70.200", "192.168.70.100", on = "1"), 1))
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", "192.168.71.100", "192.168.71.200", on = "1"), 1))
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", "192.168.70.1", "192.168.70.200", on = "1"), 1))
        // LAN ip is network address; bad DNS; bad expire; bad bind port.
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.0"), 1))
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", dns = "999.1.1.1"), 1))
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", expire = ""), 1))
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", expire = "999"), 1))
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", bindPort = "zz"), 1))
        assertNull(multiDhcpProblem(lan(1, "192.168.70.1", bindPort = "1000000"), 1))
        // IPv6 stateful without range; absent IPv6 set is fine.
        assertNotNull(multiDhcpProblem(lan(1, "192.168.70.1", mode = "1"), 1))
        assertNull(
            multiDhcpProblem(
                lan(1, "192.168.70.1", mode = "1", v6Start = "fd00::10", v6End = "fd00::20"), 1
            )
        )
        // Overlapping LAN subnets.
        assertNotNull(
            multiDhcpProblem(
                lan(1, "192.168.70.1") + lan(2, "192.168.70.2"), 2
            )
        )
        assertNull(
            multiDhcpProblem(
                lan(1, "192.168.70.1") + lan(2, "192.168.71.1"), 2
            )
        )
    }

    @Test
    fun timeCardDatetimeAlwaysSent() {
        val now = "2026-12-27 03:04:05"
        // Empty manual -> phone time, panel MMDDHHMMSSYYYY shape.
        assertEquals("12270304052026", modemDatetimeValue("", now))
        assertEquals(
            "12200130002026",
            modemDatetimeValue("2026-12-20 01:30:00", now)
        )
        assertNull(modemDatetimeValue("2026-02-30 01:30:00", now))
        assertNull(modemDatetimeValue("20-12-2026", now))
        assertNull(modemDatetimeValue("1999-12-20 01:30:00", now))
    }

    @Test
    fun savedPasswordBoundToIpAndUsername() {
        assertTrue(
            SecureStore.passwordBindingMatches(
                "192.168.70.1", "admin",
                "192.168.70.1", "admin", "10.0.0.1", "root"
            )
        )
        assertFalse(
            SecureStore.passwordBindingMatches(
                "192.168.70.1", "admin",
                "192.168.70.2", "admin", "192.168.70.1", "admin"
            )
        )
        assertFalse(
            SecureStore.passwordBindingMatches(
                "192.168.70.1", "admin",
                "192.168.70.1", "root", "192.168.70.1", "admin"
            )
        )
        // Legacy store: bound to the saved prefs pair only.
        assertTrue(
            SecureStore.passwordBindingMatches(
                null, null,
                "192.168.70.1", "admin", "192.168.70.1", "admin"
            )
        )
        assertFalse(
            SecureStore.passwordBindingMatches(
                null, null,
                "192.168.70.9", "admin", "192.168.70.1", "admin"
            )
        )
    }
}
