package com.anynetftp.app.share

import android.content.Context
import android.net.Uri
import android.os.Build
import com.anynetftp.app.util.FormatUtils
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class PreparedShareFile(
    val index: Int,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val category: ShareCategory,
    val isSplitBundle: Boolean,
    val file: File?,
    val contentUri: Uri?
)

class QuickShareHttpServer(
    private val context: Context?,
    private val items: List<PreparedShareFile>,
    private val selfApkFile: File?,
    private val ftpPort: Int? = null,
    private val arabicUi: Boolean = true,
    private val deviceName: String = Build.MODEL ?: "Android",
    private val preferredPort: Int = 8090
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: preferredPort

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        try {
            socket.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), preferredPort), 50)
        } catch (_: Exception) {
            socket.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), 0), 50)
        }
        serverSocket = socket
        executor = Executors.newCachedThreadPool()

        acceptThread = Thread({
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    if (running.get()) continue else break
                }
                executor?.execute { handleClient(client) }
            }
        }, "AnyNetFTP-QuickShare").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        acceptThread = null
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 120_000
            val input = BufferedInputStream(socket.getInputStream(), 65536)
            val output = BufferedOutputStream(socket.getOutputStream(), 65536)

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val rawTarget = parts[1]
            var hostHeader = ""

            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                if (line.lowercase(Locale.ROOT).startsWith("host:")) {
                    hostHeader = line.substring(5).trim().substringBefore(':')
                }
            }

            val path = rawTarget.substringBefore('?')
            val host = hostHeader.ifBlank { socket.localAddress?.hostAddress ?: "127.0.0.1" }

            when {
                path == "/" || path == "/index.html" -> {
                    val bytes = buildHtmlPage(host).toByteArray(StandardCharsets.UTF_8)
                    writeHeader(output, 200, "OK", "text/html; charset=utf-8", bytes.size.toLong())
                    output.write(bytes)
                    output.flush()
                }
                path == "/api/session" -> {
                    val json = buildSessionJson(host).toByteArray(StandardCharsets.UTF_8)
                    writeHeader(output, 200, "OK", "application/json; charset=utf-8", json.size.toLong())
                    output.write(json)
                    output.flush()
                }
                path == "/app-apk" -> {
                    val apk = selfApkFile
                    if (apk == null || !apk.exists()) {
                        sendNotFound(output)
                    } else {
                        streamFile(output, apk, "AnyNetFTP.apk", "application/vnd.android.package-archive")
                    }
                }
                path.startsWith("/dl/") -> {
                    val idx = path.removePrefix("/dl/").toIntOrNull()
                    val item = idx?.let { items.getOrNull(it) }
                    if (item == null) {
                        sendNotFound(output)
                    } else {
                        streamPreparedItem(output, item)
                    }
                }
                else -> sendNotFound(output)
            }
        } catch (_: Exception) {
            // Client closed
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun buildSessionJson(host: String): String {
        val sb = StringBuilder()
        sb.append("{\"deviceName\":\"").append(jsonEscape(deviceName))
        sb.append("\",\"ftpUrl\":\"").append(if (ftpPort != null) jsonEscape("ftp://$host:$ftpPort") else "")
        sb.append("\",\"selfAppAvailable\":").append(selfApkFile?.exists() == true)
        sb.append(",\"items\":[")
        items.forEachIndexed { i, item ->
            if (i > 0) sb.append(',')
            sb.append("{\"index\":").append(item.index)
            sb.append(",\"displayName\":\"").append(jsonEscape(item.displayName))
            sb.append("\",\"fileName\":\"").append(jsonEscape(item.fileName))
            sb.append("\",\"size\":").append(item.sizeBytes)
            sb.append(",\"mimeType\":\"").append(jsonEscape(item.mimeType))
            sb.append("\",\"category\":\"").append(item.category.name)
            sb.append("\",\"isSplitBundle\":").append(item.isSplitBundle)
            sb.append(",\"downloadUrl\":\"/dl/").append(item.index).append("\"}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun jsonEscape(value: String): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun buildHtmlPage(host: String): String {
        val dir = if (arabicUi) "rtl" else "ltr"
        val lang = if (arabicUi) "ar" else "en"
        val title = if (arabicUi) "استلام الملفات - AnyNetFTP" else "Receive Files - AnyNetFTP"
        val sub = if (arabicUi) "مشاركة سريعة من: $deviceName" else "Quick Share from: $deviceName"
        val dlText = if (arabicUi) "تنزيل" else "Download"
        val appBtnText = if (arabicUi) "تحميل تطبيق AnyNetFTP (.apk)" else "Download AnyNetFTP App (.apk)"
        val ftpLabel = if (arabicUi) "رابط FTP الكامل (للنسخ في FileZilla أو مدير الملفات):" else "Full FTP link (for FileZilla or file manager):"

        val rows = StringBuilder()
        for (item in items) {
            val badge = if (item.isSplitBundle) {
                """<span class="badge">APKS</span>"""
            } else ""
            rows.append(
                """
                <div class="row">
                  <div class="info">
                    <div class="name">${escapeHtml(item.displayName)} $badge</div>
                    <div class="meta">${escapeHtml(item.fileName)} • ${FormatUtils.formatSize(item.sizeBytes)}</div>
                  </div>
                  <a class="btn" href="/dl/${item.index}">$dlText</a>
                </div>
                """.trimIndent()
            )
        }

        val ftpBlock = if (ftpPort != null) {
            val url = "ftp://$host:$ftpPort"
            """<div class="card ftp-box"><div class="meta">$ftpLabel</div><code>$url</code></div>"""
        } else ""

        val selfAppBlock = if (selfApkFile?.exists() == true) {
            """<div class="app-box"><a class="btn btn-app" href="/app-apk">$appBtnText</a></div>"""
        } else ""

        return """<!DOCTYPE html>
<html lang="$lang" dir="$dir">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>$title</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body { font-family: system-ui, -apple-system, sans-serif; background: #0f172a; color: #f1f5f9; padding: 16px; }
  .wrap { max-width: 720px; margin: 0 auto; }
  .header { background: #1e293b; border: 1px solid #334155; border-radius: 16px; padding: 18px; margin-bottom: 14px; }
  h1 { font-size: 20px; margin-bottom: 4px; color: #38bdf8; }
  .sub { font-size: 13px; color: #94a3b8; }
  .card { background: #1e293b; border: 1px solid #334155; border-radius: 16px; overflow: hidden; margin-bottom: 14px; }
  .row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 14px 16px; border-bottom: 1px solid #334155; }
  .row:last-child { border-bottom: none; }
  .info { min-width: 0; }
  .name { font-size: 14px; font-weight: 600; word-break: break-word; }
  .meta { font-size: 12px; color: #94a3b8; margin-top: 2px; word-break: break-word; }
  .badge { background: rgba(56,189,248,.18); color: #7dd3fc; font-size: 10px; padding: 2px 6px; border-radius: 6px; margin: 0 4px; }
  .btn { background: #0284c7; color: #fff; text-decoration: none; padding: 9px 16px; border-radius: 10px; font-size: 13px; font-weight: 700; white-space: nowrap; flex-shrink: 0; }
  .btn-app { display: block; text-align: center; background: #16a34a; padding: 13px; }
  .app-box { margin-bottom: 14px; }
  .ftp-box { padding: 14px 16px; }
  code { display: block; margin-top: 6px; background: #0f172a; padding: 10px; border-radius: 8px; direction: ltr; color: #38bdf8; font-size: 13px; user-select: all; }
</style>
</head>
<body>
<div class="wrap">
  <div class="header">
    <h1>$title</h1>
    <div class="sub">${escapeHtml(sub)}</div>
  </div>
  $selfAppBlock
  <div class="card">$rows</div>
  $ftpBlock
</div>
</body>
</html>"""
    }

    private fun streamPreparedItem(output: OutputStream, item: PreparedShareFile) {
        val f = item.file
        if (f != null && f.exists()) {
            streamFile(output, f, item.fileName, item.mimeType)
            return
        }
        val uri = item.contentUri
        val ctx = context
        if (uri != null && ctx != null) {
            val len = if (item.sizeBytes > 0) item.sizeBytes else FormatUtils.getUriSize(ctx, uri)
            val encoded = URLEncoder.encode(item.fileName, "UTF-8").replace("+", "%20")
            val headers = mutableMapOf("Content-Disposition" to "attachment; filename*=UTF-8''$encoded")
            if (len > 0) {
                writeHeader(output, 200, "OK", item.mimeType, len, headers)
            } else {
                writeHeaderNoLength(output, 200, "OK", item.mimeType, headers)
            }
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                input.copyTo(output, 65536)
            }
            output.flush()
            return
        }
        sendNotFound(output)
    }

    private fun streamFile(output: OutputStream, file: File, fileName: String, mimeType: String) {
        val encoded = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        val headers = mapOf("Content-Disposition" to "attachment; filename*=UTF-8''$encoded")
        writeHeader(output, 200, "OK", mimeType, file.length(), headers)
        FileInputStream(file).use { input ->
            input.copyTo(output, 65536)
        }
        output.flush()
    }

    private fun sendNotFound(output: OutputStream) {
        val msg = "Not found".toByteArray(StandardCharsets.UTF_8)
        writeHeader(output, 404, "Not Found", "text/plain; charset=utf-8", msg.size.toLong())
        output.write(msg)
        output.flush()
    }

    private fun writeHeader(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        extra: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        sb.append("Content-Type: ").append(contentType).append("\r\n")
        sb.append("Content-Length: ").append(contentLength).append("\r\n")
        sb.append("Connection: close\r\n")
        extra.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
    }

    private fun writeHeaderNoLength(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        extra: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        sb.append("Content-Type: ").append(contentType).append("\r\n")
        sb.append("Connection: close\r\n")
        extra.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
    }

    private fun readLineAscii(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            b = input.read()
        }
        return baos.toString(StandardCharsets.ISO_8859_1.name())
    }

    private fun escapeHtml(text: String): String {
        return text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
