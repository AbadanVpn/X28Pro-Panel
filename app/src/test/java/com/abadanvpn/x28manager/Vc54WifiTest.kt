package com.abadanvpn.x28manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** vc54: country channel lists, DFS/FR filtering, bandwidth rules, maxNum cap. */
class Vc54WifiTest {

    @Test
    fun channelListDependsOnCountry() {
        // US: 2.4G FCC 1-11, 5G FCC incl. 149-165.
        assertEquals(
            listOf("auto") + (1..11).map { it.toString() },
            wifiChannelOptions(false, "US").map { it.first }
        )
        assertTrue(wifiChannelOptions(true, "US").any { it.first == "165" })
        // IR: 2.4G 1-13, 5G ETSI up to 140, no 149+.
        assertEquals("13", wifiChannelOptions(false, "IR").last().first)
        assertFalse(wifiChannelOptions(true, "IR").any { it.first == "149" })
        // NG: 5G only 149-165.
        assertEquals(
            listOf("auto", "149", "153", "157", "161", "165"),
            wifiChannelOptions(true, "NG").map { it.first }
        )
        // Unknown/blank country falls back to the band default list.
        assertEquals(
            wifiChannelOptions(true, "CN").map { it.first },
            wifiChannelOptions(true, "").map { it.first }
        )
        assertEquals(
            wifiChannelOptions(false, "CN").map { it.first },
            wifiChannelOptions(false, "XX").map { it.first }
        )
    }

    @Test
    fun dfsOffHidesDfsNamedChannelsOnly() {
        val irNoDfs = wifiChannelOptions(true, "IR", dfsAllowed = false)
        assertEquals(
            listOf("auto", "36", "40", "44", "48"),
            irNoDfs.map { it.first }
        )
        // NCC list tags 56/60/64 without "(DFS)": panel keeps them.
        val twNoDfs = wifiChannelOptions(true, "TW", dfsAllowed = false)
        assertTrue(twNoDfs.any { it.first == "56" })
        assertFalse(twNoDfs.any { it.first == "100" })
        // DFS labels are shown when DFS is allowed.
        assertTrue(
            wifiChannelOptions(true, "IR").any { it.second == "52(DFS)" }
        )
    }

    @Test
    fun franceFiltersChannelsByBandwidth() {
        assertFalse(
            wifiChannelOptions(true, "FR", bandWidth = "1")
                .any { it.first == "140" }
        )
        val bw80 = wifiChannelOptions(true, "FR", bandWidth = "3")
            .map { it.first }
        assertFalse(bw80.any { it in listOf("132", "136", "140") })
        assertTrue(bw80.contains("128"))
        val bw160 = wifiChannelOptions(true, "FR", bandWidth = "4")
            .map { it.first }
        assertFalse(bw160.any { it in listOf("100", "116", "140") })
        assertTrue(bw160.contains("64"))
    }

    @Test
    fun bandwidthRulesByMode() {
        // 2.4G legacy modes force 20MHz only.
        assertEquals(
            listOf("0"),
            wifiBandWidthOptions(false, "0", "6", true).map { it.first }
        )
        assertEquals(
            listOf("0", "2", "1"),
            wifiBandWidthOptions(false, "6", "6", true).map { it.first }
        )
        // 5G 11a only / channel 165 force 20MHz only.
        assertEquals(
            listOf("0"),
            wifiBandWidthOptions(true, "7", "36", true).map { it.first }
        )
        assertEquals(
            listOf("0"),
            wifiBandWidthOptions(true, "13", "165", true).map { it.first }
        )
        // 5G 11n / 11a-n allow 20/40 only.
        assertEquals(
            listOf("0", "1"),
            wifiBandWidthOptions(true, "8", "36", true).map { it.first }
        )
        // tmp_wlan_para.json has no 160MHz: never offered as a new
        // choice, but a loaded 160MHz stays listed/labelled.
        assertEquals(
            listOf("0", "1", "3"),
            wifiBandWidthOptions(true, "13", "36", true).map { it.first }
        )
        assertEquals(
            listOf("0", "1", "3"),
            wifiBandWidthOptions(true, "13", "36", dfsAllowed = false)
                .map { it.first }
        )
        assertTrue(
            wifiBandWidthOptions(
                true, "13", "36", true, currentBandWidth = "4"
            ).contains("4" to "160MHz")
        )
    }

    @Test
    fun adjustAfterUserChange() {
        // Country change: channel outside the new list resets to auto.
        val v = mutableMapOf(
            "countryCode" to "NG", "channel" to "36",
            "wifiWorkMode" to "13", "bandWidth" to "3", "dfsSwitch" to "0"
        )
        wifiAdjustAdvanced(v, true, "countryCode")
        assertEquals("auto", v["channel"])
        // DFS off: DFS channel resets, 160MHz downgrades to 80MHz.
        val d = mutableMapOf(
            "countryCode" to "IR", "channel" to "52",
            "wifiWorkMode" to "13", "bandWidth" to "4", "dfsSwitch" to "1"
        )
        wifiAdjustAdvanced(d, true, "dfsSwitch")
        assertEquals("auto", d["channel"])
        assertEquals("3", d["bandWidth"])
        // Mode change to 11a only forces 20MHz; 11n drops 80MHz to 20.
        val m = mutableMapOf(
            "countryCode" to "IR", "channel" to "36",
            "wifiWorkMode" to "7", "bandWidth" to "3", "dfsSwitch" to "0"
        )
        wifiAdjustAdvanced(m, true, "wifiWorkMode")
        assertEquals("0", m["bandWidth"])
        m["wifiWorkMode"] = "8"
        m["bandWidth"] = "3"
        wifiAdjustAdvanced(m, true, "wifiWorkMode")
        assertEquals("0", m["bandWidth"])
        // 2.4G legacy mode forces 20MHz; unrelated edits do nothing.
        val g = mutableMapOf(
            "countryCode" to "US", "channel" to "13",
            "wifiWorkMode" to "1", "bandWidth" to "1"
        )
        wifiAdjustAdvanced(g, false, "maxNum")
        assertEquals("13", g["channel"])
        wifiAdjustAdvanced(g, false, "wifiWorkMode")
        assertEquals("0", g["bandWidth"])
        assertEquals("auto", g["channel"]) // 13 not in US list
    }

    @Test
    fun maxNumCapAndValidator() {
        assertEquals(32, wifiMaxNumCap(null))
        assertEquals(32, wifiMaxNumCap(0))
        assertEquals(64, wifiMaxNumCap(64))
        val base = mapOf(
            "maxNum" to "32", "connectNum" to "", "eliminateNum" to "",
            "txPower" to "100", "countryCode" to "IR",
            "channel" to "36", "wifiWorkMode" to "13",
            "bandWidth" to "3", "dfsSwitch" to "0"
        )
        val loaded = base.mapValues { it.value as String? }
        assertEquals(null, wifiAdvancedProblem(base, loaded, true, null))
        // Changed maxNum above the default panel cap (32) is blocked;
        // with a panel cap of 64 it is allowed.
        assertTrue(
            wifiAdvancedProblem(base + ("maxNum" to "40"), loaded, true, null)
                != null
        )
        assertEquals(
            null,
            wifiAdvancedProblem(base + ("maxNum" to "40"), loaded, true, 64)
        )
        // Channel outside the country's list is blocked when changed.
        assertTrue(
            wifiAdvancedProblem(base + ("channel" to "149"), loaded, true, null)
                != null
        )
        // DFS channel with DFS switched off is blocked.
        assertTrue(
            wifiAdvancedProblem(
                base + mapOf("channel" to "52", "dfsSwitch" to "1"),
                loaded, true, null
            ) != null
        )
        // Bandwidth incompatible with the mode is blocked.
        assertTrue(
            wifiAdvancedProblem(
                base + mapOf("wifiWorkMode" to "7", "bandWidth" to "3"),
                loaded, true, null
            ) != null
        )
        // 160MHz cannot be newly selected (not in tmp_wlan_para.json),
        // but a loaded 160MHz kept unchanged does not block saving.
        assertTrue(
            wifiAdvancedProblem(base + ("bandWidth" to "4"), loaded, true, null)
                != null
        )
        val loaded160 = base + ("bandWidth" to "4")
        assertEquals(
            null,
            wifiAdvancedProblem(
                loaded160 + ("maxNum" to "16"),
                loaded160.mapValues { it.value as String? }, true, null
            )
        )
    }
}
