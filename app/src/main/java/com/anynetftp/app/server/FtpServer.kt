package com.anynetftp.app.server

import com.anynetftp.app.model.ServerSettings
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class FtpServer(
    private val settings: ServerSettings,
    private val onLog: (String) -> Unit = {},
    private val onConnectionCountChanged: (Int) -> Unit = {}
) {
    private val running = AtomicBoolean(false)
    private val activeConnections = AtomicInteger(0)
    private val sessions = CopyOnWriteArraySet<FtpSession>()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: settings.ftpPort

    val isRunning: Boolean
        get() = running.get()

    @Throws(Exception::class)
    fun start() {
        if (!running.compareAndSet(false, true)) return

        val rootDir = File(settings.rootPath)
        if (!rootDir.exists()) {
            rootDir.mkdirs()
        }

        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            // Bind to 0.0.0.0 so Wi-Fi, Hotspot, USB Tethering, Ethernet all work seamlessly
            socket.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), settings.ftpPort), 50)
        } catch (e: Exception) {
            running.set(false)
            runCatching { socket.close() }
            throw e
        }

        serverSocket = socket
        executor = Executors.newCachedThreadPool()

        onLog("FTP server listening on 0.0.0.0:${socket.localPort}")

        acceptThread = Thread({
            while (running.get()) {
                val clientSocket = try {
                    socket.accept()
                } catch (_: Exception) {
                    if (running.get()) continue else break
                }

                val session = FtpSession(
                    controlSocket = clientSocket,
                    rootDir = rootDir,
                    settings = settings,
                    onLog = onLog,
                    onClosed = { closed ->
                        sessions.remove(closed)
                        onConnectionCountChanged(activeConnections.decrementAndGet().coerceAtLeast(0))
                    }
                )
                sessions.add(session)
                onConnectionCountChanged(activeConnections.incrementAndGet())
                executor?.execute(session)
            }
        }, "AnyNetFTP-Accept").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return

        runCatching { serverSocket?.close() }
        serverSocket = null

        for (session in sessions) {
            runCatching { session.forceClose() }
        }
        sessions.clear()

        executor?.shutdownNow()
        executor = null
        acceptThread = null

        activeConnections.set(0)
        onConnectionCountChanged(0)
        onLog("FTP server stopped")
    }
}
