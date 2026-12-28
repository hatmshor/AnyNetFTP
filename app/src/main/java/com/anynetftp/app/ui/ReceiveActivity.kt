package com.anynetftp.app.ui

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.anynetftp.app.MainActivity
import com.anynetftp.app.R
import com.anynetftp.app.databinding.ActivityReceiveBinding
import com.anynetftp.app.installer.PackageBundleParser
import com.anynetftp.app.share.DiscoveredDevice
import com.anynetftp.app.share.QuickShareHelper
import com.anynetftp.app.share.ShareCategory
import com.anynetftp.app.share.ShareItem
import com.anynetftp.app.share.ShareQueue
import com.anynetftp.app.share.UdpDiscoveryManager
import com.anynetftp.app.share.WifiQrCodec
import com.anynetftp.app.util.FormatUtils
import com.anynetftp.app.util.PathSafety
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class ReceiveActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReceiveBinding
    private val udpDiscovery = UdpDiscoveryManager()
    private val nearbyDevices = linkedMapOf<String, DiscoveredDevice>()
    private var currentBaseUrl: String = ""
    private var remoteItems: List<RemoteItem> = emptyList()

    private data class RemoteItem(
        val index: Int,
        val displayName: String,
        val fileName: String,
        val sizeBytes: Long,
        val downloadPath: String,
        val isSplitBundle: Boolean
    )

    private val qrLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val text = result.data?.getStringExtra(QrScannerActivity.EXTRA_QR_TEXT) ?: return@registerForActivityResult
            handleScannedQr(text)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReceiveBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnScanQr.setOnClickListener {
            qrLauncher.launch(Intent(this, QrScannerActivity::class.java))
        }
        binding.btnConnectUrl.setOnClickListener {
            val url = binding.etSenderUrl.text?.toString()?.trim().orEmpty()
            if (url.startsWith("http://") || url.startsWith("https://")) {
                fetchRemoteSession(url.trimEnd('/'))
            }
        }
        binding.btnDownloadAll.setOnClickListener { downloadAllItems() }
        binding.btnRefreshQuickShare.setOnClickListener { loadQuickShareReceived() }

        loadQuickShareReceived()

        udpDiscovery.startListening { device ->
            runOnUiThread {
                nearbyDevices["${device.ipAddress}:${device.httpPort}"] = device
                renderNearbyDevices()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        loadQuickShareReceived()
    }

    private fun loadQuickShareReceived() {
        val container = binding.quickShareReceivedContainer
        container.removeAllViews()
        val files = QuickShareHelper.getReceivedQuickShareFiles()
        if (files.isEmpty()) {
            container.addView(TextView(this).apply {
                setText(R.string.quick_share_empty)
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
                setPadding(4, 8, 4, 8)
            })
            return
        }
        val dp = resources.displayMetrics.density
        for (file in files) {
            val card = MaterialCardView(this).apply {
                radius = 12 * dp
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.bg_surface))
                strokeColor = ContextCompat.getColor(context, R.color.border_subtle)
                strokeWidth = (1 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = file.name
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = FormatUtils.formatSize(file.length())
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11f
            })
            val isPkg = PackageBundleParser.isInstallableFileName(file.name)
            val btn = MaterialButton(this).apply {
                setText(if (isPkg) R.string.install_item else R.string.send_files)
                setOnClickListener {
                    if (isPkg) {
                        val intent = Intent(this@ReceiveActivity, MainActivity::class.java).apply {
                            putExtra(MainActivity.EXTRA_OPEN_INSTALLER_FILE, file.absolutePath)
                            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        }
                        startActivity(intent)
                    } else {
                        ShareQueue.setSingle(
                            ShareItem(
                                id = "qs:${file.absolutePath}",
                                displayName = file.name,
                                fileName = file.name,
                                sizeBytes = file.length(),
                                mimeType = "*/*",
                                category = ShareCategory.FILE,
                                localPath = file.absolutePath
                            )
                        )
                        startActivity(Intent(this@ReceiveActivity, ShareSessionActivity::class.java))
                    }
                }
            }
            row.addView(info)
            row.addView(btn)
            card.addView(row)
            container.addView(card)
        }
    }

    private fun handleScannedQr(raw: String) {
        val wifi = WifiQrCodec.parse(raw)
        if (wifi != null) {
            Toast.makeText(this, getString(R.string.join_wifi_prompt, wifi.ssid), Toast.LENGTH_LONG).show()
            connectToHotspotWifi(wifi.ssid, wifi.password)
            return
        }
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            binding.etSenderUrl.setText(raw)
            fetchRemoteSession(raw.trimEnd('/'))
        } else {
            Toast.makeText(this, raw, Toast.LENGTH_LONG).show()
        }
    }

    private fun connectToHotspotWifi(ssid: String, password: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsid(ssid)
                .apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }
                .build()
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .setNetworkSpecifier(specifier)
                .build()
            val cm = getSystemService(ConnectivityManager::class.java)
            cm.requestNetwork(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    cm.bindProcessToNetwork(network)
                }
            })
        }
    }

    private fun renderNearbyDevices() {
        val container = binding.nearbyDevicesContainer
        container.removeAllViews()
        binding.tvSearching.visibility = if (nearbyDevices.isEmpty()) View.VISIBLE else View.GONE
        val dp = resources.displayMetrics.density

        for (device in nearbyDevices.values) {
            val card = MaterialCardView(this).apply {
                radius = 12 * dp
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.bg_surface))
                strokeColor = ContextCompat.getColor(context, R.color.accent)
                strokeWidth = (1 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = device.deviceName
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = "${device.baseUrl} • ${device.itemCount} item(s)"
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
            })
            val btn = MaterialButton(this).apply {
                setText(R.string.connect_btn)
                setOnClickListener { fetchRemoteSession(device.baseUrl) }
            }
            row.addView(info)
            row.addView(btn)
            card.addView(row)
            container.addView(card)
        }
    }

    private fun fetchRemoteSession(baseUrl: String) {
        currentBaseUrl = baseUrl
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL("$baseUrl/api/session").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 10000
                    }
                    val text = conn.inputStream.readBytes().toString(StandardCharsets.UTF_8)
                    val json = JSONObject(text)
                    val senderName = json.optString("deviceName", baseUrl)
                    val arr = json.optJSONArray("items")
                    val list = mutableListOf<RemoteItem>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            list.add(
                                RemoteItem(
                                    index = obj.optInt("index", i),
                                    displayName = obj.optString("displayName"),
                                    fileName = obj.optString("fileName"),
                                    sizeBytes = obj.optLong("size", 0L),
                                    downloadPath = obj.optString("downloadUrl", "/dl/$i"),
                                    isSplitBundle = obj.optBoolean("isSplitBundle", false)
                                )
                            )
                        }
                    }
                    senderName to list
                }
            }

            result.onSuccess { (senderName, items) ->
                remoteItems = items
                binding.remoteSessionHeader.visibility = View.VISIBLE
                binding.tvRemoteTitle.text = "$senderName (${items.size})"
                renderRemoteItems()
            }.onFailure { err ->
                Toast.makeText(this@ReceiveActivity, "Error: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderRemoteItems() {
        val container = binding.remoteItemsContainer
        container.removeAllViews()
        val dp = resources.displayMetrics.density

        for (item in remoteItems) {
            val card = MaterialCardView(this).apply {
                radius = 12 * dp
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.bg_surface))
                strokeColor = ContextCompat.getColor(context, R.color.border_subtle)
                strokeWidth = (1 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = item.displayName + if (item.isSplitBundle) " [APKS]" else ""
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = "${item.fileName} • ${FormatUtils.formatSize(item.sizeBytes)}"
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
            })
            val btn = MaterialButton(this).apply {
                setText(R.string.download_item)
                setOnClickListener { downloadSingleItem(item, openInstallerIfApk = true) }
            }
            row.addView(info)
            row.addView(btn)
            card.addView(row)
            container.addView(card)
        }
    }

    private fun downloadAllItems() {
        if (remoteItems.isEmpty()) return
        lifecycleScope.launch {
            binding.progressContainer.visibility = View.VISIBLE
            for (item in remoteItems) {
                downloadSuspend(item)
            }
            binding.tvProgressLabel.setText(R.string.download_complete)
            Toast.makeText(this@ReceiveActivity, R.string.download_complete, Toast.LENGTH_SHORT).show()
        }
    }

    private fun downloadSingleItem(item: RemoteItem, openInstallerIfApk: Boolean) {
        lifecycleScope.launch {
            binding.progressContainer.visibility = View.VISIBLE
            val saved = downloadSuspend(item)
            if (saved != null) {
                Toast.makeText(this@ReceiveActivity, getString(R.string.saved_to, saved.name), Toast.LENGTH_SHORT).show()
                if (openInstallerIfApk && PackageBundleParser.isInstallableFileName(saved.name)) {
                    val intent = Intent(this@ReceiveActivity, MainActivity::class.java).apply {
                        putExtra(MainActivity.EXTRA_OPEN_INSTALLER_FILE, saved.absolutePath)
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    startActivity(intent)
                }
            }
        }
    }

    private suspend fun downloadSuspend(item: RemoteItem): File? {
        val destDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "AnyNetFTP"
        ).apply { mkdirs() }
        val safeName = PathSafety.sanitizeFileName(item.fileName)
        val outFile = File(destDir, safeName)

        return withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL("$currentBaseUrl${item.downloadPath}").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 60_000
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: item.sizeBytes
                var received = 0L
                val buf = ByteArray(65536)
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            received += read
                            if (total > 0) {
                                val pct = ((received * 100) / total).toInt().coerceIn(0, 100)
                                runOnUiThread {
                                    binding.downloadProgress.progress = pct
                                    binding.tvProgressLabel.text = getString(R.string.downloading_progress, safeName, pct)
                                }
                            }
                        }
                    }
                }
                outFile
            }.getOrNull()
        }
    }

    override fun onDestroy() {
        udpDiscovery.stopListening()
        super.onDestroy()
    }
}
