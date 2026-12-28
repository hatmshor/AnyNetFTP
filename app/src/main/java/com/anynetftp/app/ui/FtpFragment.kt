package com.anynetftp.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.anynetftp.app.R
import com.anynetftp.app.databinding.DialogQrCodeBinding
import com.anynetftp.app.databinding.FragmentFtpBinding
import com.anynetftp.app.model.ServerSettings
import com.anynetftp.app.net.NetworkDiscovery
import com.anynetftp.app.server.FileTransferService
import com.anynetftp.app.util.ServerStateHolder
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

class FtpFragment : Fragment() {

    private var _binding: FragmentFtpBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: AddressAdapter
    private val prefs by lazy { requireContext().getSharedPreferences("anynetftp_prefs", Context.MODE_PRIVATE) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (_binding != null) {
                refreshNetworkAddresses()
                mainHandler.postDelayed(this, 2500L)
            }
        }
    }

    private val legacyStorageLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { updateStorageBanner() }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFtpBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRecyclerView()
        loadSavedSettings()
        setupListeners()
        observeServerState()
        registerNetworkCallback()
        updateStorageBanner()
        refreshNetworkAddresses()
    }

    override fun onResume() {
        super.onResume()
        updateStorageBanner()
        refreshNetworkAddresses()
        mainHandler.postDelayed(refreshRunnable, 2500L)
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(refreshRunnable)
    }

    override fun onDestroyView() {
        unregisterNetworkCallback()
        mainHandler.removeCallbacks(refreshRunnable)
        _binding = null
        super.onDestroyView()
    }

    private fun setupRecyclerView() {
        adapter = AddressAdapter(
            onCopy = { url -> copyToClipboard(url) },
            onShowQr = { title, url -> showQrDialog(title, url) }
        )
        binding.rvAddresses.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAddresses.adapter = adapter
    }

    private fun loadSavedSettings() {
        val defaultRoot = defaultSharedDirectory()
        binding.etRootPath.setText(prefs.getString(KEY_ROOT_PATH, defaultRoot))
        binding.etFtpPort.setText(prefs.getInt(KEY_FTP_PORT, ServerSettings.DEFAULT_FTP_PORT).toString())
        binding.etHttpPort.setText(prefs.getInt(KEY_HTTP_PORT, ServerSettings.DEFAULT_HTTP_PORT).toString())
        binding.switchHttpEnabled.isChecked = prefs.getBoolean(KEY_HTTP_ENABLED, true)
        val anonymous = prefs.getBoolean(KEY_ANONYMOUS, true)
        binding.switchAnonymous.isChecked = anonymous
        binding.authFieldsContainer.visibility = if (anonymous) View.GONE else View.VISIBLE
        binding.etUsername.setText(prefs.getString(KEY_USERNAME, "admin"))
        binding.etPassword.setText(prefs.getString(KEY_PASSWORD, "1234"))
        binding.switchReadOnly.isChecked = prefs.getBoolean(KEY_READ_ONLY, false)
    }

    private fun saveSettings(settings: ServerSettings) {
        prefs.edit()
            .putString(KEY_ROOT_PATH, settings.rootPath)
            .putInt(KEY_FTP_PORT, settings.ftpPort)
            .putInt(KEY_HTTP_PORT, settings.httpPort)
            .putBoolean(KEY_HTTP_ENABLED, settings.httpEnabled)
            .putBoolean(KEY_ANONYMOUS, settings.anonymousAllowed)
            .putString(KEY_USERNAME, settings.username)
            .putString(KEY_PASSWORD, settings.password)
            .putBoolean(KEY_READ_ONLY, settings.readOnly)
            .apply()
    }

    private fun readSettingsFromUi(): ServerSettings {
        val ftpPort = binding.etFtpPort.text?.toString()?.toIntOrNull()?.takeIf { it in 1024..65535 }
            ?: ServerSettings.DEFAULT_FTP_PORT
        val httpPort = binding.etHttpPort.text?.toString()?.toIntOrNull()?.takeIf { it in 1024..65535 }
            ?: ServerSettings.DEFAULT_HTTP_PORT
        val rootPath = binding.etRootPath.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
            ?: defaultSharedDirectory()
        val username = binding.etUsername.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: "admin"
        val password = binding.etPassword.text?.toString().takeUnless { it.isNullOrEmpty() } ?: "1234"
        return ServerSettings(
            rootPath = rootPath,
            ftpPort = ftpPort,
            httpPort = httpPort,
            httpEnabled = binding.switchHttpEnabled.isChecked,
            anonymousAllowed = binding.switchAnonymous.isChecked,
            username = username,
            password = password,
            readOnly = binding.switchReadOnly.isChecked
        )
    }

    private fun setupListeners() {
        binding.btnToggleServer.setOnClickListener {
            val ctx = requireContext()
            if (ServerStateHolder.state.value.isRunning) {
                FileTransferService.stop(ctx)
            } else {
                val settings = readSettingsFromUi()
                val dir = File(settings.rootPath)
                if (!dir.exists() && !dir.mkdirs()) {
                    Toast.makeText(ctx, R.string.folder_access_error, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                saveSettings(settings)
                FileTransferService.start(ctx, settings)
                refreshNetworkAddresses()
            }
        }

        binding.btnRefreshNetworks.setOnClickListener { refreshNetworkAddresses() }
        binding.btnGrantStorage.setOnClickListener { requestStoragePermission() }
        binding.switchAnonymous.setOnCheckedChangeListener { _, isChecked ->
            binding.authFieldsContainer.visibility = if (isChecked) View.GONE else View.VISIBLE
        }
        binding.switchHttpEnabled.setOnCheckedChangeListener { _, _ -> refreshNetworkAddresses() }

        binding.btnFolderStorage.setOnClickListener {
            binding.etRootPath.setText(Environment.getExternalStorageDirectory().absolutePath)
        }
        binding.btnFolderDownloads.setOnClickListener {
            binding.etRootPath.setText(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
            )
        }
        binding.btnFolderDcim.setOnClickListener {
            binding.etRootPath.setText(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM).absolutePath
            )
        }
        binding.btnFolderApp.setOnClickListener {
            val appDir = requireContext().getExternalFilesDir(null) ?: requireContext().filesDir
            binding.etRootPath.setText(appDir.absolutePath)
        }
        binding.btnClearLogs.setOnClickListener { ServerStateHolder.clearLogs() }
    }

    private fun observeServerState() {
        viewLifecycleOwner.lifecycleScope.launch {
            ServerStateHolder.state.collectLatest { state ->
                val b = _binding ?: return@collectLatest
                val ctx = requireContext()
                if (state.isRunning) {
                    b.statusPill.setText(R.string.server_running)
                    b.statusPill.setTextColor(ContextCompat.getColor(ctx, R.color.status_on))
                    updatePillColors(R.color.status_on_bg, R.color.status_on)
                    b.btnToggleServer.setText(R.string.stop_server)
                    b.btnToggleServer.setBackgroundColor(ContextCompat.getColor(ctx, R.color.status_off))
                } else {
                    b.statusPill.setText(R.string.server_stopped)
                    b.statusPill.setTextColor(ContextCompat.getColor(ctx, R.color.status_off))
                    updatePillColors(R.color.status_off_bg, R.color.status_off)
                    b.btnToggleServer.setText(R.string.start_server)
                    b.btnToggleServer.setBackgroundColor(ContextCompat.getColor(ctx, R.color.accent_dark))
                }

                b.tvConnectionCount.text = getString(R.string.active_connections, state.activeConnections)
                if (state.lastError != null) {
                    b.tvError.visibility = View.VISIBLE
                    b.tvError.text = state.lastError
                } else {
                    b.tvError.visibility = View.GONE
                }
                b.tvLogs.text = if (state.logs.isEmpty()) getString(R.string.no_activity) else state.logs.joinToString("\n")
                refreshNetworkAddresses()
            }
        }
    }

    private fun updatePillColors(bgRes: Int, strokeRes: Int) {
        val ctx = context ?: return
        val bg = binding.statusPill.background?.mutate() as? GradientDrawable ?: return
        bg.setColor(ContextCompat.getColor(ctx, bgRes))
        bg.setStroke((1 * resources.displayMetrics.density).toInt(), ContextCompat.getColor(ctx, strokeRes))
    }

    private fun refreshNetworkAddresses() {
        val b = _binding ?: return
        val state = ServerStateHolder.state.value
        val ftpPort = if (state.isRunning) state.ftpPort else {
            b.etFtpPort.text?.toString()?.toIntOrNull() ?: ServerSettings.DEFAULT_FTP_PORT
        }
        val httpPort = if (state.isRunning) state.httpPort else {
            b.etHttpPort.text?.toString()?.toIntOrNull() ?: ServerSettings.DEFAULT_HTTP_PORT
        }
        val httpEnabled = if (state.isRunning) state.httpRunning else b.switchHttpEnabled.isChecked

        val list = NetworkDiscovery.getActiveAddresses(ftpPort, httpPort, httpEnabled)
        adapter.submitList(list)
        b.emptyNetworksCard.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun registerNetworkCallback() {
        connectivityManager = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val cm = connectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mainHandler.post { refreshNetworkAddresses() }
            }

            override fun onLost(network: Network) {
                mainHandler.post { refreshNetworkAddresses() }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(NetworkRequest.Builder().build(), cb) }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun hasStorageAccess(): Boolean {
        val ctx = context ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun updateStorageBanner() {
        _binding?.storageBanner?.visibility = if (hasStorageAccess()) View.GONE else View.VISIBLE
    }

    private fun requestStoragePermission() {
        val ctx = requireContext()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${ctx.packageName}")
            }
            runCatching { startActivity(intent) }.onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            legacyStorageLauncher.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            )
        }
    }

    private fun defaultSharedDirectory(): String {
        return if (hasStorageAccess()) {
            Environment.getExternalStorageDirectory().absolutePath
        } else {
            (requireContext().getExternalFilesDir(null) ?: requireContext().filesDir).absolutePath
        }
    }

    private fun copyToClipboard(text: String) {
        val ctx = requireContext()
        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("AnyNetFTP", text))
        Toast.makeText(ctx, "${getString(R.string.copied)}: $text", Toast.LENGTH_SHORT).show()
    }

    private fun showQrDialog(title: String, url: String) {
        val dialogBinding = DialogQrCodeBinding.inflate(layoutInflater)
        dialogBinding.tvQrTitle.text = title
        dialogBinding.tvQrUrl.text = url
        QrCodeGenerator.generate(url, 600)?.let { dialogBinding.ivQrCode.setImageBitmap(it) }

        MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.copy) { _, _ -> copyToClipboard(url) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    companion object {
        private const val KEY_ROOT_PATH = "root_path"
        private const val KEY_FTP_PORT = "ftp_port"
        private const val KEY_HTTP_PORT = "http_port"
        private const val KEY_HTTP_ENABLED = "http_enabled"
        private const val KEY_ANONYMOUS = "anonymous"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_READ_ONLY = "read_only"
    }
}
