package com.anynetftp.app.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object FormatUtils {
    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes / 1024.0
        var idx = 0
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return String.format(Locale.US, "%.1f %s", value, units[idx])
    }

    fun getUriDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val name = c.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    fun getUriSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) {
                        return c.getLong(0)
                    }
                }
            }
        } else if (uri.scheme == "file") {
            uri.path?.let { return File(it).length() }
        }
        return 0L
    }

    fun copyUriToCache(context: Context, uri: Uri, subDir: String = "imported_packages"): File? {
        return runCatching {
            val dir = File(context.cacheDir, subDir).apply { mkdirs() }
            val name = PathSafety.sanitizeFileName(getUriDisplayName(context, uri))
            val outFile = File(dir, name)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, 65536)
                }
            } ?: return null
            outFile
        }.getOrNull()
    }
}
