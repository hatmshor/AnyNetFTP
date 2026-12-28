package com.anynetftp.app

import com.anynetftp.app.model.ServerSettings
import com.anynetftp.app.server.FtpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.nio.charset.StandardCharsets

class FtpServerIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class SimpleFtpClient(host: String, port: Int) : AutoCloseable {
        val socket = Socket(host, port).apply { soTimeout = 10_000 }
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))

        fun readReply(): String {
            val first = reader.readLine() ?: error("EOF waiting for reply")
            if (first.length >= 4 && first[3] == '-') {
                val code = first.substring(0, 3)
                val sb = StringBuilder(first)
                while (true) {
                    val line = reader.readLine() ?: break
                    sb.append('\n').append(line)
                    if (line.startsWith("$code ")) break
                }
                return sb.toString()
            }
            return first
        }

        fun cmd(command: String): String {
            writer.write("$command\r\n")
            writer.flush()
            return readReply()
        }

        fun openPasv(): Socket {
            val reply = cmd("PASV")
            assertTrue("Expected 227 PASV reply, got: $reply", reply.startsWith("227"))
            val match = Regex("\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\)").find(reply)
                ?: error("Malformed PASV reply: $reply")
            val (h1, h2, h3, h4, p1, p2) = match.destructured
            val ip = "$h1.$h2.$h3.$h4"
            val port = p1.toInt() * 256 + p2.toInt()
            return Socket(ip, port).apply { soTimeout = 10_000 }
        }

        override fun close() {
            runCatching { cmd("QUIT") }
            runCatching { socket.close() }
        }
    }

    @Test
    fun fullAnonymousFtpWorkflowWithArabicFilename() {
        val root = tempFolder.newFolder("ftp_root")
        val server = FtpServer(ServerSettings(rootPath = root.absolutePath, ftpPort = 0, anonymousAllowed = true))
        server.start()
        try {
            SimpleFtpClient("127.0.0.1", server.boundPort).use { ftp ->
                assertTrue(ftp.readReply().startsWith("220"))
                assertTrue(ftp.cmd("USER anonymous").startsWith("230"))
                assertTrue(ftp.cmd("OPTS UTF8 ON").startsWith("200"))
                assertTrue(ftp.cmd("TYPE I").startsWith("200"))
                assertTrue(ftp.cmd("FEAT").contains("MLSD"))

                assertTrue(ftp.cmd("MKD مجلد اختبار").startsWith("257"))
                assertTrue(ftp.cmd("CWD مجلد اختبار").startsWith("250"))
                assertTrue(ftp.cmd("PWD").contains("/مجلد اختبار"))

                val payload = ByteArray(100_000) { (it * 31).toByte() }
                val fileName = "تقرير مهم.bin"

                ftp.openPasv().use { data ->
                    assertTrue(ftp.cmd("STOR $fileName").startsWith("150"))
                    data.getOutputStream().write(payload)
                    data.getOutputStream().flush()
                }
                assertTrue(ftp.readReply().startsWith("226"))

                val sizeReply = ftp.cmd("SIZE $fileName")
                assertEquals("213 ${payload.size}", sizeReply)

                // LIST with flags
                val listOutput = ftp.openPasv().use { data ->
                    assertTrue(ftp.cmd("LIST -la").startsWith("150"))
                    data.getInputStream().readBytes().toString(StandardCharsets.UTF_8)
                }
                assertTrue(ftp.readReply().startsWith("226"))
                assertTrue("LIST should contain Arabic filename: $listOutput", listOutput.contains(fileName))

                // MLSD
                val mlsdOutput = ftp.openPasv().use { data ->
                    assertTrue(ftp.cmd("MLSD").startsWith("150"))
                    data.getInputStream().readBytes().toString(StandardCharsets.UTF_8)
                }
                assertTrue(ftp.readReply().startsWith("226"))
                assertTrue(mlsdOutput.contains("type=file;size=${payload.size};"))

                // RETR and verify binary integrity
                val downloaded = ftp.openPasv().use { data ->
                    assertTrue(ftp.cmd("RETR $fileName").startsWith("150"))
                    data.getInputStream().readBytes()
                }
                assertTrue(ftp.readReply().startsWith("226"))
                assertArrayEquals(payload, downloaded)

                // EPSV
                val epsvReply = ftp.cmd("EPSV")
                assertTrue("Expected 229 EPSV reply, got: $epsvReply", epsvReply.startsWith("229"))

                // Rename & Delete
                assertTrue(ftp.cmd("RNFR $fileName").startsWith("350"))
                assertTrue(ftp.cmd("RNTO renamed.bin").startsWith("250"))
                assertTrue(ftp.cmd("DELE renamed.bin").startsWith("250"))
                assertTrue(ftp.cmd("CDUP").startsWith("250"))
                assertTrue(ftp.cmd("RMD مجلد اختبار").startsWith("250"))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun enforcesAuthenticationAndReadOnlyMode() {
        val root = tempFolder.newFolder("ftp_auth")
        val server = FtpServer(
            ServerSettings(
                rootPath = root.absolutePath,
                ftpPort = 0,
                anonymousAllowed = false,
                username = "ali",
                password = "secret",
                readOnly = true
            )
        )
        server.start()
        try {
            SimpleFtpClient("127.0.0.1", server.boundPort).use { ftp ->
                assertTrue(ftp.readReply().startsWith("220"))
                assertTrue(ftp.cmd("PWD").startsWith("530"))
                assertTrue(ftp.cmd("USER ali").startsWith("331"))
                assertTrue(ftp.cmd("PASS wrong").startsWith("530"))
                assertTrue(ftp.cmd("USER ali").startsWith("331"))
                assertTrue(ftp.cmd("PASS secret").startsWith("230"))
                assertTrue(ftp.cmd("MKD blocked").startsWith("550"))
                assertTrue(ftp.cmd("STOR blocked.txt").startsWith("550"))
            }
        } finally {
            server.stop()
        }
    }
}
