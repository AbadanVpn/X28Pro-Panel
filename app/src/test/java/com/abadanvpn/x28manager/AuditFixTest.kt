package com.abadanvpn.x28manager

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFixTest {

    @Test
    fun wifiSamesPanelRules() {
        // wlan5g_preferred == "1": switch on 2.4 GHz, 5 GHz read-only
        // while unified; 2.4 GHz save sends wifiSames.
        assertEquals(2, wifiPreferredBandCmd("1"))
        assertFalse(wifiBandReadOnly(2, wifiSames = true, preferred = "1"))
        assertTrue(wifiBandReadOnly(211, wifiSames = true, preferred = "1"))
        assertFalse(wifiBandReadOnly(211, wifiSames = false, preferred = "1"))
        assertEquals(
            true,
            wifiSaveSames(2, "1", localSames = true, sharedSames = false)
        )
        // Non-preferred 5 GHz sends the shared value, not a stale local.
        assertEquals(
            true,
            wifiSaveSames(211, "1", localSames = false, sharedSames = true)
        )
        // Preferred != "1": switch on 5 GHz, 2.4 GHz read-only while
        // unified and its save omits wifiSames entirely.
        assertEquals(211, wifiPreferredBandCmd("0"))
        assertTrue(wifiBandReadOnly(2, wifiSames = true, preferred = "0"))
        assertFalse(wifiBandReadOnly(211, wifiSames = true, preferred = "0"))
        assertNull(
            wifiSaveSames(2, "0", localSames = true, sharedSames = true)
        )
        // Preferred 5 GHz sends its own toggle value.
        assertEquals(
            true,
            wifiSaveSames(211, "0", localSames = true, sharedSames = false)
        )
        // Unknown preferred (cmd 80 unreadable) blocks both bands.
        assertNull(wifiPreferredBandCmd(null))
        assertTrue(wifiBandReadOnly(2, wifiSames = false, preferred = null))
        assertTrue(wifiBandReadOnly(211, wifiSames = false, preferred = null))
    }

    @Test
    fun genericRuleDuplicateKeyIncludesIpproAndEnableLink() {
        val fields = listOf(RuleField("ip", "IP"), RuleField("remark", "R"))
        fun rule(ippro: String, link: Boolean) = JSONObject()
            .put("ip", "192.168.70.50").put("remark", "x")
            .put("ippro", ippro).put("enableLink", link)
        val v4Reject = genericRuleDuplicateKey(rule("IPV4", false), fields)
        assertEquals(
            v4Reject,
            genericRuleDuplicateKey(rule("IPV4", false), fields)
        )
        assertTrue(
            v4Reject != genericRuleDuplicateKey(rule("IPV6", false), fields)
        )
        assertTrue(
            v4Reject != genericRuleDuplicateKey(rule("IPV4", true), fields)
        )
        // MAC filter key is the MAC alone: remark (and ippro/link)
        // differences do not make a second rule for the same MAC.
        val macFields = listOf(RuleField("mac", "MAC"), RuleField("remark", "R"))
        fun macRule(remark: String, ippro: String, link: Boolean) =
            JSONObject().put("mac", "aa:bb:cc:dd:ee:ff")
                .put("remark", remark).put("ippro", ippro)
                .put("enableLink", link)
        assertEquals(
            genericRuleDuplicateKey(
                macRule("one", "IPV4", false), macFields, listOf("mac")
            ),
            genericRuleDuplicateKey(
                macRule("two", "IPV6", true), macFields, listOf("mac")
            )
        )
    }

    @Test
    fun enableLinkLabelForms() {
        assertEquals(
            "پذیرش",
            ruleActionLabel(JSONObject().put("enableLink", true))
        )
        assertEquals(
            "رد",
            ruleActionLabel(JSONObject().put("enableLink", "false"))
        )
        assertEquals(
            "پذیرش",
            ruleActionLabel(JSONObject().put("enableLink", 1))
        )
        assertNull(ruleActionLabel(JSONObject()))
    }

    @Test
    fun ipv6ValidationAndRanges() {
        assertTrue(isValidIpv6("::1"))
        assertTrue(isValidIpv6("fe80::1"))
        assertTrue(isValidIpv6("2001:db8:0:0:0:0:2:1"))
        assertTrue(isValidIpv6("::ffff:192.168.70.1"))
        assertTrue(isValidIpv6("::ABA8:0064"))
        assertFalse(isValidIpv6("192.168.70.1"))
        assertFalse(isValidIpv6("12345::1"))
        assertFalse(isValidIpv6("1::2::3"))
        assertFalse(isValidIpv6("1:2:3:4:5:6:7"))
        assertFalse(isValidIpv6("1:2:3:4:5:6:7:8:9"))
        assertFalse(isValidIpv6("fe80::1%eth0"))
        assertFalse(isValidIpv6(""))
        assertTrue(isValidIpv6OrRange("2001:db8::10-2001:db8::20"))
        assertTrue(isValidIpv6OrRange("2001:db8::10-2001:db8::10"))
        assertFalse(isValidIpv6OrRange("2001:db8::20-2001:db8::10"))
        assertFalse(isValidIpv6OrRange("2001:db8::10-192.168.70.20"))
        assertTrue(
            isIpv6Rule(
                JSONObject().put("ippro", "IPV6").put("ip", "fe80::1")
            )
        )
        assertFalse(
            isIpv6Rule(
                JSONObject().put("ippro", "IPV4").put("ip", "192.168.70.1")
            )
        )
    }

    @Test
    fun parentalUrlCapPerMac() {
        fun rules(count: Int, mac: String) = (1..count).map {
            JSONObject().put("mac", mac).put("url", "site$it.example.com")
        }
        assertFalse(parentalUrlCapExceeded(rules(10, "AA:BB:CC:DD:EE:FF")))
        assertTrue(parentalUrlCapExceeded(rules(11, "AA:BB:CC:DD:EE:FF")))
        // Case/format variants of one MAC count together.
        assertTrue(
            parentalUrlCapExceeded(
                rules(6, "AA:BB:CC:DD:EE:FF") +
                    rules(5, "aa-bb-cc-dd-ee-ff")
            )
        )
        assertFalse(
            parentalUrlCapExceeded(
                rules(10, "AA:BB:CC:DD:EE:FF") +
                    rules(10, "11:22:33:44:55:66")
            )
        )
    }

    @Test
    fun portForwardRanges() {
        assertEquals(8000..8000, portRangeBounds("8000"))
        assertEquals(8000..8010, portRangeBounds("8000:8010"))
        assertEquals(8000..8010, portRangeBounds("۸۰۰۰:۸۰۱۰"))
        assertTrue(isValidPortOrRange("1:65535"))
        assertFalse(isValidPortOrRange("8010:8000"))
        assertFalse(isValidPortOrRange("0:10"))
        assertFalse(isValidPortOrRange("8000:65536"))
        assertFalse(isValidPortOrRange("8000:"))
        assertFalse(isValidPortOrRange(":8010"))
        assertFalse(isValidPortOrRange("8000:8010:8020"))
        assertFalse(isValidPortOrRange(""))
        assertTrue(portRangesOverlap("8000:8010", "8005"))
        assertTrue(portRangesOverlap("8005", "8000:8010"))
        assertTrue(portRangesOverlap("8000:8010", "8010:8020"))
        assertFalse(portRangesOverlap("8000:8010", "8011:8020"))
        assertEquals("8000:8010", filterPortRangeInput("8000:8010"))
        assertEquals("8000:8010", filterPortRangeInput("80a00::8010"))
        assertEquals("65535:65535", filterPortRangeInput("65535:65535999"))
    }

    @Test
    fun bandMaskPreservesBitsOutsideAllBand() {
        val supported = listOf(1, 3, 7, 20)
        // Original mask has band 41, which all_band does not list.
        val original = bandsToHex(setOf(3, 41))
        assertEquals(setOf(41), preservedBandBits(original, supported))
        val saved = bandMaskWithPreserved(setOf(7), supported, original)
        assertEquals(setOf(7, 41), supportedBands(saved).toSet())
        // Deselecting every supported band still keeps the outside bit.
        val cleared = bandMaskWithPreserved(emptySet(), supported, original)
        assertEquals(setOf(41), supportedBands(cleared).toSet())
        // Bits above 128 round-trip too.
        assertEquals(
            setOf(200), supportedBands(bandsToHex(setOf(200))).toSet()
        )
    }

    @Test
    fun pciMaxNumCap() {
        assertEquals(10, pciMaxNum(null))
        assertEquals(10, pciMaxNum(""))
        assertEquals(10, pciMaxNum("0"))
        assertEquals(10, pciMaxNum("junk"))
        assertEquals(5, pciMaxNum("5"))
        assertEquals(listOf(1L, 2L), parsePciList("1,2", 503))
        assertNull(parsePciList("1,1", 503))
    }

    @Test
    fun reservationOrphanConflictAndOriginalMatch() {
        val bindings = JSONArray()
            .put(
                JSONObject().put("remark", "IP Reservation")
                    .put("ip", "192.168.70.50")
                    .put("mac", "AA:BB:CC:DD:EE:FF")
                    .put("unknown", "own")
            )
            .put(
                JSONObject().put("remark", "IP Reservation")
                    .put("ip", "192.168.70.60")
                    .put("mac", "11:22:33:44:55:66")
                    .put("unknown", "orphan")
            )
            .put(
                JSONObject().put("remark", "manual")
                    .put("ip", "192.168.70.70")
                    .put("mac", "22:33:44:55:66:77")
            )
        val orphans = setOf("11:22:33:44:55:66|192.168.70.60")
        // Own binding: editing IP or MAC is not a self-conflict.
        assertFalse(
            reservationBindingConflict(
                "192.168.70.51", "AA:BB:CC:DD:EE:FF", bindings, orphans
            )
        )
        assertFalse(
            reservationBindingConflict(
                "192.168.70.50", "AA:BB:CC:DD:EE:00", bindings, orphans
            )
        )
        // Orphan: same IP or same MAC (but not both) conflicts.
        assertTrue(
            reservationBindingConflict(
                "192.168.70.60", "AA:BB:CC:DD:EE:00", bindings, orphans
            )
        )
        assertTrue(
            reservationBindingConflict(
                "192.168.70.61", "11:22:33:44:55:66", bindings, orphans
            )
        )
        // Exact orphan match adopts it instead of duplicating.
        assertFalse(
            reservationBindingConflict(
                "192.168.70.60", "11:22:33:44:55:66", bindings, orphans
            )
        )
        // Unrelated binding still conflicts on either field.
        assertTrue(
            reservationBindingConflict(
                "192.168.70.70", "AA:BB:CC:DD:EE:00", bindings, orphans
            )
        )
        // Original object only for the exact IP+MAC pair.
        assertEquals(
            "own",
            originalReservationBinding(
                "192.168.70.50", "aa:bb:cc:dd:ee:ff", bindings
            )?.optString("unknown")
        )
        assertNull(
            originalReservationBinding(
                "192.168.70.51", "AA:BB:CC:DD:EE:FF", bindings
            )
        )
        assertNull(
            originalReservationBinding(
                "192.168.70.50", "11:22:33:44:55:66", bindings
            )
        )
    }

    @Test
    fun dhcpBindPortPreservedFromRaw() {
        val raw = JSONObject().put("bindPort0", "3")
        assertEquals("3", preservedRawField(raw, "bindPort0"))
        val numeric = JSONObject().put("bindPort0", 0)
        assertEquals(0, preservedRawField(numeric, "bindPort0"))
        assertNull(preservedRawField(JSONObject(), "bindPort0"))
        assertNull(
            preservedRawField(
                JSONObject().put("bindPort0", JSONObject.NULL), "bindPort0"
            )
        )
        assertNull(preservedRawField(null, "bindPort0"))
    }
    @Test
    fun devicesDedupedByMac() {
        val dhcp = JSONArray()
            .put(JSONObject().put("hostname", "PS5").put("mac", "aa-bb-cc-dd-ee-ff").put("ip", "192.168.70.100"))
            .put(JSONObject().put("hostname", "Phone").put("mac", "11:22:33:44:55:66").put("ip", "192.168.70.101"))
        val wifi24 = JSONArray()
            .put(JSONObject().put("user", "").put("mac", "AA:BB:CC:DD:EE:FF").put("ip", "").put("ssid", "Home"))
        val wifi5 = JSONArray()
            .put(JSONObject().put("mac", "11:22:33:44:55:66").put("ssid", "Home5"))
            .put(JSONObject().put("mac", "").put("ssid", "x"))
        val devices = dedupeDevices(dhcp, wifi24, wifi5)
        assertEquals(2, devices.size)
        assertEquals("PS5", devices[0].name)
        assertEquals("192.168.70.100", devices[0].ip)
        assertEquals("Home", devices[0].ssid)
        assertEquals("2.4 GHz", devices[0].band)
        assertEquals("5 GHz", devices[1].band)
    }

}
