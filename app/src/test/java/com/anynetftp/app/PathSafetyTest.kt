package com.anynetftp.app

import com.anynetftp.app.util.PathSafety
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PathSafetyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolvesValidNestedPaths() {
        val root = tempFolder.newFolder("shared")
        val resolved = PathSafety.resolveSafe(root, "/", "docs/file.txt")
        assertNotNull(resolved)
        assertEquals(File(root.canonicalFile, "docs/file.txt").path, resolved?.path)
    }

    @Test
    fun clampsParentTraversalInsideRoot() {
        val root = tempFolder.newFolder("shared")
        val resolved = PathSafety.resolveSafe(root, "/sub", "../../../../etc/passwd")
        assertNotNull(resolved)
        // Virtual normalization clamps above root to root/etc/passwd, never escaping root
        assertEquals(true, resolved!!.path.startsWith(root.canonicalFile.path))
    }

    @Test
    fun convertsToVirtualPathCorrectly() {
        val root = tempFolder.newFolder("shared")
        val sub = File(root, "صور/رحلة").apply { mkdirs() }
        assertEquals("/", PathSafety.toVirtualPath(root, root))
        assertEquals("/صور/رحلة", PathSafety.toVirtualPath(root, sub))
    }

    @Test
    fun sanitizesDangerousFileNames() {
        assertEquals("secret.txt", PathSafety.sanitizeFileName("../../secret.txt"))
        assertEquals("file", PathSafety.sanitizeFileName(".."))
        assertEquals("ملف اختبار.pdf", PathSafety.sanitizeFileName("folder\\ملف اختبار.pdf"))
        assertNull(if (PathSafety.sanitizeFileName("a\r\nb").contains("\r")) "" else null)
    }
}
