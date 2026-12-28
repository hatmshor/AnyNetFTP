package com.anynetftp.app.model

enum class NetworkType(val labelAr: String, val labelEn: String, val priority: Int) {
    HOTSPOT("نقطة اتصال (Hotspot)", "Hotspot", 1),
    USB_TETHERING("مشاركة USB (Tethering)", "USB Tethering", 2),
    WIFI("واي فاي (Wi-Fi)", "Wi-Fi", 3),
    ETHERNET("كابل شبكة (Ethernet)", "Ethernet", 4),
    BLUETOOTH("ربط بلوتوث (PAN)", "Bluetooth PAN", 5),
    VPN("شبكة خاصة (VPN)", "VPN", 6),
    OTHER("شبكة محلية", "Local Network", 7)
}

data class NetworkAddressInfo(
    val interfaceName: String,
    val ipAddress: String,
    val type: NetworkType,
    val ftpPort: Int,
    val httpPort: Int,
    val httpEnabled: Boolean
) {
    val ftpUrl: String get() = "ftp://$ipAddress:$ftpPort"
    val httpUrl: String get() = "http://$ipAddress:$httpPort"
}
