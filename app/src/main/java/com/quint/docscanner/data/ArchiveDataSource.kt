package com.quint.docscanner.data

import android.net.Uri
import kotlinx.coroutines.flow.Flow

interface ArchiveDataSource {
    val archiveRootUri: Flow<Uri?>

    suspend fun selectArchiveRoot(uri: Uri)
    /** Null if the storage provider does not name the archive. */
    suspend fun rootName(rootUri: Uri): String?
    suspend fun listFolders(rootUri: Uri): Listing<ArchiveFolder>
    suspend fun createFolder(rootUri: Uri, requestedName: String): ArchiveFolder
    suspend fun updateFolderColor(rootUri: Uri, folder: ArchiveFolder, color: FolderColor)
    suspend fun listDocuments(rootUri: Uri, folder: ArchiveFolder): Listing<ArchiveDocument>
    suspend fun savePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        requestedName: String,
        details: DocumentDetails
    ): String

    /**
     * Returns the name the document has then. After a [DocumentChangedException] the archive has to
     * be loaded again; after any other failure the document is as it was.
     */
    suspend fun renameDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument,
        requestedName: String
    ): String

    suspend fun deleteDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument
    )

    /** Replaces all three details, so an empty one is cleared. The file keeps its name. */
    suspend fun updateDocumentDetails(
        rootUri: Uri,
        document: ArchiveDocument,
        details: DocumentDetails
    )

    /** Deletes the details of all other documents, so call it only if every [Listing] was complete. */
    /** The documents whose details are stored. Ask before listing the archive for [reconcileArchive]. */
    suspend fun knownDocumentIds(rootUri: Uri): Set<Long>

    /**
     * Deletes the details of documents that are gone. Only [knownBefore] can be: a document that a
     * backup has restored since the listing began is not in [existingDocumentUris] either.
     */
    suspend fun reconcileArchive(rootUri: Uri, existingDocumentUris: Set<String>, knownBefore: Set<Long>)
}
