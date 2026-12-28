package com.anynetftp.app.share

import android.os.Build
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredDevice(
    val deviceName: String,
    val ipAddress: String,
    val httpPort: Int,
    val itemCount: Int,
    val lastSeenMs: Long
) {
    val baseUrl: String get() = "http://$ipAddress:$httpPort"
}

class UdpDiscoveryManager {

    private val broadcasting = AtomicBoolean(false)
    private val listening = AtomicBoolean(false)
    private var broadcastThread: Thread? = null
    private var listenThread: Thread? = null
    private var listenSocket: DatagramSocket? = null

    fun startBroadcasting(httpPort: Int, itemCount: Int, deviceName: String = Build.MODEL ?: "Android") {
        stopBroadcasting()
        broadcasting.set(true)

        val payload = JSONObject().apply {
            put("app", MAGIC)
            put("name", deviceName)
            put("port", httpPort)
            put("count", itemCount)
        }.toString().toByteArray(StandardCharsets.UTF_8)

        broadcastThread = Thread({
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val target = InetAddress.getByName("255.255.255.255")
                while (broadcasting.get()) {
                    runCatching {
                        val packet = DatagramPacket(payload, payload.size, target, DISCOVERY_PORT)
                        socket.send(packet)
                    }
                    try {
                        Thread.sleep(1500L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }, "AnyNetFTP-UdpBroadcast").apply {
            isDaemon = true
            start()
        }
    }

    fun stopBroadcasting() {
        broadcasting.set(false)
        broadcastThread?.interrupt()
        broadcastThread = null
    }

    fun startListening(onDeviceFound: (DiscoveredDevice) -> Unit) {
        stopListening()
        listening.set(true)

        listenThread = Thread({
            try {
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(DISCOVERY_PORT))
                    soTimeout = 2000
                }
                listenSocket = socket
                val buf = ByteArray(2048)

                while (listening.get()) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                        val json = JSONObject(text)
                        if (json.optString("app") != MAGIC) continue
                        val ip = packet.address?.hostAddress ?: continue
                        val port = json.optInt("port", 8090)
                        val name = json.optString("name", ip)
                        val count = json.optInt("count", 0)
                        onDeviceFound(
                            DiscoveredDevice(
                                deviceName = name,
                                ipAddress = ip,
                                httpPort = port,
                                itemCount = count,
                                lastSeenMs = System.currentTimeMillis()
                            )
                        )
                    } catch (_: Exception) {
                        // Socket timeout or invalid packet — keep listening
                    }
                }
            } catch (_: Exception) {
                // Port unavailable
            } finally {
                runCatching { listenSocket?.close() }
                listenSocket = null
            }
        }, "AnyNetFTP-UdpListen").apply {
            isDaemon = true
            start()
        }
    }

    fun stopListening() {
        listening.set(false)
        runCatching { listenSocket?.close() }
        listenSocket = null
        listenThread?.interrupt()
        listenThread = null
    }

    companion object {
        const val DISCOVERY_PORT = 45678
        private const val MAGIC = "ANYNETFTP_SHARE_V2"
    }
}
