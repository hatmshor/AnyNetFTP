package com.anynetftp.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.anynetftp.app.R
import com.anynetftp.app.databinding.ActivityShareSessionBinding
import com.anynetftp.app.net.NetworkDiscovery
import com.anynetftp.app.share.ApkBundleExporter
import com.anynetftp.app.share.FolderBundleExporter
import com.anynetftp.app.share.LocalHotspotManager
import com.anynetftp.app.share.PreparedShareFile
import com.anynetftp.app.share.QuickShareHelper
import com.anynetftp.app.share.QuickShareHttpServer
import com.anynetftp.app.share.ShareQueue
import com.anynetftp.app.share.UdpDiscoveryManager
import com.anynetftp.app.util.LanguageHelper
import com.anynetftp.app.util.ServerStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ShareSessionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityShareSessionBinding
    private var shareServer: QuickShareHttpServer? = null
    private val udpDiscovery = UdpDiscoveryManager()
    private val hotspotManager by lazy { LocalHotspotManager(this) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var preparedFiles: List<PreparedShareFile> = emptyList()
    private var currentHttpUrl: String = ""
    private var currentFtpUrl: String = ""

    private val refreshRunnable = object : Runnable {
        override fun run() {
            updateDisplayedLinks()
            mainHandler.postDelayed(this, 2000L)
        }
    }

    private val hotspotPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            startLocalHotspot()
        } else {
            binding.tvHotspotStatus.visibility = View.VISIBLE
            binding.tvHotspotStatus.text = getString(R.string.hotspot_failed, "permission denied")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityShareSessionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val selected = ShareQueue.items.value
        if (selected.isEmpty()) {
            finish()
            return
        }
        binding.tvQueueSummary.text = getString(R.string.share_queue_count, selected.size)

        setupListeners()
        prepareAndStartServer()
    }

    private fun setupListeners() {
        binding.btnStopSharing.setOnClickListener { finish() }
        binding.btnCopyHttp.setOnClickListener {
            if (currentHttpUrl.isNotBlank()) copyToClipboard(currentHttpUrl)
        }
        binding.btnCopyFtp.setOnClickListener {
            if (currentFtpUrl.isNotBlank()) copyToClipboard(currentFtpUrl)
        }
        binding.btnQuickShare.setOnClickListener {
            val uris = QuickShareHelper.toShareUris(this, preparedFiles)
            val mime = if (preparedFiles.size == 1) preparedFiles.first().mimeType else "*/*"
            QuickShareHelper.sendToQuickShare(this, uris, mime)
        }
        binding.btnSystemShare.setOnClickListener { launchSystemShare() }

        binding.chipGroupModes.setOnCheckedStateChangeListener { _, checkedIds ->
            when (checkedIds.firstOrNull()) {
                R.id.chipModeHotspot -> requestAndStartHotspot()
                R.id.chipModeWifi, R.id.chipModeUsb -> {
                    hotspotManager.stop()
                    binding.cardWifiQr.visibility = View.GONE
                    binding.tvHotspotStatus.visibility = View.GONE
                    updateDisplayedLinks()
                }
            }
        }
    }

    private fun prepareAndStartServer() {
        binding.preparingBox.visibility = View.VISIBLE
        binding.cardShareQr.visibility = View.GONE

        lifecycleScope.launch {
            val selected = ShareQueue.items.value
            val prepared = withContext(Dispatchers.IO) {
                selected.mapIndexed { index, item ->
                    val resolvedFile = when {
                        item.isFolder -> {
                            runOnUiThread {
                                binding.tvPreparingText.text = getString(R.string.preparing_folder, item.displayName)
                            }
                            if (item.contentUri != null) {
                                FolderBundleExporter.exportTreeUriToZip(this@ShareSessionActivity, item)
                            } else {
                                FolderBundleExporter.exportLocalFolderToZip(this@ShareSessionActivity, item)
                            }
                        }
                        item.isSplitBundle -> {
                            ApkBundleExporter.exportSplitBundleIfNeeded(this@ShareSessionActivity, item)
                                ?: item.localPath?.let { File(it) }
                        }
                        else -> item.localPath?.let { File(it) }
                    }
                    PreparedShareFile(
                        index = index,
                        displayName = item.displayName,
                        fileName = item.fileName,
                        sizeBytes = resolvedFile?.length() ?: item.sizeBytes,
                        mimeType = item.mimeType,
                        category = item.category,
                        isSplitBundle = item.isSplitBundle,
                        file = resolvedFile,
                        contentUri = if (item.isFolder && resolvedFile != null) null else item.contentUri
                    )
                }
            }

            preparedFiles = prepared
            val selfApk = File(applicationInfo.sourceDir)
            val ftpPortIfRunning = ServerStateHolder.state.value.let { if (it.ftpRunning) it.ftpPort else null }
            val server = QuickShareHttpServer(
                context = applicationContext,
                items = prepared,
                selfApkFile = selfApk,
                ftpPort = ftpPortIfRunning,
                arabicUi = LanguageHelper.isArabic(this@ShareSessionActivity)
            )
            server.start()
            shareServer = server
            udpDiscovery.startBroadcasting(server.boundPort, prepared.size)

            binding.preparingBox.visibility = View.GONE
            binding.cardShareQr.visibility = View.VISIBLE
            updateDisplayedLinks()
            mainHandler.postDelayed(refreshRunnable, 2000L)
        }
    }

    private fun requestAndStartHotspot() {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            startLocalHotspot()
        } else {
            hotspotPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startLocalHotspot() {
        binding.tvHotspotStatus.visibility = View.VISIBLE
        binding.tvHotspotStatus.setText(R.string.starting_hotspot)
        hotspotManager.start(
            onStarted = { info ->
                runOnUiThread {
                    binding.tvHotspotStatus.visibility = View.VISIBLE
                    binding.tvHotspotStatus.setTextColor(ContextCompat.getColor(this, R.color.status_on))
                    binding.tvHotspotStatus.setText(R.string.hotspot_active)
                    binding.cardWifiQr.visibility = View.VISIBLE
                    binding.tvHotspotSsid.text = getString(R.string.wifi_ssid_label, info.ssid)
                    binding.tvHotspotPass.text = getString(R.string.wifi_pass_label, info.password)
                    QrCodeGenerator.generate(info.wifiQrPayload, 520)?.let {
                        binding.ivWifiQr.setImageBitmap(it)
                    }
                    updateDisplayedLinks()
                }
            },
            onError = { reason ->
                runOnUiThread {
                    binding.cardWifiQr.visibility = View.GONE
                    binding.tvHotspotStatus.visibility = View.VISIBLE
                    binding.tvHotspotStatus.setTextColor(ContextCompat.getColor(this, R.color.warning))
                    binding.tvHotspotStatus.text = getString(R.string.hotspot_failed, reason)
                }
            }
        )
    }

    private fun updateDisplayedLinks() {
        val server = shareServer ?: return
        val ftpPort = ServerStateHolder.state.value.let { if (it.ftpRunning) it.ftpPort else 2121 }
        val active = NetworkDiscovery.getActiveAddresses(ftpPort, server.boundPort, true)

        val preferred = when {
            binding.chipModeHotspot.isChecked -> active.firstOrNull { it.type.name == "HOTSPOT" } ?: active.firstOrNull()
            binding.chipModeUsb.isChecked -> active.firstOrNull { it.type.name == "USB_TETHERING" } ?: active.firstOrNull()
            else -> active.firstOrNull { it.type.name == "WIFI" } ?: active.firstOrNull()
        }

        val ip = preferred?.ipAddress ?: when {
            binding.chipModeHotspot.isChecked -> "192.168.43.1"
            binding.chipModeUsb.isChecked -> "192.168.42.129"
            else -> "192.168.43.1"
        }

        val httpUrl = "http://$ip:${server.boundPort}/"
        if (httpUrl != currentHttpUrl) {
            currentHttpUrl = httpUrl
            binding.tvHttpLink.text = httpUrl
            QrCodeGenerator.generate(httpUrl, 560)?.let { binding.ivShareQr.setImageBitmap(it) }
        }

        if (ServerStateHolder.state.value.ftpRunning) {
            currentFtpUrl = "ftp://$ip:${ServerStateHolder.state.value.ftpPort}"
            binding.tvFtpLink.visibility = View.VISIBLE
            binding.tvFtpLink.text = currentFtpUrl
            binding.btnCopyFtp.visibility = View.VISIBLE
        } else {
            currentFtpUrl = ""
            binding.tvFtpLink.visibility = View.GONE
            binding.btnCopyFtp.visibility = View.GONE
        }
    }

    private fun launchSystemShare() {
        if (preparedFiles.isEmpty()) return
        val uris = ArrayList<Uri>()
        for (item in preparedFiles) {
            val uri = item.contentUri ?: item.file?.let { f ->
                runCatching {
                    FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
                }.getOrNull()
            }
            if (uri != null) uris.add(uri)
        }
        if (uris.isEmpty()) return

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = preparedFiles.first().mimeType
                putExtra(Intent.EXTRA_STREAM, uris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        startActivity(Intent.createChooser(intent, getString(R.string.system_share)))
    }

    private fun copyToClipboard(text: String) {
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("AnyNetFTP", text))
        Toast.makeText(this, "${getString(R.string.copied)}: $text", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(refreshRunnable)
        udpDiscovery.stopBroadcasting()
        shareServer?.stop()
        shareServer = null
        hotspotManager.stop()
        super.onDestroy()
    }
}
