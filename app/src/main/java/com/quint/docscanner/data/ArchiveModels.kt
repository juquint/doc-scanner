package com.quint.docscanner.data

import android.net.Uri
import java.time.LocalDate

data class ArchiveFolder(
    val name: String
)

data class ArchiveDocument(
    val name: String,
    val uri: Uri,
    val lastModified: Long,
    val folderName: String? = null,
    val metadataId: Long? = null,
    val documentDate: LocalDate? = null,
    val createdAt: Long? = null,
    val updatedAt: Long? = null
)
