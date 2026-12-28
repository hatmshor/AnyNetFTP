package com.anynetftp.app.util

import java.io.File
import java.io.IOException

object PathSafety {

    /**
     * Resolves a client-supplied virtual path strictly within [rootDir].
     * Returns null if the resolved path escapes [rootDir] (path traversal defense).
     */
    fun resolveSafe(rootDir: File, currentVirtualDir: String, targetPath: String): File? {
        val canonicalRoot = try {
            rootDir.canonicalFile
        } catch (_: IOException) {
            return null
        }

        val normalizedInput = targetPath.replace('\\', '/').trim()
        val combinedVirtual = when {
            normalizedInput.isEmpty() -> currentVirtualDir
            normalizedInput.startsWith("/") -> normalizedInput
            currentVirtualDir.endsWith("/") -> "$currentVirtualDir$normalizedInput"
            else -> "$currentVirtualDir/$normalizedInput"
        }

        val segments = ArrayDeque<String>()
        for (part in combinedVirtual.split('/')) {
            when {
                part.isEmpty() || part == "." -> Unit
                part == ".." -> if (segments.isNotEmpty()) segments.removeLast()
                else -> segments.addLast(part)
            }
        }

        val candidate = if (segments.isEmpty()) {
            canonicalRoot
        } else {
            File(canonicalRoot, segments.joinToString(File.separator))
        }

        return try {
            val canonicalCandidate = candidate.canonicalFile
            val rootPath = canonicalRoot.path
            val candidatePath = canonicalCandidate.path
            if (candidatePath == rootPath || candidatePath.startsWith("$rootPath${File.separator}")) {
                canonicalCandidate
            } else {
                null
            }
        } catch (_: IOException) {
            null
        }
    }

    /**
     * Converts an actual file under [rootDir] into a POSIX virtual path starting with '/'.
     */
    fun toVirtualPath(rootDir: File, file: File): String {
        val canonicalRoot = rootDir.canonicalFile.path
        val canonicalFile = file.canonicalFile.path
        if (canonicalFile == canonicalRoot) return "/"
        if (!canonicalFile.startsWith("$canonicalRoot${File.separator}")) return "/"
        val relative = canonicalFile.substring(canonicalRoot.length).replace(File.separatorChar, '/')
        return if (relative.startsWith("/")) relative else "/$relative"
    }

    /**
     * Sanitizes a single filename component so it cannot contain path separators.
     */
    fun sanitizeFileName(rawName: String): String {
        val cleaned = rawName
            .replace('\\', '/')
            .substringAfterLast('/')
            .trim()
            .replace(Regex("[\\r\\n\\u0000]"), "")
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "file" else cleaned
    }
}
