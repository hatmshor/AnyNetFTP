package com.anynetftp.app.share

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import com.anynetftp.app.R
import java.io.File

object QuickShareHelper {

    private val QUICK_SHARE_PACKAGES = listOf(
        "com.samsung.android.app.sharelive",
        "com.google.android.gms"
    )

    /**
     * Shares the given URIs directly to Android/Samsung Quick Share if its share activity
     * is resolvable; otherwise gracefully opens the system Share Sheet with Quick Share available.
     */
    fun sendToQuickShare(context: Context, uris: ArrayList<Uri>, mimeType: String = "*/*") {
        if (uris.isEmpty()) return

        val baseIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        // Try finding an explicit Quick Share / Nearby Share receiver activity
        val pm = context.packageManager
        val candidates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(baseIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(baseIntent, 0)
        }

        val quickShareTarget = candidates.firstOrNull { info ->
            val pkg = info.activityInfo.packageName
            val cls = info.activityInfo.name.lowercase()
            pkg in QUICK_SHARE_PACKAGES &&
                (cls.contains("nearby") || cls.contains("quickshare") || cls.contains("sharelive") || cls.contains("sharing"))
        }

        if (quickShareTarget != null) {
            val direct = Intent(baseIntent).apply {
                component = ComponentName(
                    quickShareTarget.activityInfo.packageName,
                    quickShareTarget.activityInfo.name
                )
            }
            val launched = runCatching { context.startActivity(direct) }.isSuccess
            if (launched) return
        }

        // Graceful fallback: open system Share Sheet where Quick Share appears at the top
        Toast.makeText(context, R.string.quick_share_not_found, Toast.LENGTH_SHORT).show()
        context.startActivity(Intent.createChooser(baseIntent, context.getString(R.string.send_via_quick_share)))
    }

    /**
     * Converts a list of PreparedShareFile items into shareable content URIs using FileProvider.
     */
    fun toShareUris(context: Context, items: List<PreparedShareFile>): ArrayList<Uri> {
        val uris = ArrayList<Uri>()
        for (item in items) {
            val uri = item.file?.takeIf { it.exists() }?.let { f ->
                runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                }.getOrNull()
            } ?: item.contentUri
            if (uri != null) uris.add(uri)
        }
        return uris
    }

    /**
     * Scans standard Android Quick Share / Nearby Share download folders for recently received files.
     */
    fun getReceivedQuickShareFiles(): List<File> {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val folders = listOf(
            File(downloads, "Quick Share"),
            File(downloads, "Nearby Share"),
            File(downloads, "QuickShare")
        )
        return folders
            .filter { it.exists() && it.isDirectory }
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.isFile }
            .distinctBy { it.canonicalPath }
            .sortedByDescending { it.lastModified() }
            .take(25)
    }
}
