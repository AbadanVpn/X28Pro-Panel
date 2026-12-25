package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModemClientTest {

    private fun json(text: String) = JSONObject(text)

    @Test
    fun privateIpOnly() {
        assertTrue(ModemClient.isPrivateIp("192.168.70.1"))
        assertTrue(ModemClient.isPrivateIp("10.0.0.5"))
        assertTrue(ModemClient.isPrivateIp("172.16.0.1"))
        assertTrue(ModemClient.isPrivateIp("172.31.255.254"))
        assertFalse(ModemClient.isPrivateIp("172.32.0.1"))
        assertFalse(ModemClient.isPrivateIp("8.8.8.8"))
        assertFalse(ModemClient.isPrivateIp("100.64.0.1"))
        assertFalse(ModemClient.isPrivateIp("127.0.0.1"))
        assertFalse(ModemClient.isPrivateIp("192.168.70.1:8080"))
        assertFalse(ModemClient.isPrivateIp("modem.local"))
        assertFalse(ModemClient.isPrivateIp("192.168.070.1"))
        assertFalse(ModemClient.isPrivateIp("192.168.70.256"))
        assertFalse(ModemClient.isPrivateIp(""))
        // Persian/Arabic digits + Persian decimal separator normalize.
        assertTrue(ModemClient.isPrivateIp("۱۹۲٫۱۶۸٫۷۰٫۱"))
        assertTrue(ModemClient.isPrivateIp("١٩٢.١٦٨.٧٠.١"))
        assertFalse(ModemClient.isPrivateIp("۸٫۸٫۸٫۸"))
    }

    @Test
    fun sessionExpiryOnlyInTopLevelMessageOrStatus() {
        assertTrue(ModemClient.isSessionExpired(json("""{"message":"NO_AUTH"}""")))
        assertTrue(
            ModemClient.isSessionExpired(json("""{"status":"LOGIN_TIMEOUT"}"""))
        )
        // Nested/arbitrary fields (e.g. SMS text) must not log out.
        assertFalse(
            ModemClient.isSessionExpired(
                json("""{"data":{"state":"LOGIN_TIMEOUT"}}""")
            )
        )
        assertFalse(
            ModemClient.isSessionExpired(
                json("""{"sms_list":"NO_AUTH","message":"0"}""")
            )
        )
        assertFalse(ModemClient.isSessionExpired(json("""{"message":"0"}""")))
    }

    @Test
    fun successVariants() {
        assertTrue(ModemClient.successCheck(1, json("""{"success":true}"""), true))
        assertTrue(ModemClient.successCheck(1, json("""{"success":1}"""), true))
        assertTrue(ModemClient.successCheck(1, json("""{"success":"1"}"""), true))
        assertFalse(ModemClient.successCheck(1, json("""{"success":false}"""), true))
        assertFalse(ModemClient.successCheck(1, json("""{"success":0}"""), true))
        assertFalse(ModemClient.successCheck(1, json("""{"success":"0"}"""), true))
        assertTrue(ModemClient.successCheck(1, json("""{"message":"0"}"""), true))
        assertTrue(ModemClient.successCheck(98, json("""{"message":"success"}"""), true))
        assertTrue(ModemClient.successCheck(226, json("""{"message":""}"""), true))
        assertFalse(ModemClient.successCheck(106, json("""{"message":"105"}"""), true))
        assertFalse(
            ModemClient.successCheck(340, json("""{"message":"function close"}"""), true)
        )
    }

    @Test
    fun failureIndicatorsAlwaysWin() {
        assertFalse(
            ModemClient.successCheck(
                295, json("""{"success":true,"errorCode":"3"}"""), true
            )
        )
        assertTrue(ModemClient.successCheck(295, json("""{"errorCode":"0"}"""), true))
        assertTrue(ModemClient.successCheck(262, json("""{"sendInfo":"0"}"""), true))
        assertFalse(ModemClient.successCheck(262, json("""{"sendInfo":"1"}"""), true))
        assertFalse(
            ModemClient.successCheck(
                1, json("""{"success":true,"message":"NO_AUTH"}"""), true
            )
        )
    }

    @Test
    fun perCommandFlagSemantics() {
        // flag=="1" pages
        assertTrue(ModemClient.successCheck(246, json("""{"flag":"1"}"""), true))
        assertFalse(ModemClient.successCheck(246, json("""{"flag":"0"}"""), true))
        // flag=="0" pages
        assertTrue(ModemClient.successCheck(290, json("""{"flag":"0"}"""), true))
        assertFalse(ModemClient.successCheck(290, json("""{"flag":"1"}"""), true))
        // eSIM needs flag 1 and isSuccess 0
        assertTrue(
            ModemClient.successCheck(249, json("""{"flag":"1","isSuccess":"0"}"""), true)
        )
        assertFalse(
            ModemClient.successCheck(249, json("""{"flag":"1","isSuccess":"2"}"""), true)
        )
        // AT command: flag is result text, not a status
        assertTrue(ModemClient.successCheck(270, json("""{"flag":"OK"}"""), true))
    }

    @Test
    fun dataGetToleratesMessageButNotFailure() {
        assertTrue(
            ModemClient.successCheck(
                205, json("""{"message":"LTE","signal_lvl":"4"}"""), false
            )
        )
        assertFalse(
            ModemClient.successCheck(205, json("""{"success":false}"""), false)
        )
        // Rescan is judged by message even though it is a GET.
        assertTrue(ModemClient.successCheck(288, json("""{"message":"0"}"""), false))
        assertFalse(ModemClient.successCheck(288, json("""{"message":"7"}"""), false))
    }

    @Test
    fun maskingCoversIdentifiersAndText() {
        val input = JSONObject()
            .put("ssid", "HomeWifi")
            .put("hostname", "seyed-phone")
            .put("device_sn", "SN123456")
            .put("key", "wifi-password")
            .put("wan_ipv6_ip", "2001:db8:abcd:12::1")
            .put("url", "http://admin:secret@192.168.70.1:8080/path?token=abc")
            .put("note", "client 192.168.70.50 mac AA:BB:CC:DD:EE:FF at 12:34:56")
            .put("network_type_str", "LTE")
        val masked = ModemClient.maskedCopy(input) as JSONObject
        assertEquals("***", masked.getString("ssid"))
        assertEquals("***", masked.getString("hostname"))
        assertEquals("***", masked.getString("device_sn"))
        assertEquals("***", masked.getString("key"))
        assertEquals("2001:x:x:x:x:x:x:x", masked.getString("wan_ipv6_ip"))
        val url = masked.getString("url")
        assertFalse(url.contains("secret"))
        assertFalse(url.contains("abc"))
        assertFalse(url.contains("192.168.70.1"))
        val note = masked.getString("note")
        assertTrue(note.contains("192.168.x.x"))
        assertFalse(note.contains("AA:BB"))
        assertTrue(note.contains("12:34:56"))
        assertEquals("LTE", masked.getString("network_type_str"))
    }

    @Test
    fun successFailAndErrorStringsFail() {
        assertFalse(ModemClient.successCheck(1, json("""{"success":"fail"}"""), true))
        assertFalse(ModemClient.successCheck(1, json("""{"success":"error"}"""), true))
        assertFalse(
            ModemClient.successCheck(205, json("""{"message":"error"}"""), false)
        )
        assertFalse(
            ModemClient.successCheck(
                205, json("""{"message":"function close"}"""), false
            )
        )
        // Empty message + no success field on POST stays ok with no
        // error indicators (unchecked panel pages).
        assertTrue(ModemClient.successCheck(332, json("""{"message":""}"""), true))
        assertTrue(ModemClient.successCheck(332, json("""{}"""), true))
    }

    @Test
    fun flagCmdMissingFlagDoesNotAutoSucceedOnPost() {
        assertFalse(ModemClient.successCheck(260, json("""{"message":""}"""), true))
        assertFalse(ModemClient.successCheck(251, json("""{}"""), true))
        // GET loads of flag pages carry data, not the flag.
        assertTrue(
            ModemClient.successCheck(260, json("""{"greSwitch":"0"}"""), false)
        )
        assertTrue(ModemClient.successCheck(260, json("""{"flag":"1"}"""), true))
    }

    @Test
    fun persianDigitsNormalize() {
        assertEquals("1234567890", Validators.normalizeDigits("۱۲۳۴۵۶۷۸۹۰"))
        assertEquals("123", Validators.normalizeDigits("١٢٣"))
        assertTrue(Validators.isValidPort("۸۰"))
        assertTrue(Validators.isValidPciList("۱۲۳,٤٥٦"))
        assertEquals("123,456", Validators.normalizePciList("۱۲۳,٤٥٦"))
        assertEquals("192.168.70.1", Validators.normalizeDigits("۱۹۲٫۱۶۸٫۷۰٫۱"))
        // Persian comma is text punctuation, not a decimal separator.
        assertEquals("سلام، دنیا", Validators.normalizeDigits("سلام، دنیا"))
    }

    @Test
    fun emptyPostNeverSucceedsExceptUnchecked() {
        // Unknown/checked POST pages: {} is not a success.
        assertFalse(ModemClient.successCheck(1, json("{}"), true))
        assertFalse(ModemClient.successCheck(226, json("{}"), true))
        assertFalse(ModemClient.successCheck(270, json("{}"), true))
        assertTrue(
            ModemClient.successCheck(270, json("{\"flag\":\"OK\"}"), true)
        )
        // Map-documented unchecked POST pages may succeed on {}.
        for (cmd in listOf(332, 17, 337, 336, 30)) {
            assertTrue(
                "cmd $cmd",
                ModemClient.successCheck(cmd, json("{}"), true)
            )
        }
        // ...but explicit failure indicators still fail them.
        assertFalse(
            ModemClient.successCheck(332, json("{\"success\":false}"), true)
        )
        // GET data tolerance is kept; 288 needs its message field.
        assertTrue(ModemClient.successCheck(205, json("{}"), false))
        assertFalse(ModemClient.successCheck(288, json("{}"), false))
    }

    @Test
    fun maskingCoversCellAndPhone() {
        val input = JSONObject()
            .put("username", "admin")
            .put("cell_id", "12345")
            .put("enodeb_id", "678")
            .put("ecgi", "43211-123")
            .put("ncgi", "43211-456")
            .put("plmn", "43211")
            .put("tac", "99")
            .put("lac", "88")
            .put("error", "call 09123456789 at 12:34:56")
        val masked = ModemClient.maskedCopy(input) as JSONObject
        for (key in listOf(
            "username", "cell_id", "enodeb_id", "ecgi", "ncgi",
            "plmn", "tac", "lac"
        )) {
            assertEquals(key, "***", masked.getString(key))
        }
        val error = masked.getString("error")
        assertFalse(error.contains("09123456789"))
        assertTrue(error.contains("12:34:56"))
    }

    @Test
    fun validatorsWifiPortPciPassword() {
        assertFalse(Validators.isValidWifiKey("abcd;1234", false))
        assertTrue(Validators.isValidWifiKey("abcd1234", false))
        assertEquals("123,456", Validators.normalizePciList("+0123,0456"))
        assertEquals("80", Validators.normalizePort("+080"))
        assertEquals("8080", Validators.normalizePort("۸۰۸۰"))
        // Panel password specials include - _ / ? +
        assertTrue(Validators.isValidPanelPassword("Abc123-_"))
        assertTrue(Validators.isValidPanelPassword("Abc123/?"))
        assertTrue(Validators.isValidPanelPassword("Abc123++"))
    }

    @Test
    fun formPayloadRequiresAllWritableFields() {
        val spec = FormSpec(
            title = "t", cmd = 1,
            fields = listOf(
                FField("a", "a"),
                FField("b", "b", FType.SWITCH),
                FField("ro", "ro", FType.READONLY)
            )
        )
        assertTrue(formPayloadOk(spec, json("{\"a\":\"1\",\"b\":\"0\"}")))
        assertFalse(formPayloadOk(spec, json("{\"a\":\"1\"}")))
        assertFalse(formPayloadOk(spec, json("{}")))
        assertFalse(formPayloadOk(spec, null))
    }

    @Test
    fun datasListMissingOrNullIsEmpty() {
        // Real modem: empty rule lists answer without datas.
        assertEquals(0, ModemClient.datasList(json("{}"))!!.length())
        assertEquals(0, ModemClient.datasList(json("{\"datas\":null}"))!!.length())
        assertEquals(0, ModemClient.datasList(json("{\"datas\":[]}"))!!.length())
        assertEquals(
            1,
            ModemClient.datasList(json("{\"datas\":[{\"ip\":\"1.2.3.4\"}]}"))!!.length()
        )
    }

    @Test
    fun datasListMalformedBlocks() {
        assertEquals(null, ModemClient.datasList(null))
        assertEquals(null, ModemClient.datasList(json("{\"datas\":\"x\"}")))
        assertEquals(null, ModemClient.datasList(json("{\"datas\":[1]}")))
        assertEquals(null, ModemClient.datasList(json("{\"datas\":[{\"a\":1},null]}")))
    }

    @Test
    fun defaultFilterMissingDatasIsPanelDefault() {
        assertEquals(false, ModemClient.defaultFilterEnableLink(json("{}")))
        assertEquals(false, ModemClient.defaultFilterEnableLink(json("{\"datas\":null}")))
        assertEquals(false, ModemClient.defaultFilterEnableLink(json("{\"datas\":[]}")))
        assertEquals(false, ModemClient.defaultFilterEnableLink(json("{\"datas\":[{\"acceptAll\":true}]}")))
        assertEquals(true, ModemClient.defaultFilterEnableLink(json("{\"datas\":[{\"acceptAll\":false}]}")))
        assertEquals(true, ModemClient.defaultFilterEnableLink(json("{\"datas\":[{\"acceptAll\":\"false\"}]}")))
        assertEquals(null, ModemClient.defaultFilterEnableLink(json("{\"datas\":\"x\"}")))
        assertEquals(null, ModemClient.defaultFilterEnableLink(null))
    }

    @Test
    fun phonebookMissingDataIsEmpty() {
        assertEquals(0, ModemClient.phonebookData(json("{}"))!!.length())
        assertEquals(0, ModemClient.phonebookData(json("{\"data\":null}"))!!.length())
        assertEquals(1, ModemClient.phonebookData(json("{\"data\":[{\"Id\":1}]}"))!!.length())
        assertEquals(null, ModemClient.phonebookData(json("{\"data\":\"x\"}")))
        assertEquals(null, ModemClient.phonebookData(json("{\"data\":[1]}")))
    }

    @Test
    fun reservationLeaseFlagZeroSuccess() {
        // cmd 115 lease save is judged flag=="0" like the panel.
        assertTrue(ModemClient.successCheck(115, json("{\"flag\":\"0\"}"), true))
        assertFalse(ModemClient.successCheck(115, json("{\"flag\":\"1\"}"), true))
        // Missing flag on the POST is not an automatic success.
        assertFalse(ModemClient.successCheck(115, json("{}"), true))
        // The lease GET load is not judged by the save flag.
        assertTrue(
            ModemClient.successCheck(
                115, json("{\"flag\":\"1\",\"datas\":[]}"), false
            )
        )
    }

    @Test
    fun unicodeDigitsRejectedInIpValidators() {
        // Devanagari digits: Char.isDigit() is true for them, but only
        // ASCII/Persian/Arabic digits are accepted (normalized first).
        val devanagari = "\u0967\u096f\u0968.\u0967\u096c\u096e.\u096d\u0966.\u0967"
        assertFalse(Validators.isValidIpv4(devanagari))
        assertEquals(null, Validators.ipv4ToLong(devanagari))
        assertFalse(ModemClient.isPrivateIp(devanagari))
        assertFalse(Validators.isValidIpv4("192.168.70.\u0967"))
        // Persian/Arabic digits still normalize and pass.
        assertTrue(Validators.isValidIpv4("۱۹۲٫۱۶۸٫۷۰٫۱"))
        assertTrue(ModemClient.isPrivateIp("١٩٢.١٦٨.٧٠.١"))
    }

    @Test
    fun datasMalformedAndErrorIndicatorsBlockChain() {
        // Default-filter chain reads (23/32/21/26): malformed datas or
        // an error indicator must block before any write.
        assertEquals(null, ModemClient.datasList(json("{\"datas\":\"x\"}")))
        assertEquals(null, ModemClient.datasList(json("{\"datas\":[1]}")))
        assertEquals(
            null,
            ModemClient.datasList(json("{\"datas\":[{\"a\":1},null]}"))
        )
        assertTrue(
            ModemClient.hasErrorIndicators(
                json("{\"success\":false,\"datas\":[]}")
            )
        )
        assertFalse(
            ModemClient.hasErrorIndicators(json("{\"datas\":[]}"))
        )
        // Missing/null datas is still the legitimate empty list.
        assertEquals(0, ModemClient.datasList(json("{}"))!!.length())
        assertEquals(
            0, ModemClient.datasList(json("{\"datas\":null}"))!!.length()
        )
    }

    @Test
    fun trafficGateAndPreserve() {
        // Limit on: limitSize/unit/startDate all required.
        assertTrue(trafficLoadedOk("1", "100", "1", "5"))
        assertFalse(trafficLoadedOk("1", null, "1", "5"))
        assertFalse(trafficLoadedOk("1", "100", null, "5"))
        assertFalse(trafficLoadedOk("1", "100", "1", null))
        assertFalse(trafficLoadedOk(null, "100", "1", "5"))
        assertFalse(trafficLoadedOk("", null, null, null))
        // Limit off: panel reads nothing else, save stays possible.
        assertTrue(trafficLoadedOk("0", null, null, null))
        assertTrue(trafficLoadedOk("0", "100", "1", "5"))
        // Blank/invalid while off preserves the loaded values.
        assertEquals(
            Triple("100", "2", "5"),
            trafficSaveValues(false, "", "9", "", "100", "2", "5")
        )
        assertEquals(
            Triple("50", "0", "3"),
            trafficSaveValues(true, "50", "0", "3", "100", "2", "5")
        )
        // Invalid non-blank size while off also preserves the loaded one.
        assertEquals(
            Triple("100", "2", "5"),
            trafficSaveValues(false, "abc", "2", "5", "100", "2", "5")
        )
        assertEquals(
            Triple("100", "2", "5"),
            trafficSaveValues(false, "-3", "2", "5", "100", "2", "5")
        )
        // Nothing ever loaded: panel-like defaults, never blanks.
        assertEquals(
            Triple("1", "1", "1"),
            trafficSaveValues(false, "", "", "", "", "", "")
        )
    }

    @Test
    fun phonebookIdGate() {
        assertTrue(phonebookIdValid(json("{\"Id\":3}")))
        assertTrue(phonebookIdValid(json("{\"Id\":\"3\"}")))
        assertFalse(phonebookIdValid(json("{}")))
        assertFalse(phonebookIdValid(json("{\"Id\":null}")))
        assertFalse(phonebookIdValid(json("{\"Id\":\"\"}")))
        // Comma-carrying Id could delete several contacts via delId.
        assertFalse(phonebookIdValid(json("{\"Id\":\"1,2\"}")))
        assertFalse(phonebookIdValid(null))
    }

    @Test
    fun maskingNumericIdentifiers() {
        val input = JSONObject()
            .put("imei_number", 356789012345678L)
            .put("subscriber_ref", 989123456789L)
            .put("signal", -85)
            .put("frequency", 1850)
        val masked = ModemClient.maskedCopy(input) as JSONObject
        assertEquals("***", masked.getString("imei_number"))
        assertEquals("***", masked.getString("subscriber_ref"))
        assertEquals(-85, masked.getInt("signal"))
        assertEquals(1850, masked.getInt("frequency"))
    }

    @Test
    fun formPayloadJsonNullCountsAbsent() {
        val spec = FormSpec(
            title = "t", cmd = 1,
            fields = listOf(FField("a", "a"), FField("b", "b"))
        )
        assertFalse(
            formPayloadOk(spec, json("{\"a\":\"1\",\"b\":null}"))
        )
        assertTrue(
            formPayloadOk(spec, json("{\"a\":\"1\",\"b\":\"\"}"))
        )
        assertFalse(ModemClient.present(json("{\"a\":null}"), "a"))
        assertTrue(ModemClient.present(json("{\"a\":0}"), "a"))
    }

    @Test
    fun trafficDecimalLimitAcceptedEndToEnd() {
        // 2.5 GB must be posted as 2.5, never silently replaced by
        // the loaded value or "1".
        assertEquals("2.5", trafficDecimalValue("2.5"))
        assertEquals("2.5", trafficDecimalValue("2.50"))
        assertEquals("0.5", trafficDecimalValue(".5"))
        assertEquals("2.5", trafficDecimalValue("۲٫۵"))
        assertEquals(
            Triple("2.5", "1", "5"),
            trafficSaveValues(true, "2.5", "1", "5", "100", "2", "3")
        )
        // A loaded decimal is preserved while the limit is off.
        assertEquals(
            Triple("2.5", "1", "5"),
            trafficSaveValues(false, "", "1", "5", "2.5", "1", "5")
        )
        // Forms the modem may not parse are rejected, not substituted.
        assertEquals(null, trafficDecimalValue("1e3"))
        assertEquals(null, trafficDecimalValue("NaN"))
        assertEquals(null, trafficDecimalValue("0"))
        assertEquals(null, trafficDecimalValue("-2.5"))
        assertEquals(null, trafficDecimalValue("100000"))
        assertEquals(null, trafficDecimalValue("2.5.1"))
        assertEquals(null, trafficDecimalValue(""))
    }

    @Test
    fun ipv6StrictShape() {
        assertTrue(isValidIpv6Loose("::"))
        assertTrue(isValidIpv6Loose("::1"))
        assertTrue(isValidIpv6Loose("1::"))
        assertTrue(isValidIpv6Loose("fe80::1"))
        assertTrue(isValidIpv6Loose("2001:db8:0:0:0:0:2:1"))
        assertTrue(isValidIpv6Loose("2001:db8::2:1"))
        assertTrue(isValidIpv6Loose("::ffff:192.168.70.1"))
        assertTrue(isValidIpv6Loose("1:2:3:4:5:6:192.168.70.1"))
        assertTrue(isValidIpv6Loose("1:2:3:4:5:6:7::"))
        assertFalse(isValidIpv6Loose(":::"))
        assertFalse(isValidIpv6Loose(":::1"))
        assertFalse(isValidIpv6Loose("1:::2"))
        assertFalse(isValidIpv6Loose("1:2:3"))
        assertFalse(isValidIpv6Loose("1:2:3:4:5:6:7"))
        assertFalse(isValidIpv6Loose("1:2:3:4:5:6:7:8:9"))
        assertFalse(isValidIpv6Loose("1:2:3:4:5:6:7:8::"))
        assertFalse(isValidIpv6Loose("1::2::3"))
        assertFalse(isValidIpv6Loose(":1::2"))
        assertFalse(isValidIpv6Loose("1::2:"))
        assertFalse(isValidIpv6Loose("12345::"))
        assertFalse(isValidIpv6Loose("gggg::1"))
        // IPv4 tail only at the end, counting as two groups.
        assertFalse(isValidIpv6Loose("192.168.70.1::5"))
        assertFalse(isValidIpv6Loose("::192.168.70.1:5"))
        assertFalse(isValidIpv6Loose("1:2:3:4:5:6:7:192.168.70.1"))
        assertFalse(isValidIpv6Loose("::ffff:999.168.70.1"))
        assertFalse(isValidIpv6Loose(""))
        assertFalse(isValidIpv6Loose(null))
    }

    @Test
    fun netmaskLanAndDmzChecks() {
        assertTrue(Validators.isValidNetmask("255.255.255.0"))
        assertTrue(Validators.isValidNetmask("255.255.0.0"))
        assertTrue(Validators.isValidNetmask("128.0.0.0"))
        assertFalse(Validators.isValidNetmask("0.0.0.0"))
        assertFalse(Validators.isValidNetmask("255.255.255.255"))
        assertFalse(Validators.isValidNetmask("255.0.255.0"))
        assertFalse(Validators.isValidNetmask("255.255.255.1"))
        assertFalse(Validators.isValidNetmask(""))
        // Unknown LAN is null (blocks saving), never a guessed pass.
        assertEquals(
            null, ipInLanSubnet("192.168.70.50", "", "255.255.255.0")
        )
        assertEquals(
            null, ipInLanSubnet("192.168.70.50", "192.168.70.1", "0.0.0.0")
        )
        assertEquals(
            null,
            ipInLanSubnet("192.168.70.50", "192.168.70.1", "255.0.255.0")
        )
        assertEquals(
            true,
            ipInLanSubnet("192.168.70.50", "192.168.70.1", "255.255.255.0")
        )
        assertEquals(
            false,
            ipInLanSubnet("192.168.71.50", "192.168.70.1", "255.255.255.0")
        )
        // DMZ: network/broadcast/modem addresses are not targets.
        assertEquals(
            true, dmzIpInLan("192.168.70.50", "192.168.70.1", "255.255.255.0")
        )
        assertEquals(
            false, dmzIpInLan("192.168.70.0", "192.168.70.1", "255.255.255.0")
        )
        assertEquals(
            false,
            dmzIpInLan("192.168.70.255", "192.168.70.1", "255.255.255.0")
        )
        assertEquals(
            false, dmzIpInLan("192.168.70.1", "192.168.70.1", "255.255.255.0")
        )
        assertEquals(null, dmzIpInLan("192.168.70.50", "", "255.255.255.0"))
        assertTrue(
            isLanNetworkOrBroadcast(
                "192.168.70.255", "192.168.70.1", "255.255.255.0"
            )
        )
    }

    @Test
    fun strictSuccessHelpers() {
        fun result(ok: Boolean, body: String) =
            CmdResult(1, "t", ok = ok, json = json(body))
        assertTrue(
            ModemClient.messageZeroSuccess(result(true, """{"message":"0"}"""))
        )
        // message=="0" alone on a failed answer is not success.
        assertFalse(
            ModemClient.messageZeroSuccess(result(false, """{"message":"0"}"""))
        )
        assertFalse(
            ModemClient.messageZeroSuccess(
                result(true, """{"message":"0","success":false}""")
            )
        )
        assertFalse(
            ModemClient.messageZeroSuccess(
                result(true, """{"message":"0","errorCode":"5"}""")
            )
        )
        assertFalse(
            ModemClient.messageZeroSuccess(result(true, """{"message":"101"}"""))
        )
        assertTrue(
            ModemClient.successOneSuccess(result(true, """{"success":1}"""))
        )
        assertFalse(
            ModemClient.successOneSuccess(result(false, """{"success":1}"""))
        )
        // Numeric error message beside success==1 is still failure.
        assertFalse(
            ModemClient.successOneSuccess(
                result(true, """{"success":1,"message":"101"}""")
            )
        )
        assertTrue(
            ModemClient.successOneSuccess(
                result(true, """{"success":1,"message":"0"}""")
            )
        )
        assertFalse(ModemClient.strictSuccessBase(result(false, """{}""")))
        assertTrue(ModemClient.strictSuccessBase(result(true, """{}""")))
    }

    @Test
    fun configDownloadVerdict() {
        // Expiry is recognised in plain and JSON form, before the
        // generic JSON rejection.
        assertTrue(
            ModemClient.isConfigSessionExpired(
                "NO_AUTH".toByteArray(Charsets.UTF_8)
            )
        )
        assertTrue(
            ModemClient.isConfigSessionExpired(
                """{"message":"LOGIN_TIMEOUT"}""".toByteArray(Charsets.UTF_8)
            )
        )
        assertFalse(
            ModemClient.isConfigSessionExpired(
                "lanIp=192.168.70.1\nssid=Home\n".toByteArray(Charsets.UTF_8)
            )
        )
        // Plain-text error bodies are not a config export.
        assertFalse(
            ModemClient.isPlausibleConfig(
                "error".toByteArray(Charsets.UTF_8)
            )
        )
        assertFalse(
            ModemClient.isPlausibleConfig(
                "404 Not Found".toByteArray(Charsets.UTF_8)
            )
        )
        assertFalse(
            ModemClient.isPlausibleConfig(
                "<html><body>login</body></html>".toByteArray(Charsets.UTF_8)
            )
        )
        assertFalse(
            ModemClient.isPlausibleConfig(
                """{"message":"0"}""".toByteArray(Charsets.UTF_8)
            )
        )
        assertFalse(ModemClient.isPlausibleConfig(ByteArray(0)))
        // Key=value text and binary bodies pass untouched.
        assertTrue(
            ModemClient.isPlausibleConfig(
                "lanIp=192.168.70.1\nnetMask=255.255.255.0\nssid=Home\n"
                    .toByteArray(Charsets.UTF_8)
            )
        )
        assertTrue(
            ModemClient.isPlausibleConfig(
                ByteArray(256) { (it * 37 % 256).toByte() }
            )
        )
        // Error-like words inside key=value structure still pass.
        assertTrue(
            ModemClient.isPlausibleConfig(
                "timeout=30;ssid=Home;lanIp=192.168.70.1"
                    .toByteArray(Charsets.UTF_8)
            )
        )
    }

    @Test
    fun storedStatusRelocalizes() {
        // Exact strings both directions.
        assertEquals(
            "Session closed; log in again.",
            localizeStatus("نشست بسته شد؛ دوباره وارد شو.", en = true)
        )
        assertEquals(
            "نشست بسته شد؛ دوباره وارد شو.",
            localizeStatus("Session closed; log in again.", en = false)
        )
        // Formatted statuses keep their substituted values.
        assertEquals(
            "Save Wi-Fi?",
            localizeStatus("ذخیره‌ی Wi-Fi؟", en = true)
        )
        assertEquals(
            "ذخیره‌ی Wi-Fi؟",
            localizeStatus("Save Wi-Fi?", en = false)
        )
        assertEquals(
            "آنلاک ناموفق بود. Re-reading failed; " +
                "the values shown may be out of date.",
            localizeStatus(
                "آنلاک ناموفق بود. خواندن دوباره ناموفق بود؛ " +
                    "مقادیر نمایش‌داده‌شده ممکن است قدیمی باشند.",
                en = true
            )
        )
        // Unmatched modem text passes through unchanged.
        assertEquals(
            "some modem text",
            localizeStatus("some modem text", en = true)
        )
    }

    @Test
    fun plmnScanVsSelectCriteria() {
        val scanReq = json("""{"sccan_plmn":"1"}""")
        val selectReq = json(
            """{"plmn_select_cmd":"4","plmn":"43211","act":"7"}"""
        )
        // Scan: list required, message alone is not enough.
        assertTrue(
            ModemClient.successCheck(
                228, json("""{"sccan_plmn_list":"1,Op,Name,43211,7"}"""),
                true, scanReq
            )
        )
        assertFalse(
            ModemClient.successCheck(
                228, json("""{"message":"0"}"""), true, scanReq
            )
        )
        assertFalse(ModemClient.successCheck(228, json("{}"), true, scanReq))
        // Select: message=="0" is the criterion, no list required.
        assertTrue(
            ModemClient.successCheck(
                228, json("""{"message":"0"}"""), true, selectReq
            )
        )
        assertFalse(
            ModemClient.successCheck(
                228,
                json("""{"sccan_plmn_list":"1,Op,Name,43211,7"}"""),
                true, selectReq
            )
        )
        assertFalse(
            ModemClient.successCheck(
                228, json("""{"message":"5"}"""), true, selectReq
            )
        )
        assertFalse(ModemClient.successCheck(228, json("{}"), true, selectReq))
        // Failure indicators win over either criterion.
        assertFalse(
            ModemClient.successCheck(
                228, json("""{"message":"0","success":false}"""),
                true, selectReq
            )
        )
        // Unknown operation: either criterion, never {}.
        assertTrue(
            ModemClient.successCheck(228, json("""{"message":"0"}"""), true)
        )
        assertFalse(ModemClient.successCheck(228, json("{}"), true))
    }

    @Test
    fun configExportNeedsPositiveSuccess() {
        // Empty/indicator-free export must not download a stale file.
        assertFalse(ModemClient.configExportOk(json("{}")))
        assertFalse(ModemClient.configExportOk(json("""{"message":"LTE"}""")))
        assertFalse(ModemClient.configExportOk(json("""{"message":"101"}""")))
        assertFalse(
            ModemClient.configExportOk(
                json("""{"success":true,"errorCode":"3"}""")
            )
        )
        assertFalse(ModemClient.configExportOk(json("""{"success":false}""")))
        assertTrue(ModemClient.configExportOk(json("""{"success":true}""")))
        assertTrue(ModemClient.configExportOk(json("""{"message":"0"}""")))
        assertTrue(ModemClient.configExportOk(json("""{"message":""}""")))
        assertTrue(ModemClient.configExportOk(json("""{"errorCode":"0"}""")))
    }

    @Test
    fun actionCmdStrictPerCommand() {
        // {} is never a successful action.
        for (cmd in listOf(243, 249, 250, 288, 239, 999)) {
            assertFalse("cmd $cmd", ModemClient.actionSuccessCheck(cmd, json("{}")))
        }
        // 243 WPS: 1==success only.
        assertTrue(ModemClient.actionSuccessCheck(243, json("""{"success":1}""")))
        assertTrue(
            ModemClient.actionSuccessCheck(243, json("""{"success":"1"}"""))
        )
        assertFalse(
            ModemClient.actionSuccessCheck(243, json("""{"success":2}"""))
        )
        assertFalse(
            ModemClient.actionSuccessCheck(243, json("""{"message":"0"}"""))
        )
        // 249/250 eSIM: flag==1 and isSuccess==0, both required.
        for (cmd in listOf(249, 250)) {
            assertTrue(
                ModemClient.actionSuccessCheck(
                    cmd, json("""{"flag":"1","isSuccess":"0"}""")
                )
            )
            assertFalse(
                ModemClient.actionSuccessCheck(cmd, json("""{"flag":"1"}"""))
            )
            assertFalse(
                ModemClient.actionSuccessCheck(
                    cmd, json("""{"flag":"0","isSuccess":"0"}""")
                )
            )
            assertFalse(
                ModemClient.actionSuccessCheck(
                    cmd, json("""{"flag":"1","isSuccess":"2"}""")
                )
            )
        }
        // 288 rescan: message=="0".
        assertTrue(
            ModemClient.actionSuccessCheck(288, json("""{"message":"0"}"""))
        )
        assertFalse(
            ModemClient.actionSuccessCheck(288, json("""{"message":"7"}"""))
        )
        // 239 upgrade start: positive indicator / live state only.
        assertTrue(
            ModemClient.actionSuccessCheck(
                239, json("""{"upgrade_from_web":"2"}""")
            )
        )
        assertTrue(
            ModemClient.actionSuccessCheck(239, json("""{"message":"0"}"""))
        )
        assertFalse(
            ModemClient.actionSuccessCheck(
                239, json("""{"upgrade_from_web":"4"}""")
            )
        )
        assertFalse(
            ModemClient.actionSuccessCheck(
                239, json("""{"upgrade_from_web":"1","message":"0"}""")
            )
        )
        // Error indicators win even beside a success field.
        assertFalse(
            ModemClient.actionSuccessCheck(
                243, json("""{"success":1,"message":"101"}""")
            )
        )
    }

    @Test
    fun vlanFlagModeDependent() {
        val bridgeReq = json("""{"isRebootFlag":1}""")
        val normalReq = json("""{"lanMark":"0"}""")
        // Bridge mode (7): truthy success judges, flag ignored.
        assertTrue(
            ModemClient.successCheck(
                290, json("""{"success":true,"flag":"1"}"""), true, bridgeReq
            )
        )
        assertFalse(
            ModemClient.successCheck(
                290, json("""{"flag":"0"}"""), true, bridgeReq
            )
        )
        // Normal mode: flag=="0" required, success alone is not enough.
        assertTrue(
            ModemClient.successCheck(
                290, json("""{"flag":"0"}"""), true, normalReq
            )
        )
        assertFalse(
            ModemClient.successCheck(
                290, json("""{"success":true}"""), true, normalReq
            )
        )
        assertFalse(
            ModemClient.successCheck(
                290, json("""{"success":true,"flag":"1"}"""), true, normalReq
            )
        )
        // Unknown mode: either criterion on a strict base.
        assertTrue(
            ModemClient.successCheck(290, json("""{"success":true}"""), true)
        )
        assertTrue(
            ModemClient.successCheck(290, json("""{"flag":"0"}"""), true)
        )
        assertFalse(ModemClient.successCheck(290, json("{}"), true))
        assertFalse(
            ModemClient.successCheck(
                290, json("""{"success":true,"errorCode":"3"}"""), true
            )
        )
        // GET load is not judged by the save flag.
        assertTrue(
            ModemClient.successCheck(
                290, json("""{"flag":"1","lanMark":"0"}"""), false
            )
        )
    }

    @Test
    fun maskingNamesEmailsAndSessionId() {
        val input = JSONObject()
            .put("loginName", "seyed-admin")
            .put("name", "Seyed")
            .put("deviceName", "phone-1")
            .put("operator_name", "Some Operator")
            .put("note", "mail me at seyed.example+tag@mail.example.com please")
            .put(
                "url",
                "http://192.168.70.1/x?sessionId=abc123&cmd=401"
            )
            .put("cookie", "sessionId=deadbeef; language=EN")
            .put("network_type_str", "LTE")
        val masked = ModemClient.maskedCopy(input) as JSONObject
        assertEquals("***", masked.getString("loginName"))
        assertEquals("***", masked.getString("name"))
        assertEquals("***", masked.getString("deviceName"))
        assertEquals("***", masked.getString("operator_name"))
        val note = masked.getString("note")
        assertFalse(note.contains("seyed.example"))
        assertFalse(note.contains("mail.example.com"))
        assertTrue(note.contains("***@***"))
        val url = masked.getString("url")
        assertFalse(url.contains("abc123"))
        assertTrue(url.contains("sessionId=***"))
        assertTrue(url.contains("cmd=401"))
        val cookie = masked.getString("cookie")
        assertFalse(cookie.contains("deadbeef"))
        assertTrue(cookie.contains("language=EN"))
        assertEquals("LTE", masked.getString("network_type_str"))
    }

    @Test
    fun formPayloadRejectsNonScalarFieldValues() {
        val spec = FormSpec(
            title = "t", cmd = 1,
            fields = listOf(
                FField("a", "a"),
                FField("b", "b", FType.SWITCH),
                FField("ro", "ro", FType.READONLY)
            )
        )
        // String/number/bool scalars are fine.
        assertTrue(formPayloadOk(spec, json("""{"a":"1","b":0}""")))
        assertTrue(formPayloadOk(spec, json("""{"a":1.5,"b":true}""")))
        // Object/array where a field belongs blocks saving.
        assertFalse(
            formPayloadOk(spec, json("""{"a":{"x":1},"b":"0"}"""))
        )
        assertFalse(formPayloadOk(spec, json("""{"a":[1],"b":"0"}""")))
        assertFalse(
            formPayloadOk(
                spec, json("""{"a":"1","b":"0","ro":{"x":1}}""")
            )
        )
        // Absent readonly stays fine.
        assertTrue(formPayloadOk(spec, json("""{"a":"1","b":"0"}""")))
    }

    @Test
    fun networkChoiceAndUncertainAndLogoutGeneration() {
        assertEquals(
            ModemClient.Companion.NetworkChoice.WIFI,
            ModemClient.networkChoice(wifiAvailable = true, vpnActive = true)
        )
        assertEquals(
            ModemClient.Companion.NetworkChoice.WIFI,
            ModemClient.networkChoice(wifiAvailable = true, vpnActive = false)
        )
        assertEquals(
            ModemClient.Companion.NetworkChoice.BLOCKED_VPN,
            ModemClient.networkChoice(wifiAvailable = false, vpnActive = true)
        )
        assertEquals(
            ModemClient.Companion.NetworkChoice.DEFAULT,
            ModemClient.networkChoice(wifiAvailable = false, vpnActive = false)
        )
        // Connect failure (nothing sent) is never uncertain.
        assertFalse(
            ModemClient.lostResponseIsUncertain(
                sent = false, uncertainOnLostResponse = true
            )
        )
        assertTrue(
            ModemClient.lostResponseIsUncertain(
                sent = true, uncertainOnLostResponse = true
            )
        )
        assertFalse(
            ModemClient.lostResponseIsUncertain(
                sent = true, uncertainOnLostResponse = false
            )
        )
        // Only the current generation may send logout to the modem.
        assertTrue(ModemClient.shouldSendLogout(true, 3, 3))
        assertFalse(ModemClient.shouldSendLogout(true, 2, 3))
        assertFalse(ModemClient.shouldSendLogout(false, 3, 3))
        assertFalse(ModemClient.shouldSendLogout(true, 0, 0))
    }

    @Test
    fun secureStoreInvalidKeyClassification() {
        assertTrue(
            SecureStore.isInvalidKeyFailure(
                java.security.InvalidKeyException("bad")
            )
        )
        assertTrue(
            SecureStore.isInvalidKeyFailure(
                RuntimeException(
                    "wrap", java.security.KeyStoreException("gone")
                )
            )
        )
        assertFalse(
            SecureStore.isInvalidKeyFailure(
                javax.crypto.AEADBadTagException("tag")
            )
        )
        assertFalse(
            SecureStore.isInvalidKeyFailure(IllegalArgumentException("x"))
        )
        assertEquals(
            "iv" to "data", SecureStore.parseStoredPassword("iv:data")
        )
        assertEquals(null, SecureStore.parseStoredPassword("nocolon"))
        assertEquals(null, SecureStore.parseStoredPassword(":data"))
        assertEquals(null, SecureStore.parseStoredPassword("iv:"))
    }
}
