package com.quint.docscanner.data

import android.net.Uri
import androidx.annotation.StringRes
import com.quint.docscanner.R
import java.time.LocalDate

/** What the storage provider lists. If it is not complete, more entries follow on a later load. */
data class Listing<T>(val entries: List<T>, val isComplete: Boolean)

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
    PINK(R.string.color_pink);

    companion object {
        /** The colour stored as [name], or the default for a folder without a known one. */
        fun of(name: String?): FolderColor = entries.find { it.name == name } ?: BLUE
    }
}

/** What the user says about a document. Null stands for parts that are empty. */
data class DocumentDetails(
    val date: LocalDate? = null,
    val kind: String? = null,
    val sender: String? = null
) {
    companion object {
        /** From the text in the fields, which is kept as entered except for spaces around it. */
        fun fromFields(date: LocalDate?, kind: String, sender: String) =
            DocumentDetails(date, kind.trim().ifEmpty { null }, sender.trim().ifEmpty { null })
    }
}

data class ArchiveDocument(
    val name: String,
    val uri: Uri,
    val lastModified: Long,
    val folderName: String? = null,
    val metadataId: Long? = null,
    val documentDate: LocalDate? = null,
    val kind: String? = null,
    val sender: String? = null,
    val createdAt: Long? = null,
    val updatedAt: Long? = null
)

/**
 * Where a scan is after saving. [isElsewhere] if an earlier try had saved it already, under another name
 * or folder than asked for now.
 */
data class SavedScan(val name: String, val folderName: String, val isElsewhere: Boolean)
