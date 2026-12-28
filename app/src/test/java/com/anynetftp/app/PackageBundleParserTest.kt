package com.anynetftp.app

import com.anynetftp.app.installer.PackageBundleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PackageBundleParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun recognizesSupportedPackageExtensions() {
        assertTrue(PackageBundleParser.isInstallableFileName("game.apk"))
        assertTrue(PackageBundleParser.isInstallableFileName("game.apks"))
        assertTrue(PackageBundleParser.isInstallableFileName("game.XAPK"))
        assertTrue(PackageBundleParser.isInstallableFileName("app.apkm"))
        assertTrue(PackageBundleParser.isInstallableFileName("bundle.zip"))
        assertFalse(PackageBundleParser.isInstallableFileName("photo.jpg"))
    }

    @Test
    fun filtersMultiAbiSplitsToBestDeviceAbi() {
        val entries = listOf(
            "base.apk",
            "split_config.xxhdpi.apk",
            "split_config.ar.apk",
            "split_config.arm64_v8a.apk",
            "split_config.armeabi_v7a.apk",
            "split_config.x86_64.apk"
        )

        val (arm64Filtered, arm64Abi) = PackageBundleParser.filterSplitsForDevice(
            entries,
            arrayOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals("arm64-v8a", arm64Abi)
        assertTrue(arm64Filtered.contains("base.apk"))
        assertTrue(arm64Filtered.contains("split_config.xxhdpi.apk"))
        assertTrue(arm64Filtered.contains("split_config.ar.apk"))
        assertTrue(arm64Filtered.contains("split_config.arm64_v8a.apk"))
        assertFalse(arm64Filtered.contains("split_config.armeabi_v7a.apk"))
        assertFalse(arm64Filtered.contains("split_config.x86_64.apk"))

        val (x86Filtered, x86Abi) = PackageBundleParser.filterSplitsForDevice(
            entries,
            arrayOf("x86_64", "x86")
        )
        assertEquals("x86_64", x86Abi)
        assertTrue(x86Filtered.contains("split_config.x86_64.apk"))
        assertFalse(x86Filtered.contains("split_config.arm64_v8a.apk"))
    }

    @Test
    fun inspectsXapkManifestSplitsAndObbEntries() {
        val xapkFile = File(tempFolder.root, "sample_game.xapk")
        ZipOutputStream(FileOutputStream(xapkFile)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            val manifest = """{"name":"Cool Game","package_name":"com.example.game","version_name":"3.2.1"}"""
            zos.write(manifest.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()

            for (name in listOf(
                "com.example.game.apk",
                "config.arm64_v8a.apk",
                "config.armeabi_v7a.apk",
                "config.ar.apk",
                "Android/obb/com.example.game/main.1.com.example.game.obb"
            )) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(byteArrayOf(1, 2, 3, 4))
                zos.closeEntry()
            }
        }

        val meta = PackageBundleParser.inspect(xapkFile, arrayOf("arm64-v8a"))
        assertFalse(meta.isSingleApk)
        assertEquals("Cool Game", meta.displayName)
        assertEquals("com.example.game", meta.packageName)
        assertEquals("3.2.1", meta.versionName)
        assertEquals("arm64-v8a", meta.selectedAbi)
        assertEquals(3, meta.apkEntries.size) // base + arm64 + ar
        assertEquals(1, meta.obbEntries.size)
    }
}
