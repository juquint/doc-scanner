package com.quint.docscanner.data

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

interface ArchiveDataSource {
    val archiveRootUri: Flow<Uri?>

    suspend fun selectArchiveRoot(uri: Uri)
    /** Null if the storage provider does not name the archive. */
    suspend fun rootName(rootUri: Uri): String?
    suspend fun listFolders(rootUri: Uri): List<ArchiveFolder>
    suspend fun createFolder(rootUri: Uri, requestedName: String): ArchiveFolder
    suspend fun updateFolderColor(rootUri: Uri, folder: ArchiveFolder, color: FolderColor)
    suspend fun listDocuments(rootUri: Uri, folder: ArchiveFolder): List<ArchiveDocument>
    suspend fun savePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        requestedName: String,
        documentDate: LocalDate?
    ): String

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

    suspend fun updateDocumentDate(
        rootUri: Uri,
        document: ArchiveDocument,
        documentDate: LocalDate?
    )

    suspend fun reconcileArchive(rootUri: Uri, existingDocumentUris: Set<String>)
}
