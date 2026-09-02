package com.quint.docscanner.data

import android.net.Uri

data class ArchiveFolder(
    val name: String
)

data class ArchiveDocument(
    val name: String,
    val uri: Uri,
    val lastModified: Long,
    val folderName: String? = null
)
