package com.anynetftp.app

import com.anynetftp.app.model.NetworkType
import com.anynetftp.app.net.NetworkDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDiscoveryTest {

    @Test
    fun classifiesHotspotInterfacesAndSubnets() {
        assertEquals(NetworkType.HOTSPOT, NetworkDiscovery.classifyInterface("ap0", "192.168.43.1"))
        assertEquals(NetworkType.HOTSPOT, NetworkDiscovery.classifyInterface("swlan0", "192.168.100.1"))
        assertEquals(NetworkType.HOTSPOT, NetworkDiscovery.classifyInterface("wlan1", "10.0.0.1"))
        assertEquals(NetworkType.HOTSPOT, NetworkDiscovery.classifyInterface("wlan0", "192.168.43.1"))
    }

    @Test
    fun classifiesUsbTetheringInterfacesAndSubnets() {
        assertEquals(NetworkType.USB_TETHERING, NetworkDiscovery.classifyInterface("rndis0", "192.168.42.129"))
        assertEquals(NetworkType.USB_TETHERING, NetworkDiscovery.classifyInterface("usb0", "192.168.12.1"))
        assertEquals(NetworkType.USB_TETHERING, NetworkDiscovery.classifyInterface("ncm0", "172.16.0.1"))
        assertEquals(NetworkType.USB_TETHERING, NetworkDiscovery.classifyInterface("eth0", "192.168.42.129"))
    }

    @Test
    fun classifiesWifiEthernetBluetoothAndVpn() {
        assertEquals(NetworkType.WIFI, NetworkDiscovery.classifyInterface("wlan0", "192.168.1.55"))
        assertEquals(NetworkType.ETHERNET, NetworkDiscovery.classifyInterface("eth0", "192.168.1.20"))
        assertEquals(NetworkType.BLUETOOTH, NetworkDiscovery.classifyInterface("bt-pan", "192.168.44.1"))
        assertEquals(NetworkType.VPN, NetworkDiscovery.classifyInterface("tun0", "10.8.0.2"))
    }

    @Test
    fun ignoresLoopbackAndCellularInterfaces() {
        assertTrue(NetworkDiscovery.isIgnoredInterface("lo"))
        assertTrue(NetworkDiscovery.isIgnoredInterface("rmnet_data0"))
        assertTrue(NetworkDiscovery.isIgnoredInterface("ccmni0"))
        assertTrue(NetworkDiscovery.isIgnoredInterface("dummy0"))
        assertFalse(NetworkDiscovery.isIgnoredInterface("rndis0"))
        assertFalse(NetworkDiscovery.isIgnoredInterface("ap0"))
        assertFalse(NetworkDiscovery.isIgnoredInterface("wlan0"))
    }
}
