package com.anynetftp.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.anynetftp.app.R
import com.anynetftp.app.databinding.FragmentInstallerBinding
import com.anynetftp.app.installer.BundleMetadata
import com.anynetftp.app.installer.InstallEvent
import com.anynetftp.app.installer.InstallStatusBus
import com.anynetftp.app.installer.PackageBundleParser
import com.anynetftp.app.installer.UniversalPackageInstaller
import com.anynetftp.app.util.FormatUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class InstallerFragment : Fragment() {

    private var _binding: FragmentInstallerBinding? = null
    private val binding get() = _binding!!

    private var selectedFile: File? = null
    private var selectedMeta: BundleMetadata? = null
    private var installedPkgName: String? = null

    private val packagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importAndInspectUri(uri)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentInstallerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnPickPackage.setOnClickListener {
            packagePickerLauncher.launch(arrayOf("*/*"))
        }
        binding.btnGrantInstallPerm.setOnClickListener { openUnknownSourcesSettings() }
        binding.btnInstallNow.setOnClickListener { startInstall() }
        binding.btnRefreshRecent.setOnClickListener { loadRecentPackages() }
        binding.btnOpenInstalled.setOnClickListener {
            val pkg = installedPkgName ?: return@setOnClickListener
            val launch = requireContext().packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) startActivity(launch)
        }

        observeInstallStatus()
        updatePermissionBanner()
        loadRecentPackages()

        // If opened via MainActivity from a VIEW intent or ReceiveActivity
        arguments?.getString(ARG_FILE_PATH)?.let { path ->
            val f = File(path)
            if (f.exists()) inspectFile(f)
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionBanner()
        loadRecentPackages()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    fun inspectUriExternally(uri: Uri) {
        if (_binding != null) importAndInspectUri(uri)
    }

    fun inspectFileExternally(file: File) {
        if (_binding != null && file.exists()) inspectFile(file)
    }

    private fun updatePermissionBanner() {
        val ctx = context ?: return
        val allowed = UniversalPackageInstaller.canRequestInstalls(ctx)
        _binding?.unknownSourcesBanner?.visibility = if (allowed) View.GONE else View.VISIBLE
    }

    private fun openUnknownSourcesSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ctx = requireContext()
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${ctx.packageName}")
            }
            runCatching { startActivity(intent) }
        }
    }

    private fun importAndInspectUri(uri: Uri) {
        val ctx = context ?: return
        binding.packageCard.visibility = View.VISIBLE
        binding.tvPkgName.setText(R.string.loading_items)
        binding.tvPkgDetails.text = ""
        binding.btnInstallNow.isEnabled = false
        binding.tvInstallStatus.visibility = View.GONE
        binding.btnOpenInstalled.visibility = View.GONE

        viewLifecycleOwner.lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { FormatUtils.copyUriToCache(ctx, uri) }
            if (file == null) {
                if (_binding != null) {
                    binding.tvPkgName.setText(R.string.err_invalid_bundle)
                }
                return@launch
            }
            inspectFile(file)
        }
    }

    private fun inspectFile(file: File) {
        val ctx = context ?: return
        InstallStatusBus.reset()
        binding.packageCard.visibility = View.VISIBLE
        binding.tvInstallStatus.visibility = View.GONE
        binding.btnOpenInstalled.visibility = View.GONE
        binding.tvPkgName.text = file.name
        binding.tvPkgDetails.setText(R.string.loading_items)
        binding.btnInstallNow.isEnabled = false

        viewLifecycleOwner.lifecycleScope.launch {
            val meta = withContext(Dispatchers.IO) {
                runCatching { UniversalPackageInstaller.inspectWithPm(ctx, file) }.getOrNull()
            }
            if (_binding == null) return@launch
            if (meta == null || meta.apkEntries.isEmpty()) {
                selectedFile = null
                selectedMeta = null
                binding.tvPkgDetails.setText(R.string.err_invalid_bundle)
                binding.tvAbiNote.visibility = View.GONE
                binding.btnInstallNow.isEnabled = false
                return@launch
            }

            selectedFile = file
            selectedMeta = meta
            binding.tvPkgName.text = meta.displayName
            binding.tvPkgDetails.text = getString(
                R.string.package_details_format,
                meta.packageName ?: "-",
                meta.versionName ?: "-",
                meta.apkEntries.size,
                FormatUtils.formatSize(meta.totalSizeBytes),
                meta.obbEntries.size
            )
            if (!meta.selectedAbi.isNullOrBlank()) {
                binding.tvAbiNote.visibility = View.VISIBLE
                binding.tvAbiNote.text = getString(R.string.abi_filter_note, meta.selectedAbi)
            } else {
                binding.tvAbiNote.visibility = View.GONE
            }
            binding.btnInstallNow.isEnabled = true
        }
    }

    private fun startInstall() {
        val ctx = context ?: return
        if (!UniversalPackageInstaller.canRequestInstalls(ctx)) {
            openUnknownSourcesSettings()
            return
        }
        val file = selectedFile ?: return
        val meta = selectedMeta ?: return

        binding.btnInstallNow.isEnabled = false
        binding.tvInstallStatus.visibility = View.VISIBLE
        binding.tvInstallStatus.setTextColor(ContextCompat.getColor(ctx, R.color.accent))
        binding.tvInstallStatus.setText(R.string.installing)
        binding.btnOpenInstalled.visibility = View.GONE
        InstallStatusBus.emit(InstallEvent.Progress(getString(R.string.installing)))

        viewLifecycleOwner.lifecycleScope.launch {
            val prep = withContext(Dispatchers.IO) {
                runCatching { UniversalPackageInstaller.installBundle(ctx, file, meta) }
            }
            if (_binding == null) return@launch
            prep.onSuccess { res ->
                val notes = buildList {
                    add(getString(R.string.installing))
                    if (res.obbExtractedCount > 0) add(getString(R.string.obb_extracted_note, res.obbExtractedCount))
                    if (res.obbRestricted) add(getString(R.string.obb_restricted_note))
                }
                binding.tvInstallStatus.text = notes.joinToString("\n")
            }.onFailure { err ->
                binding.btnInstallNow.isEnabled = true
                binding.tvInstallStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_off))
                binding.tvInstallStatus.text = getString(R.string.err_install_generic, err.message ?: "unknown")
            }
        }
    }

    private fun observeInstallStatus() {
        viewLifecycleOwner.lifecycleScope.launch {
            InstallStatusBus.events.collectLatest { event ->
                val b = _binding ?: return@collectLatest
                val ctx = context ?: return@collectLatest
                when (event) {
                    is InstallEvent.Idle -> Unit
                    is InstallEvent.Progress -> Unit
                    is InstallEvent.Success -> {
                        b.btnInstallNow.isEnabled = true
                        b.tvInstallStatus.visibility = View.VISIBLE
                        b.tvInstallStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_on))
                        b.tvInstallStatus.setText(R.string.install_success)
                        installedPkgName = event.packageName ?: selectedMeta?.packageName
                        val launchable = installedPkgName?.let { ctx.packageManager.getLaunchIntentForPackage(it) } != null
                        b.btnOpenInstalled.visibility = if (launchable) View.VISIBLE else View.GONE
                    }
                    is InstallEvent.Failure -> {
                        b.btnInstallNow.isEnabled = true
                        b.tvInstallStatus.visibility = View.VISIBLE
                        b.tvInstallStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_off))
                        b.tvInstallStatus.text = UniversalPackageInstaller.formatInstallError(
                            ctx, event.statusCode, event.rawMessage
                        )
                    }
                }
            }
        }
    }

    private fun loadRecentPackages() {
        val b = _binding ?: return
        val ctx = context ?: return
        val container = b.recentPackagesContainer
        container.removeAllViews()

        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val folders = listOf(
            File(downloads, "AnyNetFTP"),
            File(downloads, "Quick Share"),
            File(downloads, "Nearby Share"),
            downloads
        )
        val found = folders
            .filter { it.exists() && it.isDirectory }
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && PackageBundleParser.isInstallableFileName(it.name) }
            .distinctBy { it.canonicalPath }
            .sortedByDescending { it.lastModified() }
            .take(15)

        if (found.isEmpty()) {
            val tv = TextView(ctx).apply {
                setText(R.string.no_recent_packages)
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                textSize = 13f
                setPadding(4, 12, 4, 12)
            }
            container.addView(tv)
            return
        }

        val dp = resources.displayMetrics.density
        for (file in found) {
            val card = MaterialCardView(ctx).apply {
                radius = 12 * dp
                setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.bg_surface))
                strokeColor = ContextCompat.getColor(ctx, R.color.border_subtle)
                strokeWidth = (1 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            }

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                gravity = android.view.Gravity.CENTER_VERTICAL
            }

            val infoCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(ctx).apply {
                text = file.name
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            infoCol.addView(TextView(ctx).apply {
                text = FormatUtils.formatSize(file.length())
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                textSize = 12f
            })

            val btn = MaterialButton(ctx).apply {
                setText(R.string.install_item)
                setOnClickListener { inspectFile(file) }
            }
            row.addView(infoCol)
            row.addView(btn)
            card.addView(row)
            container.addView(card)
        }
    }

    companion object {
        const val ARG_FILE_PATH = "file_path"
    }
}
