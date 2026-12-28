package com.anynetftp.app.installer

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

data class BundleMetadata(
    val displayName: String,
    val packageName: String?,
    val versionName: String?,
    val apkEntries: List<String>,
    val selectedAbi: String?,
    val obbEntries: List<String>,
    val totalSizeBytes: Long,
    val isSingleApk: Boolean
)

object PackageBundleParser {

    private val SUPPORTED_EXTENSIONS = setOf("apk", "apks", "xapk", "apkm", "zip")

    private val ABI_TOKENS = listOf(
        "arm64_v8a" to "arm64-v8a",
        "arm64-v8a" to "arm64-v8a",
        "armeabi_v7a" to "armeabi-v7a",
        "armeabi-v7a" to "armeabi-v7a",
        "armeabi" to "armeabi",
        "x86_64" to "x86_64",
        "x86" to "x86"
    )

    fun isInstallableFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_EXTENSIONS
    }

    fun isArchiveBundleName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "apks" || ext == "xapk" || ext == "apkm" || ext == "zip"
    }

    /**
     * Parses a local APK or ZIP-based split bundle (.apks / .xapk / .apkm / .zip)
     * and filters ABI splits to match [supportedAbis].
     */
    fun inspect(file: File, supportedAbis: Array<String>): BundleMetadata {
        val name = file.name
        if (name.lowercase(Locale.ROOT).endsWith(".apk")) {
            return BundleMetadata(
                displayName = name,
                packageName = null,
                versionName = null,
                apkEntries = listOf(name),
                selectedAbi = null,
                obbEntries = emptyList(),
                totalSizeBytes = file.length(),
                isSingleApk = true
            )
        }

        ZipFile(file).use { zip ->
            val allApkNames = mutableListOf<String>()
            val obbNames = mutableListOf<String>()
            var totalBytes = 0L
            var manifestName: String? = null
            var manifestPkg: String? = null
            var manifestVer: String? = null

            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val entryName = entry.name.replace('\\', '/')
                val lower = entryName.lowercase(Locale.ROOT)

                when {
                    lower.endsWith(".apk") -> {
                        allApkNames.add(entryName)
                        if (entry.size > 0) totalBytes += entry.size
                    }
                    lower.endsWith(".obb") -> {
                        obbNames.add(entryName)
                        if (entry.size > 0) totalBytes += entry.size
                    }
                    lower == "manifest.json" || lower == "info.json" || lower == "meta.json" -> {
                        runCatching {
                            val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                            manifestName = extractJsonString(text, "name")
                                ?: extractJsonString(text, "app_name")
                                ?: manifestName
                            manifestPkg = extractJsonString(text, "package_name")
                                ?: extractJsonString(text, "package")
                                ?: manifestPkg
                            manifestVer = extractJsonString(text, "version_name")
                                ?: extractJsonString(text, "version")
                                ?: manifestVer
                        }
                    }
                }
            }

            val (filteredApks, chosenAbi) = filterSplitsForDevice(allApkNames, supportedAbis)
            val orderedApks = filteredApks.sortedWith(
                compareByDescending<String> { it.lowercase(Locale.ROOT).endsWith("base.apk") }
                    .thenBy { it.lowercase(Locale.ROOT) }
            )

            return BundleMetadata(
                displayName = manifestName ?: name,
                packageName = manifestPkg,
                versionName = manifestVer,
                apkEntries = orderedApks,
                selectedAbi = chosenAbi,
                obbEntries = obbNames,
                totalSizeBytes = if (totalBytes > 0) totalBytes else file.length(),
                isSingleApk = false
            )
        }
    }

    /**
     * Filters ABI-specific split APKs so only splits matching the highest-priority device ABI are kept.
     * Non-ABI splits (base, density, language, feature modules) are always preserved.
     */
    fun filterSplitsForDevice(
        apkEntries: List<String>,
        supportedAbis: Array<String>
    ): Pair<List<String>, String?> {
        val abiMap = mutableMapOf<String, MutableList<String>>()
        val nonAbiEntries = mutableListOf<String>()

        for (entry in apkEntries) {
            val detectedAbi = detectAbiFromEntryName(entry)
            if (detectedAbi != null) {
                abiMap.getOrPut(detectedAbi) { mutableListOf() }.add(entry)
            } else {
                nonAbiEntries.add(entry)
            }
        }

        if (abiMap.isEmpty()) {
            return apkEntries to null
        }

        if (abiMap.size == 1) {
            val onlyAbi = abiMap.keys.first()
            return (nonAbiEntries + abiMap[onlyAbi].orEmpty()) to onlyAbi
        }

        // Pick the highest-priority ABI supported by the device
        val chosenAbi = supportedAbis.firstOrNull { abiMap.containsKey(it) }
            ?: abiMap.keys.first()

        return (nonAbiEntries + abiMap[chosenAbi].orEmpty()) to chosenAbi
    }

    fun detectAbiFromEntryName(entryName: String): String? {
        val fileName = entryName.substringAfterLast('/').lowercase(Locale.ROOT)
        // Avoid matching "base.apk" or random app names that happen to contain "x86"
        val isSplitLike = fileName.contains("config.") ||
            fileName.contains("split_") ||
            fileName.startsWith("arm") ||
            fileName.startsWith("x86")
        if (!isSplitLike) return null

        for ((token, canonical) in ABI_TOKENS) {
            // Check exact boundary so "x86" does not swallow "x86_64"
            if (token == "x86" && fileName.contains("x86_64")) continue
            if (token == "armeabi" && fileName.contains("armeabi_v7a")) continue
            if (token == "armeabi" && fileName.contains("armeabi-v7a")) continue
            if (fileName.contains(token)) return canonical
        }
        return null
    }

    private fun extractJsonString(json: String, key: String): String? {
        val pattern = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val raw = pattern.find(json)?.groupValues?.getOrNull(1) ?: return null
        val unescaped = raw.replace("\\\"", "\"").replace("\\\\", "\\").trim()
        return unescaped.ifBlank { null }
    }
}
