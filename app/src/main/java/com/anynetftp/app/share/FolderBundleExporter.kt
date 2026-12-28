package com.anynetftp.app.share

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class FolderStats(
    val name: String,
    val fileCount: Int,
    val totalSizeBytes: Long
)

object FolderBundleExporter {

    private val ALREADY_COMPRESSED_EXT = setOf(
        "apk", "apks", "xapk", "apkm", "zip", "rar", "7z", "gz",
        "jpg", "jpeg", "png", "webp", "gif",
        "mp4", "mkv", "mov", "avi", "webm",
        "mp3", "m4a", "aac", "ogg", "flac", "pdf"
    )

    /**
     * Scans a local directory recursively to count files and total bytes.
     */
    fun inspectDirectory(dir: File): FolderStats {
        var count = 0
        var bytes = 0L
        if (dir.exists() && dir.isDirectory) {
            dir.walkTopDown().forEach { f ->
                if (f.isFile) {
                    count++
                    bytes += f.length()
                }
            }
        }
        return FolderStats(dir.name.ifBlank { "folder" }, count, bytes)
    }

    /**
     * Scans a SAF document tree URI (from OpenDocumentTree) without needing androidx.documentfile.
     */
    fun inspectTreeUri(context: Context, treeUri: Uri): FolderStats {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return FolderStats("folder", 0, 0L)
        val rootName = getDocumentDisplayName(context, treeUri, rootDocId) ?: "folder"
        var count = 0
        var bytes = 0L

        fun walk(docId: String) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val childId = cursor.getString(0) ?: continue
                        val mime = cursor.getString(1) ?: ""
                        val size = if (!cursor.isNull(2)) cursor.getLong(2) else 0L
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            walk(childId)
                        } else {
                            count++
                            bytes += size
                        }
                    }
                }
            }
        }

        walk(rootDocId)
        return FolderStats(rootName, count, bytes)
    }

    /**
     * Zips a local directory into [outFile] preserving nested subfolders and UTF-8 names.
     * Uses STORED for already-compressed formats for maximum speed.
     */
    fun zipDirectory(dir: File, outFile: File): File {
        outFile.parentFile?.mkdirs()
        val rootName = sanitize(dir.name.ifBlank { "folder" })
        val buf = ByteArray(65536)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), 65536)).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)
            val baseCanonical = dir.canonicalFile
            baseCanonical.walkTopDown().forEach { file ->
                if (!file.isFile) return@forEach
                val rel = file.canonicalFile.relativeTo(baseCanonical).path.replace(File.separatorChar, '/')
                val entryPath = "$rootName/$rel"
                val ext = file.extension.lowercase(Locale.ROOT)
                if (ext in ALREADY_COMPRESSED_EXT) {
                    writeStoredFile(zos, entryPath, file, buf)
                } else {
                    zos.putNextEntry(ZipEntry(entryPath))
                    FileInputStream(file).use { fis ->
                        while (true) {
                            val read = fis.read(buf)
                            if (read == -1) break
                            zos.write(buf, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }
        }
        return outFile
    }

    /**
     * Exports a SAF folder tree URI into a cached .zip archive ready to send over HTTP, FTP, or Quick Share.
     */
    fun exportTreeUriToZip(context: Context, item: ShareItem): File? {
        val treeUri = item.contentUri ?: return null
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val exportDir = File(context.cacheDir, "exported_folders").apply { mkdirs() }
        val zipName = sanitize(item.displayName).let { if (it.endsWith(".zip", true)) it else "$it.zip" }
        val outFile = File(exportDir, zipName)
        val rootFolder = sanitize(item.displayName.removeSuffix(".zip").ifBlank { "folder" })
        val buf = ByteArray(65536)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), 65536)).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)

            fun walk(docId: String, prefix: String) {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                runCatching {
                    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        while (cursor.moveToNext()) {
                            val childId = cursor.getString(0) ?: continue
                            val name = cursor.getString(1)?.replace('/', '_') ?: "item"
                            val mime = cursor.getString(2) ?: ""
                            val relPath = "$prefix/$name"
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                walk(childId, relPath)
                            } else {
                                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                                runCatching {
                                    context.contentResolver.openInputStream(docUri)?.use { input ->
                                        zos.putNextEntry(ZipEntry(relPath))
                                        while (true) {
                                            val read = input.read(buf)
                                            if (read == -1) break
                                            zos.write(buf, 0, read)
                                        }
                                        zos.closeEntry()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            walk(rootDocId, rootFolder)
        }
        return outFile
    }

    /**
     * Exports a local folder ShareItem into a cached .zip archive.
     */
    fun exportLocalFolderToZip(context: Context, item: ShareItem): File? {
        val dir = item.localPath?.let { File(it) } ?: return null
        if (!dir.exists() || !dir.isDirectory) return null
        val exportDir = File(context.cacheDir, "exported_folders").apply { mkdirs() }
        val zipName = sanitize(item.displayName).let { if (it.endsWith(".zip", true)) it else "$it.zip" }
        return zipDirectory(dir, File(exportDir, zipName))
    }

    private fun getDocumentDisplayName(context: Context, treeUri: Uri, docId: String): String? {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun writeStoredFile(zos: ZipOutputStream, entryName: String, file: File, buf: ByteArray) {
        val crc = CRC32()
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read == -1) break
                crc.update(buf, 0, read)
            }
        }
        val entry = ZipEntry(entryName).apply {
            method = ZipEntry.STORED
            size = file.length()
            compressedSize = file.length()
            this.crc = crc.value
        }
        zos.putNextEntry(entry)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read == -1) break
                zos.write(buf, 0, read)
            }
        }
        zos.closeEntry()
    }

    fun sanitize(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").trim().ifBlank { "folder" }
    }
}
