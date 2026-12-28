package com.abadanvpn.x28manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelInventoryTest {
    @Test fun multiDhcpCountFromLanMark() {
        assertEquals(0, multiDhcpCount("0"))
        assertEquals(0, multiDhcpCount("1"))
        assertEquals(1, multiDhcpCount("3"))
        assertEquals(2, multiDhcpCount("7"))
        assertEquals(-1, multiDhcpCount(null))
        assertEquals(-1, multiDhcpCount("zz"))
    }

    @Test fun multiDhcpLanMarkRebuiltFromCount() {
        // Empty list on the user's firmware: lanMark low part is 1.
        assertEquals("1", multiDhcpLanMark("1", 0))
        assertEquals("3", multiDhcpLanMark("1", 1))
        assertEquals("7", multiDhcpLanMark("3", 2))
        assertEquals("1", multiDhcpLanMark("7", 0))
        // VLAN high part (above low 4 hex digits) is preserved.
        assertEquals("20003", multiDhcpLanMark("20001", 1))
        assertEquals(2, multiDhcpCount(multiDhcpLanMark("20001", 2)))
    }

    @Test fun phyCellParsing() {
        assertEquals(listOf(1450 to 63), parsePhyCell4g("1450:63"))
        assertEquals(listOf(1450 to null), parsePhyCell4g("1450"))
        assertNull(parsePhyCell4g("1450:999"))
        assertNull(parsePhyCell4g("1450:63,1450:63"))
        assertEquals(
            listOf(Triple(78, 627264, 100)),
            parsePhyCell5g("78:627264:100")
        )
        assertNull(parsePhyCell5g("78:627264:2000"))
        assertNull(parsePhyCell5g("999:627264:100"))
    }

    @Test fun bridgeBindingRoundTrip() {
        assertEquals("Bridge0", bridgeBindingOption("1"))
        assertEquals("Bridge1", bridgeBindingOption("2"))
        assertEquals("Bridge2", bridgeBindingOption("4"))
        assertEquals("none", bridgeBindingOption("0"))
        assertEquals("none", bridgeBindingOption(""))
        assertEquals("1", bridgeBindingValue("Bridge0"))
        assertEquals("4", bridgeBindingValue("Bridge2"))
        assertEquals("0", bridgeBindingValue("none"))
    }
}
