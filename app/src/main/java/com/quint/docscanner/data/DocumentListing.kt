package com.quint.docscanner.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException

/** A file or folder as the storage provider lists it. */
internal data class ListedDocument(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    /** Null if the storage provider does not know it. */
    val lastModified: Long?
) {
    val isDirectory get() = mimeType == Document.MIME_TYPE_DIR
}

/**
 * Lists what is directly in [folder], a document in a tree the user has picked.
 *
 * `DocumentFile.listFiles()` returns an empty or shortened list when the query fails, and its
 * entries lose their name and type when a later query fails. This throws instead, so that a
 * document missing from a complete listing is really gone.
 */
internal fun ContentResolver.listDocumentsIn(folder: Uri): Listing<ListedDocument> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(
        folder,
        DocumentsContract.getDocumentId(folder)
    )
    val cursor = query(children, LISTED_COLUMNS, null, null, null)
        ?: throw IOException("The storage provider returned no listing")
    return cursor.use {
        cursor.extras?.getString(DocumentsContract.EXTRA_ERROR)?.let { throw IOException(it) }
        val documents = buildList {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1)
                val mimeType = cursor.getString(2)
                if (id == null || name == null || mimeType == null) {
                    throw IOException("The storage provider returned an incomplete entry")
                }
                add(
                    ListedDocument(
                        uri = DocumentsContract.buildDocumentUriUsingTree(folder, id),
                        name = name,
                        mimeType = mimeType,
                        lastModified = cursor.getLong(3).takeIf { it > 0L }
                    )
                )
            }
        }
        val isLoading = cursor.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true
        Listing(documents, isComplete = !isLoading)
    }
}

private val LISTED_COLUMNS = arrayOf(
    Document.COLUMN_DOCUMENT_ID,
    Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_MIME_TYPE,
    Document.COLUMN_LAST_MODIFIED
)
