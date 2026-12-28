package com.anynetftp.app

import com.anynetftp.app.share.FolderBundleExporter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class FolderBundleExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun inspectsAndZipsNestedFolderWithArabicNames() {
        val root = tempFolder.newFolder("مجلد_تجريبي")
        val sub = File(root, "صور فرعية").apply { mkdirs() }
        val textFile = File(root, "ملاحظة.txt").apply { writeText("Hello AnyNetFTP") }
        val binaryFile = File(sub, "photo.jpg").apply {
            writeBytes(ByteArray(4096) { (it * 17).toByte() })
        }

        val stats = FolderBundleExporter.inspectDirectory(root)
        assertEquals("مجلد_تجريبي", stats.name)
        assertEquals(2, stats.fileCount)
        assertEquals(textFile.length() + binaryFile.length(), stats.totalSizeBytes)

        val zipOut = File(tempFolder.root, "out.zip")
        FolderBundleExporter.zipDirectory(root, zipOut)
        assertTrue(zipOut.exists() && zipOut.length() > 0)

        ZipFile(zipOut).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue("Missing text entry in $names", names.contains("مجلد_تجريبي/ملاحظة.txt"))
            assertTrue("Missing nested jpg entry in $names", names.contains("مجلد_تجريبي/صور فرعية/photo.jpg"))

            val jpgEntry = zip.getEntry("مجلد_تجريبي/صور فرعية/photo.jpg")
            val extracted = zip.getInputStream(jpgEntry).readBytes()
            assertArrayEquals(binaryFile.readBytes(), extracted)
        }
    }
}
