package com.quint.docscanner.data

import android.net.Uri
import androidx.annotation.StringRes
import com.quint.docscanner.R
import java.time.LocalDate

data class ArchiveFolder(
    val name: String,
    val color: FolderColor = FolderColor.BLUE
)

enum class FolderColor(@param:StringRes val label: Int) {
    BLUE(R.string.color_blue),
    TEAL(R.string.color_teal),
    GREEN(R.string.color_green),
    YELLOW(R.string.color_yellow),
    ORANGE(R.string.color_orange),
    RED(R.string.color_red),
    PURPLE(R.string.color_purple),
    PINK(R.string.color_pink)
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
