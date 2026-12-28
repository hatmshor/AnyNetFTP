package com.anynetftp.app.net

import com.anynetftp.app.model.NetworkAddressInfo
import com.anynetftp.app.model.NetworkType
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.Locale

object NetworkDiscovery {

    private val IGNORED_PREFIXES = listOf(
        "lo", "dummy", "rmnet", "ccmni", "pdp", "v4-rmnet", "clat", "ip6tnl", "sit"
    )

    /**
     * Enumerates all active non-loopback IPv4 network interfaces regardless of whether Wi-Fi is on.
     * Supports Wi-Fi, Hotspot (SoftAP), USB Tethering (RNDIS/NCM/ECM), Ethernet, Bluetooth PAN, and VPN.
     */
    fun getActiveAddresses(
        ftpPort: Int,
        httpPort: Int,
        httpEnabled: Boolean
    ): List<NetworkAddressInfo> {
        val results = mutableListOf<NetworkAddressInfo>()
        val seenIps = mutableSetOf<String>()

        val interfaces = try {
            Collections.list(NetworkInterface.getNetworkInterfaces())
        } catch (_: Exception) {
            emptyList()
        }

        for (nif in interfaces) {
            try {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.orEmpty().lowercase(Locale.ROOT)
                if (isIgnoredInterface(name)) continue

                val addresses = Collections.list(nif.inetAddresses)
                for (addr in addresses) {
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("127.") || ip.startsWith("169.254.")) continue
                    if (!seenIps.add(ip)) continue

                    val type = classifyInterface(name, ip)
                    results.add(
                        NetworkAddressInfo(
                            interfaceName = nif.name,
                            ipAddress = ip,
                            type = type,
                            ftpPort = ftpPort,
                            httpPort = httpPort,
                            httpEnabled = httpEnabled
                        )
                    )
                }
            } catch (_: Exception) {
                // Skip unreadable interfaces on restricted OEM builds
            }
        }

        return results.sortedWith(
            compareBy<NetworkAddressInfo> { it.type.priority }
                .thenBy { it.interfaceName }
                .thenBy { it.ipAddress }
        )
    }

    fun isIgnoredInterface(rawName: String): Boolean {
        val name = rawName.lowercase(Locale.ROOT)
        return IGNORED_PREFIXES.any { name.startsWith(it) }
    }

    fun classifyInterface(rawName: String, ipAddress: String): NetworkType {
        val name = rawName.lowercase(Locale.ROOT)

        // USB Tethering detection
        if (name.startsWith("rndis") ||
            name.startsWith("usb") ||
            name.startsWith("ncm") ||
            name.startsWith("ecm") ||
            name.contains("rndis") ||
            ipAddress.startsWith("192.168.42.")
        ) {
            return NetworkType.USB_TETHERING
        }

        // Hotspot / SoftAP / Wi-Fi Direct detection
        if (name.startsWith("ap") ||
            name.startsWith("swlan") ||
            name.startsWith("softap") ||
            name.startsWith("p2p") ||
            name == "wlan1" ||
            name == "wlan2" ||
            ipAddress.startsWith("192.168.43.") ||
            ipAddress.startsWith("192.168.49.") ||
            ipAddress.startsWith("192.168.137.")
        ) {
            return NetworkType.HOTSPOT
        }

        // Bluetooth PAN
        if (name.startsWith("bt-pan") || name.startsWith("bnep") || ipAddress.startsWith("192.168.44.")) {
            return NetworkType.BLUETOOTH
        }

        // Ethernet
        if (name.startsWith("eth") || name.startsWith("enp") || name.startsWith("ens") || name.startsWith("eno")) {
            return NetworkType.ETHERNET
        }

        // Standard Wi-Fi
        if (name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("wlp")) {
            return NetworkType.WIFI
        }

        // VPN / Tunnel
        if (name.startsWith("tun") || name.startsWith("tap") || name.startsWith("wg") || name.startsWith("ppp")) {
            return NetworkType.VPN
        }

        return NetworkType.OTHER
    }
}
