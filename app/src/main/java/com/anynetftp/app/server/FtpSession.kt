package com.anynetftp.app.server

import com.anynetftp.app.model.ServerSettings
import com.anynetftp.app.util.PathSafety
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

class FtpSession(
    private val controlSocket: Socket,
    private val rootDir: File,
    private val settings: ServerSettings,
    private val onLog: (String) -> Unit,
    private val onClosed: (FtpSession) -> Unit
) : Runnable {

    private val closed = AtomicBoolean(false)
    private lateinit var reader: BufferedReader
    private lateinit var writer: BufferedWriter

    private var pendingUser: String? = null
    private var authenticated = false
    private var currentVirtualDir = "/"
    private var binaryMode = true
    private var restartOffset = 0L
    private var renameFromFile: File? = null

    private var passiveServerSocket: ServerSocket? = null
    private var activeDataAddress: InetSocketAddress? = null
    private var activeDataSocket: Socket? = null

    private val listRecentDate = SimpleDateFormat("MMM dd HH:mm", Locale.US)
    private val listOldDate = SimpleDateFormat("MMM dd  yyyy", Locale.US)
    private val mdtmFormat = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private val remoteIp: String
        get() = controlSocket.inetAddress?.hostAddress ?: "unknown"

    override fun run() {
        try {
            controlSocket.tcpNoDelay = true
            controlSocket.soTimeout = 5 * 60 * 1000
            reader = BufferedReader(InputStreamReader(controlSocket.getInputStream(), StandardCharsets.UTF_8))
            writer = BufferedWriter(OutputStreamWriter(controlSocket.getOutputStream(), StandardCharsets.UTF_8))

            onLog("FTP connected: $remoteIp")
            sendLine("220 AnyNetFTP Ready (Wi-Fi / Hotspot / USB)")

            while (!closed.get()) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                handleCommand(line)
            }
        } catch (_: Exception) {
            // Client disconnected or socket closed
        } finally {
            forceClose()
        }
    }

    fun forceClose() {
        if (!closed.compareAndSet(false, true)) return
        closeDataSockets()
        runCatching { controlSocket.close() }
        onLog("FTP disconnected: $remoteIp")
        onClosed(this)
    }

    private fun sendLine(response: String) {
        synchronized(writer) {
            writer.write(response)
            writer.write("\r\n")
            writer.flush()
        }
    }

    private fun handleCommand(rawLine: String) {
        val spaceIndex = rawLine.indexOf(' ')
        val cmd = if (spaceIndex == -1) rawLine.uppercase(Locale.ROOT) else rawLine.substring(0, spaceIndex).uppercase(Locale.ROOT)
        val arg = if (spaceIndex == -1) "" else rawLine.substring(spaceIndex + 1)

        when (cmd) {
            "USER" -> handleUser(arg)
            "PASS" -> handlePass(arg)
            "SYST" -> sendLine("215 UNIX Type: L8")
            "FEAT" -> handleFeat()
            "OPTS" -> handleOpts(arg)
            "NOOP" -> sendLine("200 OK")
            "QUIT" -> {
                sendLine("221 Goodbye")
                closed.set(true)
            }
            "TYPE" -> handleType(arg)
            "MODE" -> {
                if (arg.equals("S", ignoreCase = true)) sendLine("200 Mode set to S")
                else sendLine("504 Mode not implemented")
            }
            "STRU" -> {
                if (arg.equals("F", ignoreCase = true)) sendLine("200 Structure set to F")
                else sendLine("504 Structure not implemented")
            }
            "AUTH" -> sendLine("502 Explicit TLS not enabled on local LAN")
            else -> {
                if (!authenticated) {
                    sendLine("530 Please login with USER and PASS")
                    return
                }
                when (cmd) {
                    "PWD", "XPWD" -> sendLine("257 \"${escapeQuotes(currentVirtualDir)}\" is current directory")
                    "CWD", "XCWD" -> handleCwd(arg)
                    "CDUP", "XCUP" -> handleCwd("..")
                    "PASV" -> handlePasv()
                    "EPSV" -> handleEpsv(arg)
                    "PORT" -> handlePort(arg)
                    "LIST" -> handleList(arg, namesOnly = false)
                    "NLST" -> handleList(arg, namesOnly = true)
                    "MLSD" -> handleMlsd(arg)
                    "MLST" -> handleMlst(arg)
                    "SIZE" -> handleSize(arg)
                    "MDTM" -> handleMdtm(arg)
                    "REST" -> handleRest(arg)
                    "RETR" -> handleRetr(arg)
                    "STOR" -> handleStor(arg, append = false)
                    "APPE" -> handleStor(arg, append = true)
                    "DELE" -> handleDele(arg)
                    "MKD", "XMKD" -> handleMkd(arg)
                    "RMD", "XRMD" -> handleRmd(arg)
                    "RNFR" -> handleRnfr(arg)
                    "RNTO" -> handleRnto(arg)
                    "ABOR" -> {
                        closeDataSockets()
                        sendLine("226 Abort successful")
                    }
                    "SITE" -> sendLine("202 Command not necessary")
                    else -> sendLine("502 Command '$cmd' not implemented")
                }
            }
        }
    }

    private fun handleUser(user: String) {
        pendingUser = user.trim()
        if (settings.anonymousAllowed && (pendingUser.equals("anonymous", true) || pendingUser.isNullOrEmpty())) {
            authenticated = true
            sendLine("230 Anonymous login ok")
        } else if (settings.anonymousAllowed) {
            // Allow any username immediately when anonymous access is enabled, still accept PASS gracefully
            sendLine("331 Password accepted (anonymous mode enabled)")
        } else {
            sendLine("331 Password required for ${pendingUser.orEmpty()}")
        }
    }

    private fun handlePass(pass: String) {
        if (settings.anonymousAllowed) {
            authenticated = true
            sendLine("230 Login successful")
            return
        }
        if (pendingUser == settings.username && pass == settings.password) {
            authenticated = true
            sendLine("230 Login successful")
        } else {
            authenticated = false
            sendLine("530 Invalid username or password")
        }
    }

    private fun handleFeat() {
        sendLine("211-Features:")
        sendLine(" UTF8")
        sendLine(" SIZE")
        sendLine(" MDTM")
        sendLine(" PASV")
        sendLine(" EPSV")
        sendLine(" REST STREAM")
        sendLine(" MLST type*;size*;modify*;perm*;")
        sendLine(" MLSD")
        sendLine("211 End")
    }

    private fun handleOpts(arg: String) {
        val parts = arg.trim().split(Regex("\\s+"))
        if (parts.isNotEmpty() && parts[0].equals("UTF8", ignoreCase = true)) {
            sendLine("200 UTF8 set to on")
        } else {
            sendLine("200 OK")
        }
    }

    private fun handleType(arg: String) {
        val upper = arg.trim().uppercase(Locale.ROOT)
        when {
            upper.startsWith("I") -> {
                binaryMode = true
                sendLine("200 Type set to I (Binary)")
            }
            upper.startsWith("A") -> {
                binaryMode = false
                sendLine("200 Type set to A (ASCII)")
            }
            else -> sendLine("504 Type not supported")
        }
    }

    private fun handleCwd(arg: String) {
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists() || !target.isDirectory) {
            sendLine("550 Directory not found")
            return
        }
        currentVirtualDir = PathSafety.toVirtualPath(rootDir, target)
        sendLine("250 Directory changed to \"${escapeQuotes(currentVirtualDir)}\"")
    }

    private fun handlePasv() {
        closeDataSockets()
        try {
            // Bind passive data socket on the EXACT local interface address the client connected to.
            // This guarantees Hotspot, USB Tethering, and Wi-Fi each reply with their reachable IP.
            val localAddr = resolveReplyAddress()
            val pasvSocket = ServerSocket(0, 1, localAddr)
            pasvSocket.soTimeout = 30_000
            passiveServerSocket = pasvSocket

            val ipBytes = localAddr.address
            val port = pasvSocket.localPort
            val p1 = (port ushr 8) and 0xFF
            val p2 = port and 0xFF
            val h1 = ipBytes[0].toInt() and 0xFF
            val h2 = ipBytes[1].toInt() and 0xFF
            val h3 = ipBytes[2].toInt() and 0xFF
            val h4 = ipBytes[3].toInt() and 0xFF

            sendLine("227 Entering Passive Mode ($h1,$h2,$h3,$h4,$p1,$p2)")
        } catch (e: Exception) {
            sendLine("425 Can't open passive connection: ${e.message}")
        }
    }

    private fun handleEpsv(arg: String) {
        if (arg.equals("ALL", ignoreCase = true)) {
            sendLine("200 EPSV ALL ok")
            return
        }
        closeDataSockets()
        try {
            val localAddr = resolveReplyAddress()
            val pasvSocket = ServerSocket(0, 1, localAddr)
            pasvSocket.soTimeout = 30_000
            passiveServerSocket = pasvSocket
            sendLine("229 Entering Extended Passive Mode (|||${pasvSocket.localPort}|)")
        } catch (e: Exception) {
            sendLine("425 Can't open extended passive connection: ${e.message}")
        }
    }

    private fun handlePort(arg: String) {
        closeDataSockets()
        val parts = arg.trim().split(',')
        if (parts.size != 6) {
            sendLine("501 Syntax error in PORT command")
            return
        }
        try {
            val nums = parts.map { it.trim().toInt() }
            if (nums.any { it < 0 || it > 255 }) {
                sendLine("501 Invalid PORT numbers")
                return
            }
            val ip = "${nums[0]}.${nums[1]}.${nums[2]}.${nums[3]}"
            val port = (nums[4] shl 8) + nums[5]
            activeDataAddress = InetSocketAddress(InetAddress.getByName(ip), port)
            sendLine("200 PORT command successful")
        } catch (_: Exception) {
            sendLine("501 Invalid PORT argument")
        }
    }

    private fun resolveReplyAddress(): InetAddress {
        val local = controlSocket.localAddress
        if (local is Inet4Address && !local.isAnyLocalAddress) {
            return local
        }
        return InetAddress.getByName("127.0.0.1")
    }

    private fun openDataSocket(): Socket? {
        return try {
            val pasv = passiveServerSocket
            if (pasv != null) {
                val accepted = pasv.accept()
                accepted.soTimeout = 60_000
                activeDataSocket = accepted
                accepted
            } else {
                val target = activeDataAddress ?: return null
                val socket = Socket()
                socket.connect(target, 15_000)
                socket.soTimeout = 60_000
                activeDataSocket = socket
                socket
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun closeDataSockets() {
        runCatching { activeDataSocket?.close() }
        activeDataSocket = null
        runCatching { passiveServerSocket?.close() }
        passiveServerSocket = null
        activeDataAddress = null
    }

    private fun stripListFlags(arg: String): String {
        val trimmed = arg.trim()
        if (trimmed.isEmpty()) return ""
        val tokens = trimmed.split(Regex("\\s+"))
        val remaining = tokens.dropWhile { it.startsWith("-") }
        return remaining.joinToString(" ")
    }

    private fun handleList(arg: String, namesOnly: Boolean) {
        val cleanArg = stripListFlags(arg)
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, cleanArg)
        if (target == null || !target.exists()) {
            sendLine("550 File or directory not found")
            return
        }

        sendLine("150 Opening data connection for directory listing")
        val dataSocket = openDataSocket()
        if (dataSocket == null) {
            sendLine("425 Can't open data connection")
            return
        }

        try {
            val out = BufferedWriter(OutputStreamWriter(dataSocket.getOutputStream(), StandardCharsets.UTF_8))
            val files = if (target.isDirectory) {
                target.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) })).orEmpty()
            } else {
                listOf(target)
            }
            val now = System.currentTimeMillis()
            val sixMonthsMillis = 180L * 24 * 60 * 60 * 1000

            for (file in files) {
                if (namesOnly) {
                    out.write(file.name)
                } else {
                    out.write(formatUnixListEntry(file, now, sixMonthsMillis))
                }
                out.write("\r\n")
            }
            out.flush()
            sendLine("226 Directory send OK")
        } catch (e: Exception) {
            sendLine("426 Connection closed; transfer aborted: ${e.message}")
        } finally {
            closeDataSockets()
        }
    }

    private fun handleMlsd(arg: String) {
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists() || !target.isDirectory) {
            sendLine("550 Directory not found")
            return
        }

        sendLine("150 Opening data connection for MLSD")
        val dataSocket = openDataSocket()
        if (dataSocket == null) {
            sendLine("425 Can't open data connection")
            return
        }

        try {
            val out = BufferedWriter(OutputStreamWriter(dataSocket.getOutputStream(), StandardCharsets.UTF_8))
            val files = target.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) })).orEmpty()
            for (file in files) {
                out.write(formatMlsFact(file))
                out.write("\r\n")
            }
            out.flush()
            sendLine("226 MLSD completed")
        } catch (e: Exception) {
            sendLine("426 Connection closed; transfer aborted: ${e.message}")
        } finally {
            closeDataSockets()
        }
    }

    private fun handleMlst(arg: String) {
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists()) {
            sendLine("550 File or directory not found")
            return
        }
        sendLine("250-Listing")
        sendLine(" ${formatMlsFact(target)}")
        sendLine("250 End")
    }

    private fun formatMlsFact(file: File): String {
        val isDir = file.isDirectory
        val type = if (isDir) "dir" else "file"
        val perm = when {
            isDir && settings.readOnly -> "el"
            isDir -> "elcmpdf"
            settings.readOnly -> "r"
            else -> "radfw"
        }
        val sizePart = if (isDir) "" else "size=${file.length()};"
        val modified = synchronized(mdtmFormat) { mdtmFormat.format(Date(file.lastModified())) }
        return "type=$type;${sizePart}modify=$modified;perm=$perm; ${file.name}"
    }

    private fun formatUnixListEntry(file: File, now: Long, sixMonthsMillis: Long): String {
        val isDir = file.isDirectory
        val perms = if (isDir) "drwxr-xr-x" else "-rw-r--r--"
        val links = if (isDir) 2 else 1
        val size = if (isDir) 4096L else file.length()
        val lastMod = file.lastModified()
        val dateStr = if (now - lastMod > sixMonthsMillis) {
            synchronized(listOldDate) { listOldDate.format(Date(lastMod)) }
        } else {
            synchronized(listRecentDate) { listRecentDate.format(Date(lastMod)) }
        }
        return String.format(Locale.US, "%s %3d owner group %10d %s %s", perms, links, size, dateStr, file.name)
    }

    private fun handleSize(arg: String) {
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists() || target.isDirectory) {
            sendLine("550 File not found")
            return
        }
        sendLine("213 ${target.length()}")
    }

    private fun handleMdtm(arg: String) {
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists()) {
            sendLine("550 File not found")
            return
        }
        val formatted = synchronized(mdtmFormat) { mdtmFormat.format(Date(target.lastModified())) }
        sendLine("213 $formatted")
    }

    private fun handleRest(arg: String) {
        val offset = arg.trim().toLongOrNull()
        if (offset == null || offset < 0) {
            sendLine("501 Invalid restart offset")
            return
        }
        restartOffset = offset
        sendLine("350 Restarting at $offset")
    }

    private fun handleRetr(arg: String) {
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists() || target.isDirectory) {
            restartOffset = 0L
            sendLine("550 File not found")
            return
        }

        val startOffset = restartOffset
        restartOffset = 0L

        sendLine("150 Opening data connection for ${target.name} (${target.length()} bytes)")
        val dataSocket = openDataSocket()
        if (dataSocket == null) {
            sendLine("425 Can't open data connection")
            return
        }

        try {
            val out = BufferedOutputStream(dataSocket.getOutputStream(), 65536)
            val buffer = ByteArray(65536)
            var totalSent = 0L

            if (startOffset > 0L) {
                RandomAccessFile(target, "r").use { raf ->
                    raf.seek(startOffset)
                    while (true) {
                        val read = raf.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        totalSent += read
                    }
                }
            } else {
                BufferedInputStream(FileInputStream(target), 65536).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        totalSent += read
                    }
                }
            }
            out.flush()
            onLog("Sent: ${target.name} ($totalSent B) -> $remoteIp")
            sendLine("226 Transfer complete")
        } catch (e: Exception) {
            sendLine("426 Transfer aborted: ${e.message}")
        } finally {
            closeDataSockets()
        }
    }

    private fun handleStor(arg: String, append: Boolean) {
        if (settings.readOnly) {
            restartOffset = 0L
            sendLine("550 Server is in read-only mode")
            return
        }

        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || target.isDirectory) {
            restartOffset = 0L
            sendLine("550 Invalid file path")
            return
        }

        target.parentFile?.mkdirs()
        val startOffset = restartOffset
        restartOffset = 0L

        sendLine("150 Ready to receive ${target.name}")
        val dataSocket = openDataSocket()
        if (dataSocket == null) {
            sendLine("425 Can't open data connection")
            return
        }

        try {
            val input = BufferedInputStream(dataSocket.getInputStream(), 65536)
            val buffer = ByteArray(65536)
            var totalReceived = 0L

            if (startOffset > 0L && !append && target.exists()) {
                RandomAccessFile(target, "rw").use { raf ->
                    raf.seek(startOffset)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        raf.write(buffer, 0, read)
                        totalReceived += read
                    }
                }
            } else {
                BufferedOutputStream(FileOutputStream(target, append), 65536).use { out ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        totalReceived += read
                    }
                    out.flush()
                }
            }

            onLog("Received: ${target.name} ($totalReceived B) <- $remoteIp")
            sendLine("226 Transfer complete")
        } catch (e: Exception) {
            sendLine("426 Transfer aborted: ${e.message}")
        } finally {
            closeDataSockets()
        }
    }

    private fun handleDele(arg: String) {
        if (settings.readOnly) {
            sendLine("550 Server is in read-only mode")
            return
        }
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists() || target.isDirectory) {
            sendLine("550 File not found")
            return
        }
        if (target.delete()) {
            onLog("Deleted: ${target.name}")
            sendLine("250 File deleted")
        } else {
            sendLine("550 Could not delete file")
        }
    }

    private fun handleMkd(arg: String) {
        if (settings.readOnly) {
            sendLine("550 Server is in read-only mode")
            return
        }
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || target.exists()) {
            sendLine("550 Cannot create directory")
            return
        }
        if (target.mkdirs()) {
            val vPath = PathSafety.toVirtualPath(rootDir, target)
            onLog("Created folder: $vPath")
            sendLine("257 \"${escapeQuotes(vPath)}\" directory created")
        } else {
            sendLine("550 Failed to create directory")
        }
    }

    private fun handleRmd(arg: String) {
        if (settings.readOnly) {
            sendLine("550 Server is in read-only mode")
            return
        }
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists() || !target.isDirectory || target.canonicalFile == rootDir.canonicalFile) {
            sendLine("550 Cannot remove directory")
            return
        }
        if (target.delete()) {
            onLog("Removed folder: ${target.name}")
            sendLine("250 Directory removed")
        } else {
            sendLine("550 Directory not empty or cannot be removed")
        }
    }

    private fun handleRnfr(arg: String) {
        if (settings.readOnly) {
            sendLine("550 Server is in read-only mode")
            return
        }
        val target = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (target == null || !target.exists() || target.canonicalFile == rootDir.canonicalFile) {
            renameFromFile = null
            sendLine("550 File or directory not found")
            return
        }
        renameFromFile = target
        sendLine("350 Ready for destination name")
    }

    private fun handleRnto(arg: String) {
        if (settings.readOnly) {
            renameFromFile = null
            sendLine("550 Server is in read-only mode")
            return
        }
        val source = renameFromFile
        renameFromFile = null
        if (source == null || !source.exists()) {
            sendLine("503 Bad sequence of commands (RNFR required)")
            return
        }
        val dest = PathSafety.resolveSafe(rootDir, currentVirtualDir, arg)
        if (dest == null) {
            sendLine("550 Invalid destination path")
            return
        }
        dest.parentFile?.mkdirs()
        if (source.renameTo(dest)) {
            onLog("Renamed: ${source.name} -> ${dest.name}")
            sendLine("250 Rename successful")
        } else {
            sendLine("550 Rename failed")
        }
    }

    private fun escapeQuotes(value: String): String = value.replace("\"", "\"\"")
}
