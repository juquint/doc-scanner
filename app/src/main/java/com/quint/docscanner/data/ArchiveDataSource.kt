package com.quint.docscanner.data

import android.net.Uri
import kotlinx.coroutines.flow.Flow

/** What has become of a scan while Android had ended the app. */
enum class ScanFate {
    UNSAVED,

    /** Saving it was still going on when the user left the app. */
    SAVED,

    /** Its file cannot be read any more, for example because Android has cleared the cache. */
    GONE
}

interface ArchiveDataSource {
    val archiveRootUri: Flow<Uri?>

    suspend fun selectArchiveRoot(uri: Uri)
    /** Null if the storage provider does not name the archive. */
    suspend fun rootName(rootUri: Uri): String?
    suspend fun listFolders(rootUri: Uri): Listing<ArchiveFolder>

    /**
     * Returns the folder with the name the storage has given it. Leaves one that exists as it is and
     * fails with a [FolderExistsException]. After a [FolderUnconfirmedException], pass its attempt as
     * [earlierAttempt], so that the folder is recognised if that attempt has created it after all.
     */
    suspend fun createFolder(
        rootUri: Uri,
        requestedName: String,
        color: FolderColor = FolderColor.BLUE,
        earlierAttempt: FolderAttempt? = null
    ): ArchiveFolder
    suspend fun updateFolderColor(rootUri: Uri, folder: ArchiveFolder, color: FolderColor)

    /** The name of the folder that [savePdf] last saved to in this archive. It may be gone since. Never fails. */
    suspend fun lastScanFolder(rootUri: Uri): String?

    /** What has become of a scan that was not saved yet when Android ended the app. Never fails. */
    suspend fun fateOfScan(sourceUri: Uri): ScanFate
    suspend fun listDocuments(rootUri: Uri, folder: ArchiveFolder): Listing<ArchiveDocument>
    suspend fun savePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        requestedName: String,
        details: DocumentDetails
    ): SavedScan

    /**
     * Has the text of the documents that still need it read in the background. Never fails, because
     * nothing the user asks for depends on it.
     */
    suspend fun readUnreadDocuments(rootUri: Uri)

    /** Counts the documents that the app knows of, so none before an archive was first loaded. */
    fun readingProgress(rootUri: Uri): Flow<ReadingProgress>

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

    /**
     * Has the storage move the document to [target] under the same name. After a [DocumentChangedException]
     * the archive has to be loaded again; after any other failure the document is where it was.
     */
    suspend fun moveDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument,
        target: ArchiveFolder
    )

    /**
     * Takes the details of a document to its new folder if a move was interrupted before. Call it before
     * each load, which could take them for those of a deleted document, and before anything else that puts
     * a PDF into the archive. If it fails, do neither. [savePdf], [renameDocument] and [moveDocument] do it
     * themselves.
     */
    suspend fun settleMove(rootUri: Uri)

    /**
     * After a [ChangeUnconfirmedException] it is not certain whether the document is gone, and the archive
     * has to be loaded again. After any other [ArchiveException] this has deleted nothing.
     */
    suspend fun deleteDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument
    )

    /** Stores each detail that differs from the one in [document], so an empty one is cleared. The file keeps its name. */
    suspend fun updateDocumentDetails(
        rootUri: Uri,
        document: ArchiveDocument,
        details: DocumentDetails
    )

    /** The documents whose details are stored. Ask before listing the archive for [reconcileArchive]. */
    suspend fun knownDocumentIds(rootUri: Uri): Set<Long>

    /**
     * Deletes the details of all other documents in [knownBefore], so call it only if every [Listing]
     * was complete. A document that a backup has restored since the listing began is not in
     * [existingDocumentUris] either, but is not gone.
     */
    suspend fun reconcileArchive(rootUri: Uri, existingDocumentUris: Set<String>, knownBefore: Set<Long>)
}
