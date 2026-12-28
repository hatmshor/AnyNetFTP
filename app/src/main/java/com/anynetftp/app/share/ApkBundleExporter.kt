package com.anynetftp.app.share

import android.content.Context
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ApkBundleExporter {

    /**
     * Builds a ready-to-install .apks archive when an app uses Split APKs (App Bundles).
     * Uses STORED (level 0) compression for APKs so export is near-instant and preserves space.
     */
    fun exportSplitBundleIfNeeded(context: Context, item: ShareItem): File? {
        if (!item.isSplitBundle || item.localPath.isNullOrBlank()) return null

        val exportDir = File(context.cacheDir, "exported_apks").apply { mkdirs() }
        val safeBase = sanitize(item.packageName ?: item.displayName)
        val outFile = File(exportDir, "$safeBase.apks")

        // Reuse cached bundle if source APK hasn't changed
        val baseFile = File(item.localPath)
        if (outFile.exists() && outFile.lastModified() >= baseFile.lastModified() && outFile.length() > 0L) {
            return outFile
        }

        val allParts = buildList {
            add("base.apk" to baseFile)
            item.splitPaths.forEachIndexed { idx, path ->
                val f = File(path)
                if (f.exists()) {
                    val name = f.name.ifBlank { "split_$idx.apk" }
                    add(name to f)
                }
            }
        }

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), 65536)).use { zos ->
            zos.setLevel(Deflater.NO_COMPRESSION)

            // Include meta.json so AnyNetFTP installer displays name/package/version instantly
            val meta = JSONObject().apply {
                put("name", item.displayName)
                put("package_name", item.packageName ?: "")
                put("version_name", item.versionName ?: "")
                put("split_count", allParts.size)
                put("created_by", "AnyNetFTP")
            }.toString().toByteArray(StandardCharsets.UTF_8)

            writeStoredEntry(zos, "meta.json", meta)

            val usedNames = mutableSetOf("meta.json")
            for ((rawName, partFile) in allParts) {
                if (!partFile.exists()) continue
                var entryName = rawName
                var suffix = 1
                while (!usedNames.add(entryName)) {
                    entryName = "${suffix}_$rawName"
                    suffix++
                }
                writeStoredFileEntry(zos, entryName, partFile)
            }
        }

        return outFile
    }

    fun getSelfAppShareItem(context: Context): ShareItem {
        val info = context.applicationInfo
        val apkFile = File(info.sourceDir)
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "2.0.0"

        return ShareItem(
            id = "self:${context.packageName}",
            displayName = "AnyNetFTP v$version",
            fileName = "AnyNetFTP-v$version.apk",
            sizeBytes = apkFile.length(),
            mimeType = "application/vnd.android.package-archive",
            category = ShareCategory.APP,
            localPath = apkFile.absolutePath,
            packageName = context.packageName,
            versionName = version,
            splitPaths = info.splitSourceDirs?.toList().orEmpty(),
            isSelfApp = true
        )
    }

    private fun writeStoredEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val crc = CRC32().apply { update(data) }
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            this.crc = crc.value
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun writeStoredFileEntry(zos: ZipOutputStream, name: String, file: File) {
        val crc = CRC32()
        val buf = ByteArray(65536)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read == -1) break
                crc.update(buf, 0, read)
            }
        }
        val entry = ZipEntry(name).apply {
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

    private fun sanitize(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "app" }
    }
}
