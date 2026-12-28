package com.anynetftp.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.anynetftp.app.databinding.ActivityMainBinding
import com.anynetftp.app.share.ApkBundleExporter
import com.anynetftp.app.share.ShareQueue
import com.anynetftp.app.ui.FtpFragment
import com.anynetftp.app.ui.InstallerFragment
import com.anynetftp.app.ui.ShareFragment
import com.anynetftp.app.ui.ShareSessionActivity
import com.anynetftp.app.util.LanguageHelper
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val shareFragment = ShareFragment()
    private val installerFragment = InstallerFragment()
    private val ftpFragment = FtpFragment()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Foreground service still works */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        LanguageHelper.applySavedLanguage(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnLangToggle.setOnClickListener {
            LanguageHelper.toggleLanguage(this)
        }

        binding.btnTopShareApp.setOnClickListener {
            val self = ApkBundleExporter.getSelfAppShareItem(this)
            ShareQueue.setSingle(self)
            startActivity(Intent(this, ShareSessionActivity::class.java))
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_share -> showFragment(shareFragment)
                R.id.nav_install -> showFragment(installerFragment)
                R.id.nav_ftp -> showFragment(ftpFragment)
                else -> return@setOnItemSelectedListener false
            }
            true
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, ftpFragment, "ftp").hide(ftpFragment)
                .add(R.id.fragmentContainer, installerFragment, "install").hide(installerFragment)
                .add(R.id.fragmentContainer, shareFragment, "share")
                .commit()
        }

        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        val filePath = intent.getStringExtra(EXTRA_OPEN_INSTALLER_FILE)
        if (!filePath.isNullOrBlank()) {
            val file = File(filePath)
            if (file.exists()) {
                binding.bottomNav.selectedItemId = R.id.nav_install
                binding.root.post {
                    val frag = supportFragmentManager.findFragmentByTag("install") as? InstallerFragment
                        ?: installerFragment
                    frag.inspectFileExternally(file)
                }
            }
            intent.removeExtra(EXTRA_OPEN_INSTALLER_FILE)
            return
        }

        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            val uri = intent.data!!
            binding.bottomNav.selectedItemId = R.id.nav_install
            binding.root.post {
                val frag = supportFragmentManager.findFragmentByTag("install") as? InstallerFragment
                    ?: installerFragment
                frag.inspectUriExternally(uri)
            }
            return
        }

        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val incomingUris = mutableListOf<android.net.Uri>()
            if (intent.action == Intent.ACTION_SEND) {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) incomingUris.add(uri)
            } else {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (list != null) incomingUris.addAll(list)
            }

            if (incomingUris.isEmpty()) return

            // If a single installable package (.apk/.apks/.xapk/.apkm) was shared from Quick Share, open Installer!
            if (incomingUris.size == 1) {
                val name = com.anynetftp.app.util.FormatUtils.getUriDisplayName(this, incomingUris.first())
                if (com.anynetftp.app.installer.PackageBundleParser.isInstallableFileName(name)) {
                    binding.bottomNav.selectedItemId = R.id.nav_install
                    binding.root.post {
                        val frag = supportFragmentManager.findFragmentByTag("install") as? InstallerFragment
                            ?: installerFragment
                        frag.inspectUriExternally(incomingUris.first())
                    }
                    return
                }
            }

            // Otherwise load shared files straight into AnyNetFTP's Share Queue for re-sharing via Wi-Fi / Hotspot / USB / FTP
            val items = incomingUris.map { uri ->
                val name = com.anynetftp.app.util.FormatUtils.getUriDisplayName(this, uri)
                val size = com.anynetftp.app.util.FormatUtils.getUriSize(this, uri)
                val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                com.anynetftp.app.share.ShareItem(
                    id = "incoming:$uri",
                    displayName = name,
                    fileName = name,
                    sizeBytes = size,
                    mimeType = mime,
                    category = com.anynetftp.app.share.ShareCategory.FILE,
                    contentUri = uri
                )
            }
            ShareQueue.addAll(items)
            binding.bottomNav.selectedItemId = R.id.nav_share
            startActivity(Intent(this, ShareSessionActivity::class.java))
        }
    }

    private fun showFragment(target: Fragment) {
        val tx = supportFragmentManager.beginTransaction()
        supportFragmentManager.fragments.forEach { frag ->
            if (frag === target) tx.show(frag) else tx.hide(frag)
        }
        tx.commit()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_INSTALLER_FILE = "open_installer_file"
    }
}
