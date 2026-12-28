package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** vc46 audit fixes: cmd 272 flag, partial-load gates, validators, masking. */
class Vc46AuditTest {

    // Item 1: VPN save (cmd 272) is flag-judged like the panel.
    @Test
    fun vpnSaveFlagJudgement() {
        assertFalse(
            ModemClient.successCheck(
                272, JSONObject("""{"flag":0,"success":true}"""), true
            )
        )
        assertFalse(
            ModemClient.successCheck(
                272, JSONObject("""{"flag":"0","success":true}"""), true
            )
        )
        assertTrue(
            ModemClient.successCheck(
                272, JSONObject("""{"flag":1}"""), true
            )
        )
        assertTrue(
            ModemClient.successCheck(
                272, JSONObject("""{"flag":"1"}"""), true
            )
        )
        assertFalse(
            ModemClient.successCheck(
                272, JSONObject("""{"flag":"2"}"""), true
            )
        )
    }

    // Item 4/3: cmd 425 switches fail closed on null/non-numeric, and
    // IPSec conflicts with PPTP only (L2TP+IPSec is allowed).
    @Test
    fun vpnConflictGateFailsClosed() {
        fun switches(
            gre: Any = "0", vxlan: Any = "0", l2tpv3: Any = "0",
            ipsec: Any = "0", vpn: Any = "0"
        ) = JSONObject()
            .put("greSwitch", gre).put("vxlanSwitch", vxlan)
            .put("l2tpv3Switch", l2tpv3).put("ipsecSwitch", ipsec)
            .put("vpn_switch", vpn)

        assertTrue(vpnSwitchesValid(switches()))
        assertTrue(vpnSwitchesValid(switches(gre = 1, vpn = true)))
        assertFalse(vpnSwitchesValid(switches(gre = JSONObject.NULL)))
        assertFalse(vpnSwitchesValid(switches(ipsec = "yes")))
        assertFalse(
            vpnSwitchesValid(JSONObject("""{"greSwitch":"0"}"""))
        )
        assertFalse(vpnSwitchesValid(null))

        // L2TP (mode 0) + IPSec: allowed both ways.
        assertEquals(
            emptyList<String>(),
            vpnConflictOthers(switches(ipsec = "1"), "vpn_switch", "0")
        )
        assertEquals(
            emptyList<String>(),
            vpnConflictOthers(switches(vpn = "1"), "ipsecSwitch", "0")
        )
        // PPTP (mode 1) + IPSec: forbidden both ways.
        assertEquals(
            listOf("ipsecSwitch"),
            vpnConflictOthers(switches(ipsec = "1"), "vpn_switch", "1")
        )
        assertEquals(
            listOf("vpn_switch"),
            vpnConflictOthers(switches(vpn = "1"), "ipsecSwitch", "1")
        )
        // Unknown mode with IPSec/VPN on: fail closed.
        assertNull(
            vpnConflictOthers(switches(ipsec = "1"), "vpn_switch", null)
        )
        assertNull(
            vpnConflictOthers(switches(vpn = "1"), "ipsecSwitch", null)
        )
        // GRE/VXLAN/L2TPv3 conflict with VPN and IPSec alike.
        assertEquals(
            listOf("greSwitch"),
            vpnConflictOthers(switches(gre = "1"), "vpn_switch", "0")
        )
        assertEquals(
            listOf("vxlanSwitch"),
            vpnConflictOthers(switches(vxlan = "1"), "ipsecSwitch", "0")
        )
        assertNull(
            vpnConflictOthers(switches(gre = JSONObject.NULL), "greSwitch")
        )
    }

    // Item 4/6: partial/non-scalar form payloads never enable saving.
    @Test
    fun formPayloadRejectsNullAndNonScalar() {
        val spec = FormSpec(
            title = "t", cmd = 281,
            fields = listOf(
                FField("connectType", "c", FType.CHOICE),
                FField("preshare", "p", FType.PASSWORD)
            )
        )
        assertTrue(
            formPayloadOk(
                spec,
                JSONObject("""{"connectType":"tunnel","preshare":"x"}""")
            )
        )
        assertFalse(
            formPayloadOk(
                spec,
                JSONObject("""{"connectType":null,"preshare":"x"}""")
            )
        )
        assertFalse(
            formPayloadOk(
                spec,
                JSONObject("""{"connectType":{"a":1},"preshare":"x"}""")
            )
        )
        assertFalse(
            formPayloadOk(
                spec,
                JSONObject("""{"connectType":"tunnel","preshare":["x"]}""")
            )
        )
        assertFalse(isScalarFieldValue(JSONObject()))
        assertFalse(isScalarFieldValue(null))
        assertTrue(isScalarFieldValue("1"))
        assertTrue(isScalarFieldValue(1))
        assertTrue(isScalarFieldValue(true))
    }

    // Item 7: signed numbers rejected; Persian-digit IP host normalized.
    @Test
    fun validatorsRejectSignedAndNormalizeHost() {
        assertFalse(Validators.isValidPort("+80"))
        assertFalse(Validators.isValidPort("-80"))
        assertTrue(Validators.isValidPort("80"))
        assertTrue(Validators.isValidPort("۸۰"))
        assertFalse(Validators.isValidMtu("+1400", "IP"))
        assertTrue(Validators.isValidMtu("1400", "IP"))
        assertNull(Validators.parseUnsignedInt("+80"))
        assertNull(Validators.parseUnsignedInt("-0"))
        assertEquals(80, Validators.parseUnsignedInt("۸۰"))
        assertFalse(Validators.isPositiveInt("+5"))
        assertFalse(Validators.isValidPciList("+5"))
        assertTrue(Validators.isValidPciList("5,۱۲"))

        assertEquals(
            "192.168.70.1",
            Validators.normalizeHost("۱۹۲.۱۶۸.۷۰.۱")
        )
        assertEquals(
            "vpn.example.com",
            Validators.normalizeHost(" vpn.example.com ")
        )
        assertTrue(Validators.isValidHost("۱۹۲.۱۶۸.۷۰.۱"))
    }

    // Item 8: preshare / presharedKey / *Key masked in diagnostics.
    @Test
    fun maskingCoversPreshareAndKeys() {
        val input = JSONObject()
            .put("preshare", "secret1")
            .put("presharedKey", "secret2")
            .put("wifiKey", "secret3")
            .put("customKey", "secret4")
            .put("mtu", "1400")
        val masked = ModemClient.maskedCopy(input) as JSONObject
        assertEquals("***", masked.optString("preshare"))
        assertEquals("***", masked.optString("presharedKey"))
        assertEquals("***", masked.optString("wifiKey"))
        assertEquals("***", masked.optString("customKey"))
        assertEquals("1400", masked.optString("mtu"))
    }
}
