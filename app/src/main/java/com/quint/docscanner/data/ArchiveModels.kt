package com.quint.docscanner.data

import android.net.Uri
import java.time.LocalDate

data class ArchiveFolder(
    val name: String,
    val color: FolderColor = FolderColor.BLUE
)

enum class FolderColor(val label: String) {
    BLUE("Blue"),
    TEAL("Teal"),
    GREEN("Green"),
    YELLOW("Yellow"),
    ORANGE("Orange"),
    RED("Red"),
    PURPLE("Purple"),
    PINK("Pink")
}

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
