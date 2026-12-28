package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc57: exact response shapes captured from the real modem
 * 2026-12-28 (x28-error-capture.txt, secrets masked). The vc56
 * guessed shapes were wrong; these fixtures are the evidence.
 */
class Vc57CaptureTest {

    private fun json(text: String) = JSONObject(text)

    @Test
    fun meshTopologyCapturedShapeIsNeutral() {
        // cmd 315 while MESH off: success:true + message:"1".
        val body = json("""{"success":true,"cmd":315,"message":"1"}""")
        assertTrue(ModemClient.successCheck(315, body, false))
        // cmd 314 state loads fine.
        val state = json(
            """{"success":true,"cmd":314,"mesh_switch":"0","mesh_role":"0","curMode":"2"}"""
        )
        assertFalse(ModemClient.hasErrorIndicators(state))
    }

    private fun vxlanSpec() = FormSpec(
        title = "t", cmd = 332, omitWhenSwitchOff = "vxlanSwitch",
        fields = listOf(
            FField("vxlanSwitch", "s", FType.SWITCH),
            FField("tunnelName", "n", FType.TEXT),
            FField("vni", "v", FType.NUMBER),
            FField("dstport", "p", FType.NUMBER),
            FField("remoteIP", "r", FType.TEXT)
        )
    )

    @Test
    fun vxlanCapturedEmptySwitchIsOff() {
        // cmd 332 never configured: every field present but empty,
        // including the switch itself.
        val body = json(
            """{"success":true,"cmd":332,"vxlanSwitch":"","tunnelName":"","vni":"","dstport":"","remoteIP":""}"""
        )
        assertTrue(formOffState(vxlanSpec(), body))
        assertTrue(formSwitchFieldsOk(vxlanSpec(), body))
        assertTrue(formPayloadOk(vxlanSpec(), body))
        // Unknown non-empty switch still blocks.
        val bad = json("""{"success":true,"cmd":332,"vxlanSwitch":"2"}""")
        assertFalse(formOffState(vxlanSpec(), bad))
        assertFalse(formPayloadOk(vxlanSpec(), bad))
    }

    @Test
    fun ipsecCapturedOffShapeLoads() {
        // cmd 281 subcmd 0 while off: all fields present, dependent
        // switch ikeDpdSwitch:"" and most values empty.
        val spec = FormSpec(
            title = "t", cmd = 281, omitWhenSwitchOff = "ipsecSwitch",
            fields = listOf(
                FField("ipsecSwitch", "s", FType.SWITCH),
                FField("ikeDpdSwitch", "d", FType.SWITCH),
                FField("ruleName", "n", FType.TEXT),
                FField("connectType", "c", FType.CHOICE)
            )
        )
        val body = json(
            """{"success":true,"cmd":281,"ipsecSwitch":"0","ruleName":"","localIp":"10.0.0.1","peerIp":"","ikeDpdSwitch":"","ikeEncrypt":"aes128","connectType":"transport","preshare":"***","vpnSwitch":"0","vpnMode":"1","ikeVersion":"1"}"""
        )
        assertTrue(formOffState(spec, body))
        assertTrue(formSwitchFieldsOk(spec, body))
        assertTrue(formPayloadOk(spec, body))
        // IPSec status subcmd 1: empty message = no tunnel.
        val status = json("""{"success":true,"cmd":281,"message":""}""")
        assertTrue(ModemClient.successCheck(281, status, false))
    }

    @Test
    fun vpnConflictCapturedEmptyVxlanSwitchIsOff() {
        // cmd 425: vxlanSwitch:"" alongside real "0" switches.
        val body = json(
            """{"success":true,"cmd":425,"vpn_switch":"0","greSwitch":"0","l2tpv3Switch":"0","vxlanSwitch":"","ipsecSwitch":"0","ipSecConnectType":"transport"}"""
        )
        assertTrue(vpnSwitchesValid(body))
        assertEquals("0", vpnSwitchValue(body, "vxlanSwitch"))
        assertEquals(emptyList<String>(), vpnConflictOthers(body, "ipsecSwitch", "0"))
    }

    @Test
    fun vlanCapturedTemplateSlotsAreZeroVlans() {
        // cmd 290: all 16 slots sent; vlanId empty everywhere,
        // slots 0-3 carry template defaults, lanMark:"1".
        val body = JSONObject().put("success", true).put("cmd", 290)
        for (i in 0 until 16) {
            body.put("vlanId$i", "")
            body.put("vlanIp$i", if (i < 4) "192.168.${(i + 1) * 10}.1" else "")
            body.put("vlanDhcpServer$i", if (i < 4) "0" else "")
        }
        body.put("lanMark", "1").put("supprtList", "70F0F0F")
        assertEquals(0, vlanCount(body))
        // A configured first VLAN counts; template slots after it don't.
        body.put("vlanId0", "100")
        assertEquals(1, vlanCount(body))
        body.put("vlanId1", "200")
        assertEquals(2, vlanCount(body))
    }
}
