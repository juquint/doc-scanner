package com.quint.docscanner

import android.os.Bundle
import androidx.core.net.toUri
import androidx.core.os.BundleCompat
import androidx.core.os.bundleOf
import com.quint.docscanner.data.ArchiveDocument
import java.util.UUID

/** The document in the viewer. */
data class OpenDocument(
    val document: ArchiveDocument,
    /** Where the viewer begins, counted from 1. */
    val firstPage: Int,
    /** Stays the same while the document is open, even if it is renamed. */
    val id: String = UUID.randomUUID().toString()
) {
    /** Whether this is [other], perhaps as it was before or after a change. */
    fun shows(other: ArchiveDocument): Boolean =
        other.uri == document.uri || other.metadataId != null && other.metadataId == document.metadataId

    /** The same document as it is in [documents] now, after a rename for example, or as it was if it is not there. */
    fun updatedFrom(documents: List<ArchiveDocument>): OpenDocument {
        val current = documents.find { it.metadataId != null && it.metadataId == document.metadataId }
            ?: documents.find { it.uri == document.uri }
        return if (current == null) this else copy(document = current)
    }

    /** Only what is needed to show it again after Android has ended the app. The rest comes from the archive. */
    fun toBundle(): Bundle = bundleOf(
        URI to document.uri.toString(),
        NAME to document.name,
        FOLDER to document.folderName,
        METADATA_ID to document.metadataId,
        FIRST_PAGE to firstPage,
        ID to id
    )

    companion object {
        private const val URI = "uri"
        private const val NAME = "name"
        private const val FOLDER = "folder"
        private const val METADATA_ID = "metadata_id"
        private const val FIRST_PAGE = "first_page"
        private const val ID = "id"

        /** Null if [bundle] is empty, because no document was open. */
        fun fromBundle(bundle: Bundle) = if (bundle.isEmpty) null else OpenDocument(
            document = ArchiveDocument(
                name = bundle.getString(NAME).orEmpty(),
                uri = bundle.getString(URI).orEmpty().toUri(),
                lastModified = 0L,
                folderName = bundle.getString(FOLDER),
                metadataId = BundleCompat.getSerializable(bundle, METADATA_ID, Long::class.javaObjectType)
            ),
            firstPage = bundle.getInt(FIRST_PAGE),
            id = bundle.getString(ID).orEmpty()
        )
    }
}
