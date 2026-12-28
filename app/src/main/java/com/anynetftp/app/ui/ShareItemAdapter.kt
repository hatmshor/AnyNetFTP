package com.anynetftp.app.ui

import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.anynetftp.app.R
import com.anynetftp.app.databinding.ItemShareEntryBinding
import com.anynetftp.app.share.ShareCategory
import com.anynetftp.app.share.ShareItem
import com.anynetftp.app.share.ShareQueue
import com.anynetftp.app.util.FormatUtils

class ShareItemAdapter(
    private val onToggle: (ShareItem) -> Unit
) : RecyclerView.Adapter<ShareItemAdapter.ViewHolder>() {

    private var items: List<ShareItem> = emptyList()
    private val iconCache = mutableMapOf<String, Drawable?>()

    fun submitList(newItems: List<ShareItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemShareEntryBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemShareEntryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ShareItem) {
            val ctx = binding.root.context
            binding.tvTitle.text = item.displayName

            val extra = if (item.category == ShareCategory.APP && !item.versionName.isNullOrBlank()) {
                "v${item.versionName} • "
            } else ""
            binding.tvSubtitle.text = if (item.isFolder) {
                ctx.getString(R.string.folder_summary_format, item.folderFileCount, FormatUtils.formatSize(item.sizeBytes))
            } else {
                "$extra${FormatUtils.formatSize(item.sizeBytes)}"
            }

            when {
                item.isFolder -> {
                    binding.tvBadge.visibility = View.VISIBLE
                    binding.tvBadge.setText(R.string.folder_badge)
                }
                item.isSplitBundle -> {
                    binding.tvBadge.visibility = View.VISIBLE
                    binding.tvBadge.setText(R.string.split_apk_badge)
                }
                else -> binding.tvBadge.visibility = View.GONE
            }

            val selected = ShareQueue.isSelected(item.id)
            binding.cbSelect.isChecked = selected
            binding.cardRoot.strokeColor = ContextCompat.getColor(
                ctx, if (selected) R.color.accent else R.color.border_subtle
            )

            // Bind thumbnail / app icon safely
            when (item.category) {
                ShareCategory.APP -> {
                    val pkg = item.packageName
                    if (pkg != null) {
                        val cached = if (iconCache.containsKey(pkg)) iconCache[pkg] else {
                            runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()
                                .also { iconCache[pkg] = it }
                        }
                        if (cached != null) {
                            binding.ivThumb.setPadding(0, 0, 0, 0)
                            binding.ivThumb.setImageDrawable(cached)
                        } else {
                            binding.ivThumb.setImageResource(R.drawable.ic_apps)
                        }
                    } else {
                        binding.ivThumb.setImageResource(R.drawable.ic_apps)
                    }
                }
                ShareCategory.IMAGE -> {
                    if (item.contentUri != null) {
                        binding.ivThumb.setPadding(0, 0, 0, 0)
                        binding.ivThumb.setImageURI(item.contentUri)
                    } else {
                        binding.ivThumb.setImageResource(R.drawable.ic_image)
                    }
                }
                ShareCategory.VIDEO -> binding.ivThumb.setImageResource(R.drawable.ic_video)
                ShareCategory.AUDIO -> binding.ivThumb.setImageResource(R.drawable.ic_audio)
                ShareCategory.FILE -> binding.ivThumb.setImageResource(R.drawable.ic_file)
                ShareCategory.FOLDER -> binding.ivThumb.setImageResource(R.drawable.ic_folder)
            }

            binding.cardRoot.setOnClickListener {
                onToggle(item)
                val nowSelected = ShareQueue.isSelected(item.id)
                binding.cbSelect.isChecked = nowSelected
                binding.cardRoot.strokeColor = ContextCompat.getColor(
                    ctx, if (nowSelected) R.color.accent else R.color.border_subtle
                )
            }
        }
    }
}
