package com.anynetftp.app.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.anynetftp.app.MainActivity
import com.anynetftp.app.R
import com.anynetftp.app.model.ServerSettings
import com.anynetftp.app.net.NetworkDiscovery
import com.anynetftp.app.util.ServerStateHolder

class FileTransferService : Service() {

    private var ftpServer: FtpServer? = null
    private var httpServer: HttpFileServer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServersAndService()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val settings = ServerSettings(
                    rootPath = intent.getStringExtra(EXTRA_ROOT_PATH) ?: filesDir.absolutePath,
                    ftpPort = intent.getIntExtra(EXTRA_FTP_PORT, ServerSettings.DEFAULT_FTP_PORT),
                    httpPort = intent.getIntExtra(EXTRA_HTTP_PORT, ServerSettings.DEFAULT_HTTP_PORT),
                    httpEnabled = intent.getBooleanExtra(EXTRA_HTTP_ENABLED, true),
                    anonymousAllowed = intent.getBooleanExtra(EXTRA_ANONYMOUS, true),
                    username = intent.getStringExtra(EXTRA_USERNAME) ?: "admin",
                    password = intent.getStringExtra(EXTRA_PASSWORD) ?: "1234",
                    readOnly = intent.getBooleanExtra(EXTRA_READ_ONLY, false)
                )
                startServers(settings)
            }
        }
        return START_NOT_STICKY
    }

    private fun startServers(settings: ServerSettings) {
        stopServersOnly()
        createNotificationChannel()

        val initialText = buildNotificationText(settings.ftpPort, settings.httpPort, settings.httpEnabled)
        startForeground(NOTIFICATION_ID, buildNotification(initialText))

        acquireWakeLock()

        var ftpOk = false
        var httpOk = false
        var errorMsg: String? = null

        try {
            val ftp = FtpServer(
                settings = settings,
                onLog = { msg -> ServerStateHolder.addLog(msg) },
                onConnectionCountChanged = { count ->
                    ServerStateHolder.update { it.copy(activeConnections = count) }
                }
            )
            ftp.start()
            ftpServer = ftp
            ftpOk = true
        } catch (e: Exception) {
            errorMsg = "فشل تشغيل FTP: ${e.message}"
            ServerStateHolder.addLog(errorMsg)
        }

        if (settings.httpEnabled) {
            try {
                val http = HttpFileServer(
                    settings = settings,
                    onLog = { msg -> ServerStateHolder.addLog(msg) }
                )
                http.start()
                httpServer = http
                httpOk = true
            } catch (e: Exception) {
                val httpErr = "فشل تشغيل واجهة المتصفح: ${e.message}"
                errorMsg = if (errorMsg == null) httpErr else "$errorMsg\n$httpErr"
                ServerStateHolder.addLog(httpErr)
            }
        }

        ServerStateHolder.update {
            it.copy(
                isRunning = ftpOk || httpOk,
                ftpRunning = ftpOk,
                httpRunning = httpOk,
                ftpPort = ftpServer?.boundPort ?: settings.ftpPort,
                httpPort = httpServer?.boundPort ?: settings.httpPort,
                rootPath = settings.rootPath,
                lastError = errorMsg
            )
        }

        if (!ftpOk && !httpOk) {
            stopServersAndService()
            return
        }

        val updatedText = buildNotificationText(
            ftpServer?.boundPort ?: settings.ftpPort,
            httpServer?.boundPort ?: settings.httpPort,
            httpOk
        )
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(updatedText))
    }

    private fun buildNotificationText(ftpPort: Int, httpPort: Int, httpEnabled: Boolean): String {
        val first = NetworkDiscovery.getActiveAddresses(ftpPort, httpPort, httpEnabled).firstOrNull()
        return if (first != null) {
            val extra = if (httpEnabled) " | HTTP :$httpPort" else ""
            "${first.type.labelAr}: ${first.ftpUrl}$extra"
        } else {
            "يستمع على كل الشبكات (FTP :$ftpPort${if (httpEnabled) " | HTTP :$httpPort" else ""})"
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AnyNetFTP::ServerLock").apply {
                setReferenceCounted(false)
                acquire(10 * 60 * 60 * 1000L) // up to 10 hours safety cap
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun stopServersOnly() {
        runCatching { ftpServer?.stop() }
        ftpServer = null
        runCatching { httpServer?.stop() }
        httpServer = null
    }

    private fun stopServersAndService() {
        stopServersOnly()
        releaseWakeLock()
        ServerStateHolder.update {
            it.copy(
                isRunning = false,
                ftpRunning = false,
                httpRunning = false,
                activeConnections = 0
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopServersOnly()
        releaseWakeLock()
        ServerStateHolder.update {
            it.copy(
                isRunning = false,
                ftpRunning = false,
                httpRunning = false,
                activeConnections = 0
            )
        }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AnyNetFTP Server",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "إشعار تشغيل سيرفر FTP والويب على الواي فاي والهوت سبوت وUSB"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FileTransferService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_network)
            .setContentTitle(getString(R.string.service_notif_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(R.drawable.ic_power, getString(R.string.service_notif_stop), stopPending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "anynetftp_service_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.anynetftp.app.START"
        const val ACTION_STOP = "com.anynetftp.app.STOP"

        const val EXTRA_ROOT_PATH = "root_path"
        const val EXTRA_FTP_PORT = "ftp_port"
        const val EXTRA_HTTP_PORT = "http_port"
        const val EXTRA_HTTP_ENABLED = "http_enabled"
        const val EXTRA_ANONYMOUS = "anonymous"
        const val EXTRA_USERNAME = "username"
        const val EXTRA_PASSWORD = "password"
        const val EXTRA_READ_ONLY = "read_only"

        fun start(context: Context, settings: ServerSettings) {
            val intent = Intent(context, FileTransferService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ROOT_PATH, settings.rootPath)
                putExtra(EXTRA_FTP_PORT, settings.ftpPort)
                putExtra(EXTRA_HTTP_PORT, settings.httpPort)
                putExtra(EXTRA_HTTP_ENABLED, settings.httpEnabled)
                putExtra(EXTRA_ANONYMOUS, settings.anonymousAllowed)
                putExtra(EXTRA_USERNAME, settings.username)
                putExtra(EXTRA_PASSWORD, settings.password)
                putExtra(EXTRA_READ_ONLY, settings.readOnly)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FileTransferService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }
}
