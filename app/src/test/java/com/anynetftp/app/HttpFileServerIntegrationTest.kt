package com.anynetftp.app

import com.anynetftp.app.model.ServerSettings
import com.anynetftp.app.server.HttpFileServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

class HttpFileServerIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun webUiAndFileOperationsWorkEndToEnd() {
        val root = tempFolder.newFolder("http_root")
        val server = HttpFileServer(ServerSettings(rootPath = root.absolutePath, httpPort = 0, anonymousAllowed = true))
        server.start()
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            // Root serves Arabic HTML UI
            val uiConn = URL("$base/").openConnection() as HttpURLConnection
            assertEquals(200, uiConn.responseCode)
            val html = uiConn.inputStream.readBytes().toString(StandardCharsets.UTF_8)
            assertTrue(html.contains("dir=\"rtl\""))
            assertTrue(html.contains("AnyNetFTP"))

            // Create folder
            val folderName = "مجلد الويب"
            val encFolder = URLEncoder.encode(folderName, "UTF-8")
            val mkdirConn = (URL("$base/api/mkdir?path=/&name=$encFolder").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
            }
            assertEquals(200, mkdirConn.responseCode)

            // Upload file with Arabic name
            val fileName = "ملاحظة.txt"
            val encFile = URLEncoder.encode(fileName, "UTF-8")
            val content = "مرحباً من AnyNetFTP".toByteArray(StandardCharsets.UTF_8)
            val upConn = (URL("$base/api/upload?path=%2F$encFolder").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("X-Filename", encFile)
                setFixedLengthStreamingMode(content.size)
                outputStream.use { it.write(content) }
            }
            assertEquals(200, upConn.responseCode)

            // List folder
            val listConn = URL("$base/api/list?path=%2F$encFolder").openConnection() as HttpURLConnection
            assertEquals(200, listConn.responseCode)
            val listJson = listConn.inputStream.readBytes().toString(StandardCharsets.UTF_8)
            assertTrue(listJson.contains(fileName))

            // Download full
            val dlConn = URL("$base/download?path=%2F$encFolder%2F$encFile").openConnection() as HttpURLConnection
            assertEquals(200, dlConn.responseCode)
            val downloaded = dlConn.inputStream.readBytes()
            assertEquals(String(content, StandardCharsets.UTF_8), String(downloaded, StandardCharsets.UTF_8))

            // Range preview
            val rangeConn = (URL("$base/preview?path=%2F$encFolder%2F$encFile").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=0-3")
            }
            assertEquals(206, rangeConn.responseCode)
            assertEquals(4, rangeConn.inputStream.readBytes().size)

            // Rename
            val renameConn = (URL("$base/api/rename?path=%2F$encFolder%2F$encFile&name=new.txt").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
            }
            assertEquals(200, renameConn.responseCode)

            // Delete
            val delConn = (URL("$base/api/delete?path=%2F$encFolder%2Fnew.txt").openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
            }
            assertEquals(200, delConn.responseCode)

            val listAfter = URL("$base/api/list?path=%2F$encFolder").openConnection().getInputStream()
                .readBytes().toString(StandardCharsets.UTF_8)
            assertFalse(listAfter.contains("new.txt"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun enforcesBasicAuthWhenAnonymousDisabled() {
        val root = tempFolder.newFolder("http_auth")
        val server = HttpFileServer(
            ServerSettings(
                rootPath = root.absolutePath,
                httpPort = 0,
                anonymousAllowed = false,
                username = "user1",
                password = "pw1"
            )
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.boundPort}"
            val unauthConn = URL("$base/api/list?path=/").openConnection() as HttpURLConnection
            assertEquals(401, unauthConn.responseCode)

            val token = Base64.getEncoder().encodeToString("user1:pw1".toByteArray(StandardCharsets.UTF_8))
            val authConn = (URL("$base/api/list?path=/").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Basic $token")
            }
            assertEquals(200, authConn.responseCode)
        } finally {
            server.stop()
        }
    }
}
