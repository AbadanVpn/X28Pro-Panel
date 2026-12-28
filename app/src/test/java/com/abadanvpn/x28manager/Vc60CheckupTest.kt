package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc60 checkup fixes, shapes from the full real-modem capture
 * 2026-12-28 (X28-Full-Capture-Result.zip, secrets masked).
 */
class Vc60CheckupTest {

    @Test
    fun ipv6PoolSuffixesFromCaptureValidate() {
        // cmd 3/289/290: ipv6_startIp "64", ipv6_endIp "ffaa".
        assertNull(dhcpIpv6Problem("0", "64", "ffaa", "", ""))
        assertNull(dhcpIpv6Problem("1", "64", "ffaa", "", ""))
        assertNull(dhcpIpv6Problem("2", "64", "ffaa", "fd00::1", ""))
        // Full literals still accepted and preserved.
        assertNull(dhcpIpv6Problem("1", "fd00::10", "fd00::20", "", ""))
        // Reversed / invalid suffixes still block.
        assertNotNull(dhcpIpv6Problem("1", "ffaa", "64", "", ""))
        assertNotNull(dhcpIpv6Problem("1", "xyz", "ffaa", "", ""))
        assertNotNull(dhcpIpv6Problem("1", "12345", "ffaa", "", ""))
        assertNotNull(dhcpIpv6Problem("1", "::", "ffaa", "", ""))
        // DNS must still be a full IPv6 address, not a suffix.
        assertNotNull(dhcpIpv6Problem("0", "64", "ffaa", "64", ""))
        assertTrue(isIpv6SuffixOrAddress("64"))
        assertTrue(isIpv6SuffixOrAddress("ffaa"))
        assertFalse(isIpv6SuffixOrAddress(""))
        assertFalse(ipv6RangeReversed("64", "ffaa"))
        assertTrue(ipv6RangeReversed("ffaa", "64"))
    }

    @Test
    fun multiDhcpCaptureShapeValidates() {
        // cmd 289 LAN1/LAN2 from the capture (DHCP off, suffixes).
        val values = mapOf(
            "lanIp1" to "192.168.1.1", "netMask1" to "255.255.255.0",
            "dhcpServer1" to "0", "mainDns1" to "192.168.1.1",
            "viceDns1" to "", "ipBegin1" to "192.168.1.100",
            "ipEnd1" to "192.168.1.200", "expireTime1" to "10",
            "bindPort1" to "0", "ipv6_mode1" to "0",
            "ipv6_startIp1" to "64", "ipv6_endIp1" to "ffaa",
            "ipv6_main_dns1" to "", "ipv6_vice_dns1" to ""
        )
        assertNull(multiDhcpProblem(values, 1))
    }

    @Test
    fun autoApnBlankNonEditableDoesNotBlock() {
        // cmd 248 capture: Irancell-GPRS (default), Wap, Auto blank.
        val rows = listOf(
            Triple("Irancell-GPRS", "mtnirancell", false),
            Triple("IR - MT Irancell Wap", "mtnirancell", false),
            Triple("Auto", "", false)
        )
        assertNull(apnListProblem(rows, defaultCount = 1, cap = 6))
        // An editable blank row still blocks.
        assertNotNull(
            apnListProblem(
                rows + Triple("Mine", "", true),
                defaultCount = 1, cap = 6
            )
        )
        assertNotNull(apnListProblem(rows, defaultCount = 0, cap = 6))
        assertNotNull(apnListProblem(rows, defaultCount = 1, cap = 2))
    }

    @Test
    fun voiceOmittedDependentsPreservedAndGateOnEnable() {
        // Capture cmd 295 shape, VoLTE type, everything off.
        val loaded = JSONObject(
            """{"success":true,"cmd":295,"voiceType":"0",""" +
                """"voiceAutoSw":"0","voipSw":"0","volteSw":"0",""" +
                """"pdpType":"IPV4V6","ims":"ims","callWaitSw":"1"}"""
        )
        val values = mapOf(
            "voiceType" to "0", "voiceAutoSw" to "0",
            "volteSw" to "0", "voipSw" to "0", "callWaitSw" to "1",
            "pdpType" to "IPV4V6", "ims" to "ims"
        )
        assertNull(voiceBasicProblem(values, loaded))
        val payload = voiceBasicPayload(values, loaded)
        assertEquals("1", payload.optString("callWaitSw"))
        assertFalse(payload.has("regAccount"))

        // Dependents omitted by the modem: unchanged/off is fine,
        // enabling VoLTE without pdpType/ims blocks, entering
        // them unblocks, and nothing is invented in the payload.
        val sparse = JSONObject(
            """{"success":true,"cmd":295,"voiceType":"0",""" +
                """"voiceAutoSw":"0","volteSw":"0"}"""
        )
        val off = mapOf(
            "voiceType" to "0", "voiceAutoSw" to "0", "volteSw" to "0"
        )
        assertNull(voiceBasicProblem(off, sparse))
        assertFalse(voiceBasicPayload(off, sparse).has("pdpType"))
        val onBlank = off + ("volteSw" to "1")
        assertNotNull(voiceBasicProblem(onBlank, sparse))
        val onFilled = onBlank + mapOf(
            "pdpType" to "IPV4V6", "ims" to "ims"
        )
        assertNull(voiceBasicProblem(onFilled, sparse))
        assertEquals(
            "IPV4V6",
            voiceBasicPayload(onFilled, sparse).optString("pdpType")
        )
        // Proxy on without loaded/entered address+port blocks.
        val proxyOn = mapOf(
            "voiceType" to "1", "voiceAutoSw" to "0",
            "voipSw" to "0", "proxySw" to "1"
        )
        assertNotNull(voiceBasicProblem(proxyOn, sparse))
    }

    @Test
    fun ipsecOffAllowedOnBlockedWithoutDependents() {
        // Capture cmd 281 subcmd0: off, transport, blanks present.
        val loaded = JSONObject(
            """{"success":true,"cmd":281,"ipsecSwitch":"0",""" +
                """"connectType":"transport","ikeVersion":"1",""" +
                """"ikeEncrypt":"aes128","ikeDic":"sha1",""" +
                """"ikeGroup":"modp1024","encrypt":"aes128",""" +
                """"dic":"sha1","group":"none","ikeDpdSwitch":""}"""
        )
        assertFalse(
            ipsecSaveOnBlocked(mapOf("ipsecSwitch" to "0"), loaded)
        )
        // Turning on with ruleName/mtu/peerIp/preshare/lifetimes
        // still blank (as captured) blocks instead of inventing.
        val onBlank = mapOf(
            "ipsecSwitch" to "1", "connectType" to "transport",
            "ikeVersion" to "1", "ikeEncrypt" to "aes128",
            "ikeDic" to "sha1", "ikeGroup" to "modp1024",
            "encrypt" to "aes128", "dic" to "sha1", "group" to "none"
        )
        assertTrue(ipsecSaveOnBlocked(onBlank, loaded))
        val onFilled = onBlank + mapOf(
            "ruleName" to "r", "mtu" to "1400",
            "peerIp" to "203.0.113.1", "preshare" to "x",
            "ikeLifeTime" to "8", "ikeDpddelay" to "30",
            "ikeDpdtimeout" to "120", "lifeTime" to "8"
        )
        assertFalse(ipsecSaveOnBlocked(onFilled, loaded))
        // Tunnel mode additionally needs the tunnel fields.
        val tunnel = onFilled + ("connectType" to "tunnel")
        assertTrue(ipsecSaveOnBlocked(tunnel, loaded))
    }

    @Test
    fun accessControlOmittedFieldsLoadAndPreserve() {
        // Capture cmd 345: all switches "0", all IPs blank.
        val full = JSONObject(
            """{"success":true,"cmd":345,""" +
                """"enable_icmp_from_wan_sw":"0",""" +
                """"enable_icmp_from_lan_sw":"0",""" +
                """"enable_web_login_from_wan_sw":"0",""" +
                """"enable_web_login_from_lan_sw":"0",""" +
                """"lan_ip_for_web_login_0":""}"""
        )
        assertTrue(accessControlLoadOk(full))
        // Omitted IP fields / a switch: still a normal off state.
        val sparse = JSONObject(
            """{"success":true,"cmd":345,""" +
                """"enable_web_login_from_lan_sw":"0"}"""
        )
        assertTrue(accessControlLoadOk(sparse))
        assertFalse(accessControlLoadOk(JSONObject("""{"success":true}""")))
        assertFalse(
            accessControlLoadOk(
                JSONObject(
                    """{"success":true,""" +
                        """"enable_web_login_from_lan_sw":"2"}"""
                )
            )
        )
        val switchKeys = listOf(
            "enable_web_login_from_lan_sw", "enable_icmp_from_lan_sw",
            "enable_web_login_from_wan_sw", "enable_icmp_from_wan_sw"
        )
        val prefixes = listOf(
            "lan_ip_for_web_login_", "lan_ip_for_icmp_",
            "wan_ip_for_web_login_", "wan_ip_for_icmp_"
        )
        val blankIps = List(4) { List(5) { "" } }
        val payload = accessControlPayload(
            sparse, switchKeys, listOf(false, false, false, false),
            prefixes, blankIps
        )
        // Only the loaded switch is posted; omissions stay omitted.
        assertEquals(1, payload.length())
        assertEquals(
            "0", payload.optString("enable_web_login_from_lan_sw")
        )
        val turnedOn = accessControlPayload(
            sparse, switchKeys, listOf(false, false, true, false),
            prefixes, blankIps
        )
        assertEquals(
            "1", turnedOn.optString("enable_web_login_from_wan_sw")
        )
    }

    @Test
    fun ussd506And507AreSpecificOutcomes() {
        assertEquals(UssdPoll.TIMEOUT, ussdPollOutcome("507"))
        assertEquals(UssdPoll.OPERATOR_ERROR, ussdPollOutcome("506"))
        assertEquals(UssdPoll.WAITING, ussdPollOutcome(""))
        assertEquals(UssdPoll.WAITING, ussdPollOutcome(null))
        assertEquals(UssdPoll.REPLY, ussdPollOutcome("Balance: 100"))
        // The GET success check must not swallow 506/507 as a
        // generic numeric-message failure.
        assertTrue(
            ModemClient.successCheck(
                350, JSONObject("""{"success":true,"message":"507"}"""),
                isPost = false
            )
        )
        assertTrue(
            ModemClient.successCheck(
                350, JSONObject("""{"success":true,"message":"506"}"""),
                isPost = false
            )
        )
    }

    @Test
    fun phyCellCurrentCarriersPlusSeparated() {
        // Capture cmd 160: FREQ "42290+43092", PCI "244+244".
        assertEquals(
            listOf(42290 to 244, 43092 to 244),
            parseCurrentPhyCell4g("42290+43092", "244+244")
        )
        assertEquals(
            listOf(42290 to 244),
            parseCurrentPhyCell4g("42290", "244")
        )
        assertNull(parseCurrentPhyCell4g("42290+43092", "244"))
        assertNull(parseCurrentPhyCell4g("", ""))
        assertNull(parseCurrentPhyCell4g("42290", "504"))
        assertEquals(
            listOf(Triple(78, 627264, 100)),
            parseCurrentPhyCell5g("78", "627264", "100")
        )
        assertNull(parseCurrentPhyCell5g("78", "627264", "1008"))
        // PCI ranges consistent with the PCI-lock card: 0..503 /
        // 0..1007, including 0.
        assertEquals(
            listOf(42290 to 0, 43092 to 503),
            parsePhyCell4g("42290:0, 43092:503")
        )
        assertNull(parsePhyCell4g("42290:504"))
        assertEquals(
            listOf(Triple(78, 627264, 1007)),
            parsePhyCell5g("78:627264:1007")
        )
        assertNull(parsePhyCell5g("78:627264:1008"))
    }

    @Test
    fun perModemPostLockIsSharedPerIp() {
        assertSame(
            ModemClient.postLockFor("192.168.70.1"),
            ModemClient.postLockFor("192.168.70.1")
        )
        assertFalse(
            ModemClient.postLockFor("192.168.70.1") ===
                ModemClient.postLockFor("192.168.1.1")
        )
    }

    @Test
    fun falseSuccessExplicitErrorsFail() {
        // cmd 245: saveFail-only rule, explicit errors first.
        assertTrue(
            ModemClient.successCheck(245, JSONObject("{}"), true)
        )
        assertFalse(
            ModemClient.successCheck(
                245, JSONObject("""{"saveFail":true}"""), true
            )
        )
        assertFalse(
            ModemClient.successCheck(
                245, JSONObject("""{"success":false}"""), true
            )
        )
        assertFalse(
            ModemClient.successCheck(
                245, JSONObject("""{"message":"error"}"""), true
            )
        )
        assertFalse(
            ModemClient.successCheck(
                245, JSONObject("""{"errorCode":"5"}"""), true
            )
        )
        // Unchecked POST pages: explicit error strings/codes fail,
        // empty/benign answers still succeed.
        for (cmd in listOf(332, 17, 337, 336, 30, 168)) {
            assertTrue(
                ModemClient.successCheck(cmd, JSONObject("{}"), true)
            )
            assertFalse(
                ModemClient.successCheck(
                    cmd, JSONObject("""{"message":"error"}"""), true
                )
            )
            assertFalse(
                ModemClient.successCheck(
                    cmd, JSONObject("""{"message":"500"}"""), true
                )
            )
            assertFalse(
                ModemClient.successCheck(
                    cmd,
                    JSONObject("""{"message":"function close"}"""),
                    true
                )
            )
        }
    }

    @Test
    fun wanLinkDetectHostnameTargetIsValid() {
        // Capture cmd 336: wanLinkDetectIP3 is a hostname.
        assertTrue(Validators.isValidHost("www.qq.com"))
        assertTrue(Validators.isValidHost("8.8.8.8"))
        assertFalse(Validators.isValidHost("999.999.999.999"))
    }
}
