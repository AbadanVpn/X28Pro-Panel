package com.abadanvpn.x28manager

import org.junit.Assert.assertEquals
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
}
