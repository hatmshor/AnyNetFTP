package com.anynetftp.app

import com.anynetftp.app.share.PreparedShareFile
import com.anynetftp.app.share.QuickShareHttpServer
import com.anynetftp.app.share.ShareCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class QuickShareHttpServerIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun servesSelectedItemsSessionJsonAndSelfApk() {
        val sharedFile = File(tempFolder.root, "لعبة.apks").apply {
            writeBytes(ByteArray(2048) { (it % 127).toByte() })
        }
        val selfApk = File(tempFolder.root, "AnyNetFTP.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00))
        }

        val server = QuickShareHttpServer(
            context = null,
            items = listOf(
                PreparedShareFile(
                    index = 0,
                    displayName = "لعبة رائعة",
                    fileName = "لعبة.apks",
                    sizeBytes = sharedFile.length(),
                    mimeType = "application/zip",
                    category = ShareCategory.APP,
                    isSplitBundle = true,
                    file = sharedFile,
                    contentUri = null
                )
            ),
            selfApkFile = selfApk,
            ftpPort = 2121,
            arabicUi = true,
            deviceName = "TestPhone",
            preferredPort = 0
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            // HTML browser page contains item, FTP link, and Download App button
            val html = (URL("$base/").openConnection() as HttpURLConnection).inputStream
                .readBytes().toString(StandardCharsets.UTF_8)
            assertTrue(html.contains("لعبة رائعة"))
            assertTrue(html.contains("APKS"))
            assertTrue(html.contains("/app-apk"))
            assertTrue(html.contains("ftp://"))

            // JSON manifest
            val json = (URL("$base/api/session").openConnection() as HttpURLConnection).inputStream
                .readBytes().toString(StandardCharsets.UTF_8)
            assertTrue(json.contains("\"deviceName\":\"TestPhone\""))
            assertTrue(json.contains("\"isSplitBundle\":true"))
            assertTrue(json.contains("\"selfAppAvailable\":true"))

            // File download matches bytes
            val dl = (URL("$base/dl/0").openConnection() as HttpURLConnection).inputStream.readBytes()
            assertEquals(sharedFile.length().toInt(), dl.size)

            // Self APK download works
            val apkBytes = (URL("$base/app-apk").openConnection() as HttpURLConnection).inputStream.readBytes()
            assertEquals(selfApk.length().toInt(), apkBytes.size)
        } finally {
            server.stop()
        }
    }
}
