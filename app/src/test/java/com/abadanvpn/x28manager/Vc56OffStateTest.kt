package com.abadanvpn.x28manager

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** vc56: firmware off/empty states are neutral, not red read errors. */
class Vc56OffStateTest {

    private fun json(text: String) = JSONObject(text)

    @Test
    fun meshTopologyOffIsNotError() {
        // cmd 315: message 0=ok, 1=normalError (MESH off), else noSupport.
        assertTrue(ModemClient.successCheck(315, json("""{"message":"0"}"""), false))
        assertTrue(ModemClient.successCheck(315, json("""{"message":"1"}"""), false))
        assertTrue(ModemClient.successCheck(315, json("""{"message":"2"}"""), false))
        // Other commands keep numeric-message-as-error.
        assertFalse(ModemClient.successCheck(281, json("""{"message":"1"}"""), false))
        assertFalse(ModemClient.successCheck(332, json("""{"message":"500"}"""), false))
    }

    private fun tunnelSpec() = FormSpec(
        title = "t", cmd = 332, omitWhenSwitchOff = "vxlanSwitch",
        fields = listOf(
            FField("vxlanSwitch", "s", FType.SWITCH),
            FField("tunnelName", "n", FType.TEXT),
            FField("vni", "v", FType.NUMBER)
        )
    )

    @Test
    fun offStateOmitsDependents() {
        val spec = tunnelSpec()
        assertTrue(formOffState(spec, json("{}")))
        assertTrue(formOffState(spec, json("""{"vxlanSwitch":"0"}""")))
        assertTrue(formPayloadOk(spec, json("{}")))
        assertTrue(formPayloadOk(spec, json("""{"vxlanSwitch":"0"}""")))
    }

    @Test
    fun onStateStillNeedsEveryField() {
        val spec = tunnelSpec()
        assertFalse(formOffState(spec, json("""{"vxlanSwitch":"1"}""")))
        assertFalse(formPayloadOk(spec, json("""{"vxlanSwitch":"1"}""")))
        assertTrue(
            formPayloadOk(
                spec,
                json("""{"vxlanSwitch":"1","tunnelName":"a","vni":"1"}""")
            )
        )
    }

    @Test
    fun unknownSwitchStillMalformed() {
        val spec = tunnelSpec()
        assertFalse(formOffState(spec, json("""{"vxlanSwitch":"2"}""")))
        assertFalse(formPayloadOk(spec, json("""{"vxlanSwitch":"2"}""")))
        // Non-scalar dependent while off is still malformed.
        assertFalse(
            formPayloadOk(spec, json("""{"vxlanSwitch":"0","vni":{}}"""))
        )
    }
}
