package com.anynetftp.app.installer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import com.anynetftp.app.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipFile

data class InstallPrepResult(
    val sessionId: Int,
    val obbExtractedCount: Int,
    val obbRestricted: Boolean
)

object UniversalPackageInstaller {

    fun canRequestInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /**
     * Enriches metadata from PackageManager when inspecting a single APK.
     */
    fun inspectWithPm(context: Context, file: File): BundleMetadata {
        val base = PackageBundleParser.inspect(file, Build.SUPPORTED_ABIS)
        if (!base.isSingleApk) return base

        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            }
            if (info != null) {
                info.applicationInfo?.apply {
                    sourceDir = file.absolutePath
                    publicSourceDir = file.absolutePath
                }
                val label = info.applicationInfo?.loadLabel(pm)?.toString() ?: file.name
                base.copy(
                    displayName = label,
                    packageName = info.packageName,
                    versionName = info.versionName
                )
            } else {
                base
            }
        }.getOrDefault(base)
    }

    /**
     * Installs a single .apk or multi-APK bundle (.apks / .xapk / .apkm / .zip) using
     * Android PackageInstaller.Session atomic streaming.
     */
    @Throws(Exception::class)
    fun installBundle(context: Context, file: File, metadata: BundleMetadata): InstallPrepResult {
        if (metadata.apkEntries.isEmpty()) {
            throw IllegalArgumentException(context.getString(R.string.err_invalid_bundle))
        }

        // Best-effort OBB extraction for XAPK games
        var obbCount = 0
        var obbRestricted = false
        if (!metadata.isSingleApk && metadata.obbEntries.isNotEmpty()) {
            val (extracted, restricted) = extractObbFiles(file, metadata.obbEntries)
            obbCount = extracted
            obbRestricted = restricted
        }

        val packageInstaller = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        metadata.packageName?.let { pkg ->
            if (pkg.isNotBlank()) params.setAppPackageName(pkg)
        }

        val sessionId = packageInstaller.createSession(params)
        val session = packageInstaller.openSession(sessionId)

        try {
            if (metadata.isSingleApk) {
                val len = file.length()
                session.openWrite(sanitizeEntryName(file.name), 0, len).use { out ->
                    FileInputStream(file).use { input ->
                        input.copyTo(out, 65536)
                    }
                    session.fsync(out)
                }
            } else {
                ZipFile(file).use { zip ->
                    metadata.apkEntries.forEachIndexed { idx, entryName ->
                        val entry = zip.getEntry(entryName) ?: return@forEachIndexed
                        val writeName = sanitizeEntryName("${idx}_${entryName.substringAfterLast('/')}")
                        val size = if (entry.size > 0) entry.size else -1L
                        session.openWrite(writeName, 0, size).use { out ->
                            zip.getInputStream(entry).use { input ->
                                input.copyTo(out, 65536)
                            }
                            session.fsync(out)
                        }
                    }
                }
            }

            val callbackIntent = Intent(context, InstallResultReceiver::class.java)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
            session.commit(pendingIntent.intentSender)
        } catch (e: Exception) {
            runCatching { session.abandon() }
            throw e
        } finally {
            runCatching { session.close() }
        }

        return InstallPrepResult(sessionId, obbCount, obbRestricted)
    }

    private fun extractObbFiles(bundleFile: File, obbEntries: List<String>): Pair<Int, Boolean> {
        var extracted = 0
        var restricted = false
        val extRoot = Environment.getExternalStorageDirectory()

        runCatching {
            ZipFile(bundleFile).use { zip ->
                for (entryName in obbEntries) {
                    val clean = entryName.replace('\\', '/')
                    val obbIdx = clean.lowercase(Locale.ROOT).indexOf("android/obb/")
                    val relative = if (obbIdx >= 0) {
                        clean.substring(obbIdx)
                    } else {
                        continue
                    }
                    val target = File(extRoot, relative)
                    val parent = target.parentFile ?: continue
                    if (!parent.exists() && !parent.mkdirs()) {
                        restricted = true
                        continue
                    }
                    val entry = zip.getEntry(entryName) ?: continue
                    try {
                        FileOutputStream(target).use { out ->
                            zip.getInputStream(entry).use { input -> input.copyTo(out, 65536) }
                        }
                        extracted++
                    } catch (_: Exception) {
                        restricted = true
                    }
                }
            }
        }.onFailure {
            restricted = true
        }
        return extracted to restricted
    }

    fun formatInstallError(context: Context, statusCode: Int, rawMessage: String?): String {
        val raw = rawMessage.orEmpty()
        val upper = raw.uppercase(Locale.ROOT)
        return when {
            upper.contains("MISSING_SPLIT") -> context.getString(R.string.err_install_missing_split)
            upper.contains("NO_MATCHING_ABIS") || upper.contains("OLDER_SDK") ->
                context.getString(R.string.err_install_incompatible)
            upper.contains("UPDATE_INCOMPATIBLE") || upper.contains("VERSION_DOWNGRADE") ||
                statusCode == PackageInstaller.STATUS_FAILURE_CONFLICT ->
                context.getString(R.string.err_install_conflict)
            statusCode == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                context.getString(R.string.err_install_incompatible)
            statusCode == PackageInstaller.STATUS_FAILURE_STORAGE ->
                context.getString(R.string.err_install_storage)
            statusCode == PackageInstaller.STATUS_FAILURE_BLOCKED ->
                context.getString(R.string.err_install_blocked)
            statusCode == PackageInstaller.STATUS_FAILURE_ABORTED ->
                context.getString(R.string.err_install_aborted)
            statusCode == PackageInstaller.STATUS_FAILURE_INVALID ->
                context.getString(R.string.err_invalid_bundle)
            else -> context.getString(R.string.err_install_generic, raw.ifBlank { "code $statusCode" })
        }
    }

    private fun sanitizeEntryName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "part.apk" }
    }
}
