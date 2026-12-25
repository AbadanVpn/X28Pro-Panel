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
}
