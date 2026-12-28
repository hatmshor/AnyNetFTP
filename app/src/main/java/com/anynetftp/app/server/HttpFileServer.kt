package com.anynetftp.app.server

import com.anynetftp.app.model.ServerSettings
import com.anynetftp.app.util.PathSafety
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class HttpFileServer(
    private val settings: ServerSettings,
    private val onLog: (String) -> Unit = {}
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: settings.httpPort

    val isRunning: Boolean
        get() = running.get()

    @Throws(Exception::class)
    fun start() {
        if (!running.compareAndSet(false, true)) return

        val rootDir = File(settings.rootPath)
        if (!rootDir.exists()) rootDir.mkdirs()

        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), settings.httpPort), 50)
        } catch (e: Exception) {
            running.set(false)
            runCatching { socket.close() }
            throw e
        }

        serverSocket = socket
        executor = Executors.newCachedThreadPool()
        onLog("HTTP Web UI listening on 0.0.0.0:${socket.localPort}")

        acceptThread = Thread({
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    if (running.get()) continue else break
                }
                executor?.execute { handleClient(client, rootDir) }
            }
        }, "AnyNetHTTP-Accept").apply {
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
        onLog("HTTP Web UI stopped")
    }

    private fun handleClient(socket: Socket, rootDir: File) {
        try {
            socket.soTimeout = 60_000
            val input = BufferedInputStream(socket.getInputStream(), 65536)
            val output = BufferedOutputStream(socket.getOutputStream(), 65536)

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                sendJson(output, 400, "Bad Request", """{"error":"bad request"}""")
                return
            }

            val method = parts[0].uppercase(Locale.ROOT)
            val rawTarget = parts[1]
            val headers = mutableMapOf<String, String>()

            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] = line.substring(colon + 1).trim()
                }
            }

            if (!settings.anonymousAllowed && !isAuthorized(headers["authorization"])) {
                val body = "Authentication required".toByteArray(StandardCharsets.UTF_8)
                writeResponseHeader(
                    output, 401, "Unauthorized",
                    "text/plain; charset=utf-8", body.size.toLong(),
                    mapOf("WWW-Authenticate" to """Basic realm="AnyNetFTP"""")
                )
                output.write(body)
                output.flush()
                return
            }

            val qIdx = rawTarget.indexOf('?')
            val path = if (qIdx == -1) rawTarget else rawTarget.substring(0, qIdx)
            val query = if (qIdx == -1) emptyMap() else parseQuery(rawTarget.substring(qIdx + 1))

            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    val bytes = WebUiHtml.PAGE.toByteArray(StandardCharsets.UTF_8)
                    writeResponseHeader(output, 200, "OK", "text/html; charset=utf-8", bytes.size.toLong())
                    output.write(bytes)
                    output.flush()
                }
                method == "GET" && path == "/api/list" -> handleList(output, rootDir, query["path"] ?: "/")
                method == "GET" && (path == "/download" || path == "/preview") -> {
                    handleFileDownload(
                        output = output,
                        rootDir = rootDir,
                        virtualPath = query["path"] ?: "",
                        asAttachment = path == "/download",
                        rangeHeader = headers["range"]
                    )
                }
                method == "POST" && path == "/api/upload" -> {
                    handleUpload(input, output, rootDir, query["path"] ?: "/", headers)
                }
                method == "POST" && path == "/api/mkdir" -> {
                    handleMkdir(output, rootDir, query["path"] ?: "/", query["name"] ?: "")
                }
                method == "POST" && path == "/api/rename" -> {
                    handleRename(output, rootDir, query["path"] ?: "", query["name"] ?: "")
                }
                method == "DELETE" && path == "/api/delete" -> {
                    handleDelete(output, rootDir, query["path"] ?: "")
                }
                else -> sendJson(output, 404, "Not Found", """{"error":"not found"}""")
            }
        } catch (_: Exception) {
            // Client disconnected
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun isAuthorized(authHeader: String?): Boolean {
        if (authHeader == null || !authHeader.startsWith("Basic ", ignoreCase = true)) return false
        return try {
            val encoded = authHeader.substring(6).trim()
            val decoded = String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8)
            val sep = decoded.indexOf(':')
            if (sep == -1) return false
            val user = decoded.substring(0, sep)
            val pass = decoded.substring(sep + 1)
            user == settings.username && pass == settings.password
        } catch (_: Exception) {
            false
        }
    }

    private fun handleList(output: OutputStream, rootDir: File, virtualPath: String) {
        val dir = PathSafety.resolveSafe(rootDir, "/", virtualPath)
        if (dir == null || !dir.exists() || !dir.isDirectory) {
            sendJson(output, 404, "Not Found", """{"error":"directory not found"}""")
            return
        }

        val currentVirtual = PathSafety.toVirtualPath(rootDir, dir)
        val items = dir.listFiles()
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }))
            .orEmpty()

        val sb = StringBuilder()
        sb.append("{\"path\":\"").append(jsonEscape(currentVirtual))
        sb.append("\",\"readOnly\":").append(settings.readOnly)
        sb.append(",\"items\":[")
        items.forEachIndexed { idx, file ->
            if (idx > 0) sb.append(',')
            sb.append("{\"name\":\"").append(jsonEscape(file.name))
            sb.append("\",\"isDir\":").append(file.isDirectory)
            sb.append(",\"size\":").append(if (file.isDirectory) 0L else file.length())
            sb.append(",\"modified\":").append(file.lastModified())
            sb.append('}')
        }
        sb.append("]}")
        sendJson(output, 200, "OK", sb.toString())
    }

    private fun handleFileDownload(
        output: OutputStream,
        rootDir: File,
        virtualPath: String,
        asAttachment: Boolean,
        rangeHeader: String?
    ) {
        val file = PathSafety.resolveSafe(rootDir, "/", virtualPath)
        if (file == null || !file.exists() || file.isDirectory) {
            sendJson(output, 404, "Not Found", """{"error":"file not found"}""")
            return
        }

        val length = file.length()
        val mime = guessMimeType(file.name)
        val encodedName = java.net.URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
        val disposition = if (asAttachment) {
            "attachment; filename*=UTF-8''$encodedName"
        } else {
            "inline; filename*=UTF-8''$encodedName"
        }

        val extraHeaders = mutableMapOf(
            "Content-Disposition" to disposition,
            "Accept-Ranges" to "bytes"
        )

        var start = 0L
        var end = length - 1
        var partial = false

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash != -1) {
                val sPart = spec.substring(0, dash).trim()
                val ePart = spec.substring(dash + 1).trim()
                if (sPart.isNotEmpty()) {
                    start = sPart.toLongOrNull() ?: 0L
                    end = if (ePart.isNotEmpty()) (ePart.toLongOrNull() ?: (length - 1)) else (length - 1)
                } else if (ePart.isNotEmpty()) {
                    val suffix = ePart.toLongOrNull() ?: 0L
                    start = (length - suffix).coerceAtLeast(0L)
                }
                if (start in 0 until length && end >= start) {
                    end = end.coerceAtMost(length - 1)
                    partial = true
                    extraHeaders["Content-Range"] = "bytes $start-$end/$length"
                }
            }
        }

        val contentLength = if (length == 0L) 0L else (end - start + 1)
        if (partial) {
            writeResponseHeader(output, 206, "Partial Content", mime, contentLength, extraHeaders)
        } else {
            writeResponseHeader(output, 200, "OK", mime, length, extraHeaders)
        }

        if (contentLength > 0L) {
            val buffer = ByteArray(65536)
            var remaining = contentLength
            if (partial && start > 0L) {
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(start)
                    while (remaining > 0L) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = raf.read(buffer, 0, toRead)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            } else {
                FileInputStream(file).use { fis ->
                    while (remaining > 0L) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = fis.read(buffer, 0, toRead)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            }
        }
        output.flush()
    }

    private fun handleUpload(
        input: InputStream,
        output: OutputStream,
        rootDir: File,
        virtualDir: String,
        headers: Map<String, String>
    ) {
        if (settings.readOnly) {
            sendJson(output, 403, "Forbidden", """{"error":"read-only mode"}""")
            return
        }

        val targetDir = PathSafety.resolveSafe(rootDir, "/", virtualDir)
        if (targetDir == null || !targetDir.exists() || !targetDir.isDirectory) {
            sendJson(output, 404, "Not Found", """{"error":"target folder not found"}""")
            return
        }

        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
        if (contentLength < 0L) {
            sendJson(output, 411, "Length Required", """{"error":"content-length required"}""")
            return
        }

        val rawHeaderName = headers["x-filename"]
        if (rawHeaderName != null) {
            val decoded = runCatching { URLDecoder.decode(rawHeaderName, "UTF-8") }.getOrDefault(rawHeaderName)
            val fileName = PathSafety.sanitizeFileName(decoded)
            val dest = File(targetDir, fileName)
            if (PathSafety.resolveSafe(rootDir, "/", PathSafety.toVirtualPath(rootDir, dest)) == null) {
                sendJson(output, 403, "Forbidden", """{"error":"invalid path"}""")
                return
            }

            BufferedOutputStream(FileOutputStream(dest), 65536).use { fos ->
                copyExactBytes(input, fos, contentLength)
                fos.flush()
            }
            onLog("Web upload: $fileName ($contentLength B)")
            sendJson(output, 200, "OK", """{"ok":true,"name":"${jsonEscape(fileName)}"}""")
            return
        }

        // Fallback: multipart/form-data (useful for curl -F or generic HTML forms)
        val contentType = headers["content-type"].orEmpty()
        val boundaryMatch = Regex("boundary=([^;]+)", RegexOption.IGNORE_CASE).find(contentType)
        if (boundaryMatch == null) {
            sendJson(output, 400, "Bad Request", """{"error":"missing X-Filename or multipart boundary"}""")
            return
        }

        val boundary = boundaryMatch.groupValues[1].trim().trim('"')
        val bodyBytes = readExactBytes(input, contentLength)
        val saved = saveMultipartFiles(bodyBytes, boundary, targetDir)
        if (saved.isEmpty()) {
            sendJson(output, 400, "Bad Request", """{"error":"no file found in multipart body"}""")
        } else {
            onLog("Web upload: ${saved.joinToString(", ")}")
            sendJson(output, 200, "OK", """{"ok":true,"count":${saved.size}}""")
        }
    }

    private fun saveMultipartFiles(body: ByteArray, boundary: String, targetDir: File): List<String> {
        val boundaryBytes = "--$boundary".toByteArray(StandardCharsets.ISO_8859_1)
        val headerSep = "\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1)
        val savedNames = mutableListOf<String>()

        var pos = indexOfBytes(body, boundaryBytes, 0)
        while (pos != -1) {
            val partStart = pos + boundaryBytes.size
            if (partStart + 1 < body.size && body[partStart] == '-'.code.toByte() && body[partStart + 1] == '-'.code.toByte()) {
                break
            }
            val contentStartMarker = if (partStart + 1 < body.size && body[partStart] == '\r'.code.toByte() && body[partStart + 1] == '\n'.code.toByte()) {
                partStart + 2
            } else partStart

            val nextPos = indexOfBytes(body, boundaryBytes, contentStartMarker)
            if (nextPos == -1) break

            val headerEnd = indexOfBytes(body, headerSep, contentStartMarker)
            if (headerEnd != -1 && headerEnd < nextPos) {
                val partHeaders = String(body, contentStartMarker, headerEnd - contentStartMarker, StandardCharsets.UTF_8)
                val fnMatch = Regex("filename=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(partHeaders)
                if (fnMatch != null) {
                    val fileName = PathSafety.sanitizeFileName(fnMatch.groupValues[1])
                    val dataStart = headerEnd + headerSep.size
                    var dataEnd = nextPos
                    if (dataEnd >= 2 && body[dataEnd - 2] == '\r'.code.toByte() && body[dataEnd - 1] == '\n'.code.toByte()) {
                        dataEnd -= 2
                    }
                    FileOutputStream(File(targetDir, fileName)).use { fos ->
                        fos.write(body, dataStart, (dataEnd - dataStart).coerceAtLeast(0))
                    }
                    savedNames.add(fileName)
                }
            }
            pos = nextPos
        }
        return savedNames
    }

    private fun handleMkdir(output: OutputStream, rootDir: File, virtualDir: String, rawName: String) {
        if (settings.readOnly) {
            sendJson(output, 403, "Forbidden", """{"error":"read-only mode"}""")
            return
        }
        val safeName = PathSafety.sanitizeFileName(rawName)
        val target = PathSafety.resolveSafe(rootDir, virtualDir, safeName)
        if (target == null || target.exists()) {
            sendJson(output, 400, "Bad Request", """{"error":"cannot create folder"}""")
            return
        }
        if (target.mkdirs()) {
            onLog("Web mkdir: $safeName")
            sendJson(output, 200, "OK", """{"ok":true}""")
        } else {
            sendJson(output, 500, "Internal Server Error", """{"error":"mkdir failed"}""")
        }
    }

    private fun handleRename(output: OutputStream, rootDir: File, virtualPath: String, rawNewName: String) {
        if (settings.readOnly) {
            sendJson(output, 403, "Forbidden", """{"error":"read-only mode"}""")
            return
        }
        val src = PathSafety.resolveSafe(rootDir, "/", virtualPath)
        if (src == null || !src.exists() || src.canonicalFile == rootDir.canonicalFile) {
            sendJson(output, 404, "Not Found", """{"error":"source not found"}""")
            return
        }
        val safeName = PathSafety.sanitizeFileName(rawNewName)
        val dest = File(src.parentFile, safeName)
        if (src.renameTo(dest)) {
            onLog("Web rename: ${src.name} -> $safeName")
            sendJson(output, 200, "OK", """{"ok":true}""")
        } else {
            sendJson(output, 500, "Internal Server Error", """{"error":"rename failed"}""")
        }
    }

    private fun handleDelete(output: OutputStream, rootDir: File, virtualPath: String) {
        if (settings.readOnly) {
            sendJson(output, 403, "Forbidden", """{"error":"read-only mode"}""")
            return
        }
        val target = PathSafety.resolveSafe(rootDir, "/", virtualPath)
        if (target == null || !target.exists() || target.canonicalFile == rootDir.canonicalFile) {
            sendJson(output, 404, "Not Found", """{"error":"not found"}""")
            return
        }
        val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
        if (deleted) {
            onLog("Web delete: ${target.name}")
            sendJson(output, 200, "OK", """{"ok":true}""")
        } else {
            sendJson(output, 500, "Internal Server Error", """{"error":"delete failed"}""")
        }
    }

    private fun writeResponseHeader(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        sb.append("Content-Type: ").append(contentType).append("\r\n")
        sb.append("Content-Length: ").append(contentLength).append("\r\n")
        sb.append("Connection: close\r\n")
        for ((k, v) in extraHeaders) {
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
    }

    private fun sendJson(output: OutputStream, code: Int, reason: String, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        writeResponseHeader(output, code, reason, "application/json; charset=utf-8", bytes.size.toLong())
        output.write(bytes)
        output.flush()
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

    private fun copyExactBytes(input: InputStream, output: OutputStream, length: Long) {
        val buffer = ByteArray(65536)
        var remaining = length
        while (remaining > 0L) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read == -1) break
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun readExactBytes(input: InputStream, length: Long): ByteArray {
        val max = length.coerceAtMost(50L * 1024 * 1024).toInt()
        val baos = ByteArrayOutputStream(max.coerceAtMost(65536))
        copyExactBytes(input, baos, length)
        return baos.toByteArray()
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, start: Int): Int {
        outer@ for (i in start..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = if (eq == -1) pair else pair.substring(0, eq)
            val value = if (eq == -1) "" else pair.substring(eq + 1)
            val decodedKey = runCatching { URLDecoder.decode(key, "UTF-8") }.getOrDefault(key)
            val decodedVal = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
            map[decodedKey] = decodedVal
        }
        return map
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

    private fun guessMimeType(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "html", "htm" -> "text/html; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js" -> "application/javascript; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "txt", "log", "md", "csv", "xml", "kt", "java", "py" -> "text/plain; charset=utf-8"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "bmp" -> "image/bmp"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "m4a" -> "audio/mp4"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }
}
