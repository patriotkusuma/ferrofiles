package com.ferrofiles.app.share

import android.net.wifi.WifiManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineHotspotProtocolTest {

    @Test
    fun escapeWifiQrField_escapesSpecialCharactersInSinglePass() {
        assertEquals("", escapeWifiQrField(""))
        assertEquals("FerroDropAP", escapeWifiQrField("FerroDropAP"))
        assertEquals(
            """a\\b\;c\,d\"e\:f""",
            escapeWifiQrField("""a\b;c,d"e:f""")
        )
        assertEquals(
            "Pass\\;word\\:123\\\\\\\"",
            escapeWifiQrField("Pass;word:123\\\"")
        )
    }

    @Test
    fun buildWifiQrPayload_formatsWpaAndNopassAndEscapesSpecialChars() {
        assertEquals(
            "WIFI:T:WPA;S:AndroidShare_8821;P:pass1234;;",
            buildWifiQrPayload("AndroidShare_8821", "pass1234")
        )
        assertEquals(
            """WIFI:T:WPA;S:Ferro\;Hotspot\:1;P:p\\w\,\"9\";;""",
            buildWifiQrPayload("Ferro;Hotspot:1", """p\w,"9"""")
        )
        assertEquals(
            "WIFI:T:nopass;S:FerroOpen;;",
            buildWifiQrPayload("FerroOpen", "")
        )
        assertEquals("", buildWifiQrPayload("", "secret"))
        assertEquals("", buildWifiQrPayload("   ", "secret"))
    }

    @Test
    fun extractCleanSsid_andExtractSsidFromWifiSsid_unquoteSafely() {
        assertEquals("", extractCleanSsid(null))
        assertEquals("", extractCleanSsid(""))
        assertEquals("", extractCleanSsid("   "))
        assertEquals("", extractCleanSsid("\"\""))
        assertEquals("\"", extractCleanSsid("\""))
        assertEquals("AndroidShare_4210", extractCleanSsid("\"AndroidShare_4210\""))
        assertEquals("AndroidShare_4210", extractCleanSsid("  \"AndroidShare_4210\"  "))
        assertEquals("FerroDrop AP", extractCleanSsid("FerroDrop AP"))
        assertEquals("Pixel \"9\" AP", extractCleanSsid("\"Pixel \"9\" AP\""))
        assertEquals("PixelAP_33", extractSsidFromWifiSsid("\"PixelAP_33\""))
        assertEquals("HexFallback01", extractSsidFromWifiSsid("HexFallback01"))
    }

    @Test
    fun selectPrimaryUrl_switchesBetweenLanAndHotspotPreference() {
        val mixedInterfaces = listOf(
            LanInterfaceAddress("wlan0", "192.168.1.45", priority = 0, isSiteLocal = true),
            LanInterfaceAddress("p2p-wlan0-0", "192.168.49.1", priority = 1, isSiteLocal = true),
            LanInterfaceAddress("eth0", "10.0.0.12", priority = 3, isSiteLocal = true)
        )

        // Normal LAN mode prefers wlan0
        assertEquals(
            "http://192.168.1.45:8765",
            selectPrimaryUrl(mixedInterfaces, 8765, preferHotspot = false)
        )
        // Hotspot mode prioritizes p2p / .1 hotspot interface
        assertEquals(
            "http://192.168.49.1:8765",
            selectPrimaryUrl(mixedInterfaces, 8765, preferHotspot = true)
        )

        val softApInterfaces = listOf(
            LanInterfaceAddress("wlan0", "192.168.0.19", priority = 0, isSiteLocal = true),
            LanInterfaceAddress("swlan0", "192.168.43.1", priority = 1, isSiteLocal = true)
        )
        assertEquals(
            "http://192.168.0.19:8765",
            selectPrimaryUrl(softApInterfaces, 8765, preferHotspot = false)
        )
        assertEquals(
            "http://192.168.43.1:8765",
            selectPrimaryUrl(softApInterfaces, 8765, preferHotspot = true)
        )

        val secondaryWlanHotspot = listOf(
            LanInterfaceAddress("wlan0", "192.168.1.25", priority = 0, isSiteLocal = true),
            LanInterfaceAddress("wlan1", "192.168.137.1", priority = 0, isSiteLocal = true)
        )
        assertEquals(
            "http://192.168.1.25:8765",
            selectPrimaryUrl(secondaryWlanHotspot, 8765, preferHotspot = false)
        )
        assertEquals(
            "http://192.168.137.1:8765",
            selectPrimaryUrl(secondaryWlanHotspot, 8765, preferHotspot = true)
        )

        val dynamicSubnetGateway = listOf(
            LanInterfaceAddress("wlan0", "192.168.1.80", priority = 0, isSiteLocal = true),
            LanInterfaceAddress("br0", "192.168.215.1", priority = 4, isSiteLocal = true)
        )
        assertEquals(
            "http://192.168.1.80:8765",
            selectPrimaryUrl(dynamicSubnetGateway, 8765, preferHotspot = false)
        )
        assertEquals(
            "http://192.168.215.1:8765",
            selectPrimaryUrl(dynamicSubnetGateway, 8765, preferHotspot = true)
        )

        // Edge cases: empty list or invalid port
        assertEquals("http://127.0.0.1:8765", selectPrimaryUrl(emptyList(), 8765, preferHotspot = true))
        assertEquals("", selectPrimaryUrl(mixedInterfaces, 0, preferHotspot = true))
    }

    @Test
    fun describeHotspotFailure_returnsActionableIndonesianMessages() {
        val noChannel = describeHotspotFailure(WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL)
        val incompatible = describeHotspotFailure(WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE)
        val disallowed = describeHotspotFailure(WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED)
        val genericNoGps = describeHotspotFailure(
            WifiManager.LocalOnlyHotspotCallback.ERROR_GENERIC,
            locationEnabled = false
        )

        assertTrue(noChannel.contains("Hotspot Portabel"))
        assertTrue(incompatible.contains("bentrok", ignoreCase = true))
        assertTrue(disallowed.contains("dibatasi", ignoreCase = true))
        assertTrue(genericNoGps.contains("Lokasi (GPS)"))
        assertTrue(genericNoGps.contains("Hotspot Portabel"))
    }
}
