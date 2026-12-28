package com.anynetftp.app.share

import android.net.Uri

enum class ShareCategory {
    APP,
    IMAGE,
    VIDEO,
    AUDIO,
    FILE,
    FOLDER
}

data class ShareItem(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val category: ShareCategory,
    val localPath: String? = null,
    val contentUri: Uri? = null,
    val packageName: String? = null,
    val versionName: String? = null,
    val splitPaths: List<String> = emptyList(),
    val isSelfApp: Boolean = false,
    val isFolder: Boolean = false,
    val folderFileCount: Int = 0
) {
    val isSplitBundle: Boolean get() = splitPaths.isNotEmpty()
}
