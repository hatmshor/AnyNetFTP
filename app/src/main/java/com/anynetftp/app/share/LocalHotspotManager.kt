package com.anynetftp.app.share

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper

data class LocalHotspotInfo(
    val ssid: String,
    val password: String,
    val wifiQrPayload: String
)

class LocalHotspotManager(private val context: Context) {

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    fun start(
        onStarted: (LocalHotspotInfo) -> Unit,
        onError: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onError("Requires Android 8.0+")
            return
        }

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager == null) {
            onError("Wi-Fi service unavailable")
            return
        }

        stop()

        try {
            wifiManager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                        reservation = res
                        val (ssid, pass) = extractCredentials(res)
                        if (ssid.isBlank()) {
                            onError("Hotspot started without readable SSID")
                            return
                        }
                        onStarted(
                            LocalHotspotInfo(
                                ssid = ssid,
                                password = pass,
                                wifiQrPayload = WifiQrCodec.encode(ssid, pass)
                            )
                        )
                    }

                    override fun onStopped() {
                        reservation = null
                    }

                    override fun onFailed(reason: Int) {
                        reservation = null
                        val reasonText = when (reason) {
                            ERROR_TETHERING_DISALLOWED -> "Tethering disallowed"
                            ERROR_INCOMPATIBLE_MODE -> "Incompatible Wi-Fi mode (turn off Wi-Fi or existing hotspot)"
                            ERROR_NO_CHANNEL -> "No Wi-Fi channel available"
                            else -> "Error code $reason"
                        }
                        onError(reasonText)
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (se: SecurityException) {
            onError(se.message ?: "Missing hotspot permission")
        } catch (e: Exception) {
            onError(e.message ?: "Hotspot failed")
        }
    }

    fun stop() {
        runCatching { reservation?.close() }
        reservation = null
    }

    private fun extractCredentials(res: WifiManager.LocalOnlyHotspotReservation): Pair<String, String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cfg = res.softApConfiguration
            val ssid = cfg.ssid.orEmpty()
            val pass = cfg.passphrase.orEmpty()
            ssid to pass
        } else {
            @Suppress("DEPRECATION")
            val cfg = res.wifiConfiguration
            @Suppress("DEPRECATION")
            val ssid = cfg?.SSID.orEmpty()
            @Suppress("DEPRECATION")
            val pass = cfg?.preSharedKey.orEmpty()
            ssid to pass
        }
    }
}
