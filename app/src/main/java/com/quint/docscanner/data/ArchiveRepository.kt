package com.quint.docscanner.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import com.quint.docscanner.R
import com.quint.docscanner.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

private val Context.archiveDataStore by preferencesDataStore(name = "archive_settings")

class ArchiveRepository(
    context: Context,
    private val metadataDao: DocumentMetadataDao =
        ArchiveDatabase.getInstance(context).documentMetadataDao(),
    private val folderMetadataDao: FolderMetadataDao =
        ArchiveDatabase.getInstance(context).folderMetadataDao(),
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) : ArchiveDataSource {
    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver

    override val archiveRootUri: Flow<Uri?> = appContext.archiveDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { preferences ->
            preferences[ARCHIVE_ROOT_URI]?.let(Uri::parse)
        }

    override suspend fun selectArchiveRoot(uri: Uri) {
        appContext.archiveDataStore.edit { preferences ->
            preferences[ARCHIVE_ROOT_URI] = uri.toString()
        }
    }

    override suspend fun rootName(rootUri: Uri): String? = withContext(Dispatchers.IO) {
        root(rootUri).name
    }

    override suspend fun listFolders(rootUri: Uri): List<ArchiveFolder> = withContext(Dispatchers.IO) {
        val colors = folderMetadataDao.listForArchive(rootUri.toString())
            .associate { it.folderName to it.color.toFolderColor() }
        root(rootUri)
            .listFiles()
            .asSequence()
            .filter(DocumentFile::isDirectory)
            .mapNotNull { folder ->
                folder.name?.let { name -> ArchiveFolder(name, colors[name] ?: FolderColor.BLUE) }
            }
            .sortedBy { folder -> folder.name.lowercase() }
            .toList()
    }

    override suspend fun createFolder(rootUri: Uri, requestedName: String): ArchiveFolder =
        withContext(Dispatchers.IO) {
            val name = requestedName.trim()
            if (name.isEmpty()) throw ArchiveException(R.string.cause_folder_name_empty)
            if ('/' in name || '\\' in name) throw ArchiveException(R.string.cause_folder_name_slash)

            val archiveRoot = root(rootUri)
            val existing = archiveRoot.findFile(name)
            if (existing != null) {
                if (!existing.isDirectory) throw ArchiveException(R.string.cause_folder_name_is_document)
                return@withContext ArchiveFolder(name)
            }

            archiveRoot.createDirectory(name) ?: throw ArchiveException(R.string.cause_folder_not_created)
            ArchiveFolder(name)
        }

    override suspend fun updateFolderColor(
        rootUri: Uri,
        folder: ArchiveFolder,
        color: FolderColor
    ) = withContext(Dispatchers.IO) {
        root(rootUri).findFile(folder.name)
            ?: throw ArchiveException(R.string.cause_folder_gone, folder.name)
        folderMetadataDao.upsert(
            FolderMetadataEntity(rootUri.toString(), folder.name, color.name)
        )
    }

    override suspend fun listDocuments(
        rootUri: Uri,
        folder: ArchiveFolder
    ): List<ArchiveDocument> = withContext(Dispatchers.IO) {
        val archiveUri = rootUri.toString()
        resolveFolder(rootUri, folder)
            .listFiles()
            .filter { document ->
                document.isFile &&
                    (document.type == PDF_MIME_TYPE || document.name?.endsWith(".pdf", true) == true)
            }
            .mapNotNull { document ->
                val name = document.name ?: return@mapNotNull null
                val lastModified = document.lastModified().takeIf { it > 0L }
                val metadata = metadataFor(
                    archiveUri = archiveUri,
                    documentUri = document.uri.toString(),
                    name = name,
                    folderName = folder.name,
                    fileLastModifiedAt = lastModified
                )
                metadata.toArchiveDocument(document.uri, lastModified ?: 0L)
            }
            .sortedByDescending(ArchiveDocument::lastModified)
            .toList()
    }

    override suspend fun savePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        requestedName: String,
        details: DocumentDetails
    ): String = withContext(Dispatchers.IO) {
        val fileName = DocumentNamePolicy.normalizePdfName(requestedName)
        val archiveFolder = resolveFolder(rootUri, folder)
        checkNameAvailable(archiveFolder, fileName)
        val destination = archiveFolder.createFile(PDF_MIME_TYPE, fileName)
            ?: throw ArchiveException(R.string.cause_pdf_not_created)

        try {
            contentResolver.openInputStream(sourceUri).use { input ->
                contentResolver.openOutputStream(destination.uri).use { output ->
                    if (input == null) throw ArchiveException(R.string.cause_scan_not_readable)
                    if (output == null) throw ArchiveException(R.string.cause_pdf_not_writable)
                    input.copyTo(output)
                }
            }
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
        val savedName = destination.name ?: fileName
        val now = currentTimeMillis()
        metadataDao.insertReplacing(
            DocumentMetadataEntity(
                archiveUri = rootUri.toString(),
                documentUri = destination.uri.toString(),
                name = savedName,
                folderName = folder.name,
                documentDateEpochDay = details.date?.toEpochDay(),
                createdAt = now,
                createdAtFromFile = false,
                updatedAt = now,
                fileLastModifiedAt = destination.lastModified().takeIf { it > 0L },
                kind = details.kind,
                sender = details.sender
            )
        )
        savedName
    }

    override suspend fun renameDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument,
        requestedName: String
    ): String = withContext(Dispatchers.IO) {
        val fileName = DocumentNamePolicy.normalizePdfName(requestedName)
        if (fileName == document.name) return@withContext document.name
        val archiveFolder = resolveFolder(rootUri, folder)
        checkNameAvailable(archiveFolder, fileName, document.uri)

        val target = DocumentFile.fromSingleUri(appContext, document.uri)
            ?: throw ArchiveException(R.string.cause_document_gone)

        val renamedTarget = if (runCatching { target.renameTo(fileName) }.getOrDefault(false)) {
            target
        } else {
            // Some document providers allow create/read/delete but do not implement native rename.
            // If rename actually succeeded despite reporting failure, the refreshed folder reveals it.
            archiveFolder.listFiles()
                .firstOrNull { it.name.equals(fileName, ignoreCase = true) }
                ?: copyDocumentAndDeleteOriginal(archiveFolder, document.uri, target, fileName)
        }

        val renamedName = renamedTarget.name ?: fileName
        updateMetadataAfterRename(rootUri, folder, document, renamedTarget, renamedName)
        renamedName
    }

    override suspend fun deleteDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument
    ) = withContext(Dispatchers.IO) {
        val archiveFolder = resolveFolder(rootUri, folder)
        val target = archiveFolder.listFiles().firstOrNull { it.uri == document.uri }
            ?: throw ArchiveException(R.string.cause_document_gone)
        if (!target.delete()) throw ArchiveException(R.string.cause_document_not_deleted)
        metadataDao.deleteByUri(rootUri.toString(), document.uri.toString())
    }

    override suspend fun updateDocumentDetails(
        rootUri: Uri,
        document: ArchiveDocument,
        details: DocumentDetails
    ) = withContext(Dispatchers.IO) {
        val existing = metadataDao.findByUri(rootUri.toString(), document.uri.toString())
            ?: throw ArchiveException(R.string.cause_metadata_missing)
        metadataDao.update(
            existing.copy(
                documentDateEpochDay = details.date?.toEpochDay(),
                kind = details.kind,
                sender = details.sender,
                updatedAt = currentTimeMillis()
            )
        )
    }

    override suspend fun reconcileArchive(
        rootUri: Uri,
        existingDocumentUris: Set<String>
    ) = withContext(Dispatchers.IO) {
        metadataDao.listForArchive(rootUri.toString())
            .filterNot { it.documentUri in existingDocumentUris }
            .forEach { metadataDao.deleteById(it.id) }
    }

    private fun root(rootUri: Uri): DocumentFile {
        val permission = contentResolver.persistedUriPermissions.firstOrNull { it.uri == rootUri }
        if (permission?.isReadPermission != true || !permission.isWritePermission) {
            throw ArchiveException(R.string.cause_access_lost)
        }
        val root = DocumentFile.fromTreeUri(appContext, rootUri)
            ?: throw ArchiveException(R.string.cause_archive_gone)
        if (!root.isDirectory) throw ArchiveException(R.string.cause_archive_unavailable)
        return root
    }

    private fun resolveFolder(rootUri: Uri, folder: ArchiveFolder): DocumentFile {
        val result = root(rootUri).findFile(folder.name)
            ?: throw ArchiveException(R.string.cause_folder_gone, folder.name)
        if (!result.isDirectory) throw ArchiveException(R.string.cause_not_a_folder, folder.name)
        return result
    }

    private fun checkNameAvailable(
        folder: DocumentFile,
        fileName: String,
        currentDocumentUri: Uri? = null
    ) {
        val duplicate = folder.listFiles().firstOrNull { candidate ->
            candidate.name.equals(fileName, ignoreCase = true) && candidate.uri != currentDocumentUri
        }
        if (duplicate != null) throw ArchiveException(R.string.cause_name_taken, fileName)
    }

    private fun copyDocumentAndDeleteOriginal(
        folder: DocumentFile,
        sourceUri: Uri,
        source: DocumentFile,
        fileName: String
    ): DocumentFile {
        val destination = folder.createFile(PDF_MIME_TYPE, fileName)
            ?: throw ArchiveException(R.string.cause_rename_unsupported)

        try {
            // Never shown: the exception below replaces these two.
            contentResolver.openInputStream(sourceUri).use { input ->
                contentResolver.openOutputStream(destination.uri).use { output ->
                    requireNotNull(input) { "Could not open the original PDF" }
                    requireNotNull(output) { "Could not open the renamed PDF" }
                    input.copyTo(output)
                }
            }
        } catch (error: Exception) {
            destination.delete()
            throw ArchiveException(UiText(R.string.cause_rename_copy_failed), error)
        }

        if (!source.delete()) {
            destination.delete()
            throw ArchiveException(R.string.cause_rename_original_kept)
        }

        return destination
    }

    private suspend fun metadataFor(
        archiveUri: String,
        documentUri: String,
        name: String,
        folderName: String,
        fileLastModifiedAt: Long?
    ): DocumentMetadataEntity {
        val existing = metadataDao.findByUri(archiveUri, documentUri)
        if (existing != null) {
            val detailsChanged = existing.name != name || existing.folderName != folderName
            val refreshed = existing.copy(
                name = name,
                folderName = folderName,
                updatedAt = if (detailsChanged) currentTimeMillis() else existing.updatedAt,
                fileLastModifiedAt = fileLastModifiedAt
            )
            if (refreshed != existing) metadataDao.update(refreshed)
            return refreshed
        }

        val initialTimestamp = fileLastModifiedAt ?: currentTimeMillis()
        val inserted = DocumentMetadataEntity(
            archiveUri = archiveUri,
            documentUri = documentUri,
            name = name,
            folderName = folderName,
            documentDateEpochDay = null,
            createdAt = initialTimestamp,
            createdAtFromFile = fileLastModifiedAt != null,
            updatedAt = initialTimestamp,
            fileLastModifiedAt = fileLastModifiedAt
        )
        val id = metadataDao.insert(inserted)
        return if (id > 0L) inserted.copy(id = id) else {
            metadataDao.findByUri(archiveUri, documentUri)
                ?: throw ArchiveException(R.string.cause_metadata_not_indexed)
        }
    }

    private suspend fun updateMetadataAfterRename(
        rootUri: Uri,
        folder: ArchiveFolder,
        original: ArchiveDocument,
        renamedTarget: DocumentFile,
        renamedName: String
    ) {
        val archiveUri = rootUri.toString()
        val existing = metadataDao.findByUri(archiveUri, original.uri.toString())
        val now = currentTimeMillis()
        if (existing == null) {
            metadataFor(
                archiveUri,
                renamedTarget.uri.toString(),
                renamedName,
                folder.name,
                renamedTarget.lastModified().takeIf { it > 0L }
            )
            return
        }

        if (renamedTarget.uri != original.uri) {
            metadataDao.updateReplacing(
                existing.copy(
                    documentUri = renamedTarget.uri.toString(),
                    name = renamedName,
                    folderName = folder.name,
                    updatedAt = now,
                    fileLastModifiedAt = renamedTarget.lastModified().takeIf { it > 0L }
                )
            )
        } else {
            metadataDao.update(
                existing.copy(
                    name = renamedName,
                    folderName = folder.name,
                    updatedAt = now,
                    fileLastModifiedAt = renamedTarget.lastModified().takeIf { it > 0L }
                )
            )
        }
    }

    private fun DocumentMetadataEntity.toArchiveDocument(uri: Uri, lastModified: Long) =
        ArchiveDocument(
            name = name,
            uri = uri,
            lastModified = lastModified,
            folderName = folderName,
            metadataId = id,
            documentDate = documentDateEpochDay?.let(LocalDate::ofEpochDay),
            kind = kind,
            sender = sender,
            createdAt = createdAt,
            updatedAt = updatedAt
        )

    private fun String.toFolderColor(): FolderColor =
        runCatching { FolderColor.valueOf(this) }.getOrDefault(FolderColor.BLUE)

    private companion object {
        val ARCHIVE_ROOT_URI = stringPreferencesKey("archive_root_uri")
        const val PDF_MIME_TYPE = "application/pdf"
    }
}
