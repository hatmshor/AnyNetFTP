package com.anynetftp.app.ui

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.anynetftp.app.R
import com.anynetftp.app.databinding.FragmentShareBinding
import com.anynetftp.app.share.ApkBundleExporter
import com.anynetftp.app.share.ShareCategory
import com.anynetftp.app.share.ShareItem
import com.anynetftp.app.share.ShareQueue
import com.anynetftp.app.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class ShareFragment : Fragment() {

    private var _binding: FragmentShareBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: ShareItemAdapter
    private var currentCategory: ShareCategory = ShareCategory.APP
    private var cachedApps: List<ShareItem> = emptyList()
    private val pickedFiles = mutableListOf<ShareItem>()

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { loadCurrentCategory() }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val ctx = requireContext()
            val added = uris.map { uri ->
                val name = FormatUtils.getUriDisplayName(ctx, uri)
                val size = FormatUtils.getUriSize(ctx, uri)
                val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
                ShareItem(
                    id = "uri:$uri",
                    displayName = name,
                    fileName = name,
                    sizeBytes = size,
                    mimeType = mime,
                    category = ShareCategory.FILE,
                    contentUri = uri
                )
            }
            pickedFiles.addAll(added.filter { nf -> pickedFiles.none { it.id == nf.id } })
            ShareQueue.addAll(added)
            if (currentCategory == ShareCategory.FILE) {
                renderList(pickedFiles)
            }
        }
    }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            val ctx = requireContext()
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            binding.progressLoading.visibility = View.VISIBLE
            viewLifecycleOwner.lifecycleScope.launch {
                val stats = withContext(Dispatchers.IO) {
                    com.anynetftp.app.share.FolderBundleExporter.inspectTreeUri(ctx, treeUri)
                }
                if (_binding == null) return@launch
                binding.progressLoading.visibility = View.GONE
                val zipName = "${com.anynetftp.app.share.FolderBundleExporter.sanitize(stats.name)}.zip"
                val folderItem = ShareItem(
                    id = "folder:$treeUri",
                    displayName = stats.name,
                    fileName = zipName,
                    sizeBytes = stats.totalSizeBytes,
                    mimeType = "application/zip",
                    category = ShareCategory.FOLDER,
                    contentUri = treeUri,
                    isFolder = true,
                    folderFileCount = stats.fileCount
                )
                if (pickedFiles.none { it.id == folderItem.id }) {
                    pickedFiles.add(folderItem)
                }
                ShareQueue.addAll(listOf(folderItem))
                if (currentCategory == ShareCategory.FILE) {
                    renderList(pickedFiles)
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentShareBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = ShareItemAdapter { item -> ShareQueue.toggle(item) }
        binding.rvItems.layoutManager = LinearLayoutManager(requireContext())
        binding.rvItems.adapter = adapter

        setupListeners()
        observeQueue()
        loadCurrentCategory()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun setupListeners() {
        binding.btnQuickReceive.setOnClickListener {
            startActivity(Intent(requireContext(), ReceiveActivity::class.java))
        }

        binding.btnShareSelfApp.setOnClickListener {
            val selfItem = ApkBundleExporter.getSelfAppShareItem(requireContext())
            ShareQueue.setSingle(selfItem)
            startActivity(Intent(requireContext(), ShareSessionActivity::class.java))
        }

        binding.btnSendSelected.setOnClickListener {
            if (ShareQueue.items.value.isNotEmpty()) {
                startActivity(Intent(requireContext(), ShareSessionActivity::class.java))
            }
        }

        binding.btnClearSelection.setOnClickListener {
            ShareQueue.clear()
            adapter.notifyDataSetChanged()
        }

        binding.btnPickFiles.setOnClickListener {
            filePickerLauncher.launch(arrayOf("*/*"))
        }

        binding.btnPickFolder.setOnClickListener {
            folderPickerLauncher.launch(null)
        }

        binding.btnGrantMedia.setOnClickListener {
            requestMediaPermissionsForCategory(currentCategory)
        }

        binding.chipGroupCategories.setOnCheckedStateChangeListener { _, checkedIds ->
            val checked = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            currentCategory = when (checked) {
                R.id.chipApps -> ShareCategory.APP
                R.id.chipImages -> ShareCategory.IMAGE
                R.id.chipVideos -> ShareCategory.VIDEO
                R.id.chipAudio -> ShareCategory.AUDIO
                R.id.chipFiles -> ShareCategory.FILE
                else -> ShareCategory.APP
            }
            binding.appsFilterRow.visibility = if (currentCategory == ShareCategory.APP) View.VISIBLE else View.GONE
            binding.filesActionsRow.visibility = if (currentCategory == ShareCategory.FILE) View.VISIBLE else View.GONE
            loadCurrentCategory()
        }

        binding.switchSystemApps.setOnCheckedChangeListener { _, _ ->
            if (currentCategory == ShareCategory.APP) loadApps()
        }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (currentCategory == ShareCategory.APP) {
                    filterAndRenderApps(s?.toString().orEmpty())
                }
            }
        })
    }

    private fun observeQueue() {
        viewLifecycleOwner.lifecycleScope.launch {
            ShareQueue.items.collectLatest { items ->
                val b = _binding ?: return@collectLatest
                if (items.isEmpty()) {
                    b.selectionBar.visibility = View.GONE
                } else {
                    b.selectionBar.visibility = View.VISIBLE
                    val total = FormatUtils.formatSize(items.sumOf { it.sizeBytes })
                    b.tvSelectedSummary.text = getString(R.string.selected_summary, items.size, total)
                }
            }
        }
    }

    private fun loadCurrentCategory() {
        when (currentCategory) {
            ShareCategory.APP -> loadApps()
            ShareCategory.IMAGE, ShareCategory.VIDEO, ShareCategory.AUDIO -> loadMedia(currentCategory)
            ShareCategory.FILE, ShareCategory.FOLDER -> renderList(pickedFiles)
        }
    }

    private fun loadApps() {
        val ctx = context ?: return
        val showSystem = binding.switchSystemApps.isChecked
        binding.progressLoading.visibility = View.VISIBLE
        binding.emptyState.visibility = View.GONE

        viewLifecycleOwner.lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) {
                val pm = ctx.packageManager
                val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledPackages(0)
                }

                packages.mapNotNull { pkgInfo ->
                    val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
                    val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    if (isSystem && !showSystem) return@mapNotNull null

                    val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(pkgInfo.packageName)
                    val baseFile = File(appInfo.sourceDir)
                    val splits = appInfo.splitSourceDirs?.toList().orEmpty().filter { File(it).exists() }
                    val totalSize = baseFile.length() + splits.sumOf { File(it).length() }
                    val ext = if (splits.isNotEmpty()) "apks" else "apk"
                    val safeName = label.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { pkgInfo.packageName }

                    ShareItem(
                        id = "app:${pkgInfo.packageName}",
                        displayName = label,
                        fileName = "${safeName}_v${pkgInfo.versionName ?: "1"}.$ext",
                        sizeBytes = totalSize,
                        mimeType = if (splits.isNotEmpty()) "application/zip" else "application/vnd.android.package-archive",
                        category = ShareCategory.APP,
                        localPath = baseFile.absolutePath,
                        packageName = pkgInfo.packageName,
                        versionName = pkgInfo.versionName,
                        splitPaths = splits
                    )
                }.sortedBy { it.displayName.lowercase(Locale.ROOT) }
            }

            if (_binding == null) return@launch
            cachedApps = apps
            binding.progressLoading.visibility = View.GONE
            filterAndRenderApps(binding.etSearch.text?.toString().orEmpty())
        }
    }

    private fun filterAndRenderApps(query: String) {
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = if (q.isEmpty()) cachedApps else {
            cachedApps.filter {
                it.displayName.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.orEmpty().lowercase(Locale.ROOT).contains(q)
            }
        }
        renderList(filtered)
    }

    private fun hasMediaPermission(category: ShareCategory): Boolean {
        val ctx = context ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val perm = when (category) {
                ShareCategory.IMAGE -> Manifest.permission.READ_MEDIA_IMAGES
                ShareCategory.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                ShareCategory.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
                else -> return true
            }
            ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestMediaPermissionsForCategory(category: ShareCategory) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            when (category) {
                ShareCategory.IMAGE -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
                ShareCategory.VIDEO -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
                ShareCategory.AUDIO -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
                else -> emptyArray()
            }
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (perms.isNotEmpty()) mediaPermissionLauncher.launch(perms)
    }

    private fun loadMedia(category: ShareCategory) {
        val ctx = context ?: return
        if (!hasMediaPermission(category)) {
            adapter.submitList(emptyList())
            binding.progressLoading.visibility = View.GONE
            binding.emptyState.visibility = View.VISIBLE
            binding.tvEmptyText.setText(R.string.permission_media_needed)
            binding.btnGrantMedia.visibility = View.VISIBLE
            return
        }

        binding.progressLoading.visibility = View.VISIBLE
        binding.emptyState.visibility = View.GONE
        binding.btnGrantMedia.visibility = View.GONE

        viewLifecycleOwner.lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) {
                val (uri, defaultMime) = when (category) {
                    ShareCategory.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "image/*"
                    ShareCategory.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "video/*"
                    else -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "audio/*"
                }
                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.MIME_TYPE
                )
                val out = mutableListOf<ShareItem>()
                runCatching {
                    ctx.contentResolver.query(
                        uri, projection, null, null,
                        "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                        val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                        var count = 0
                        while (cursor.moveToNext() && count < 250) {
                            val id = cursor.getLong(idCol)
                            val name = cursor.getString(nameCol) ?: "media_$id"
                            val size = cursor.getLong(sizeCol)
                            val mime = cursor.getString(mimeCol) ?: defaultMime
                            val contentUri = ContentUris.withAppendedId(uri, id)
                            out.add(
                                ShareItem(
                                    id = "media:$category:$id",
                                    displayName = name,
                                    fileName = name,
                                    sizeBytes = size,
                                    mimeType = mime,
                                    category = category,
                                    contentUri = contentUri
                                )
                            )
                            count++
                        }
                    }
                }
                out
            }
            if (_binding == null) return@launch
            binding.progressLoading.visibility = View.GONE
            renderList(list)
        }
    }

    private fun renderList(list: List<ShareItem>) {
        adapter.submitList(list)
        binding.btnGrantMedia.visibility = View.GONE
        if (list.isEmpty()) {
            binding.emptyState.visibility = View.VISIBLE
            binding.tvEmptyText.setText(R.string.no_items_found)
        } else {
            binding.emptyState.visibility = View.GONE
        }
    }
}
