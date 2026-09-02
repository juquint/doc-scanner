package com.quint.docscanner.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException

private val Context.archiveDataStore by preferencesDataStore(name = "archive_settings")

class ArchiveRepository(context: Context) : ArchiveDataSource {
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

    override suspend fun rootName(rootUri: Uri): String = withContext(Dispatchers.IO) {
        root(rootUri).name ?: "Selected archive"
    }

    override suspend fun listFolders(rootUri: Uri): List<ArchiveFolder> = withContext(Dispatchers.IO) {
        root(rootUri)
            .listFiles()
            .asSequence()
            .filter(DocumentFile::isDirectory)
            .mapNotNull { folder -> folder.name?.let(::ArchiveFolder) }
            .sortedBy { folder -> folder.name.lowercase() }
            .toList()
    }

    override suspend fun createFolder(rootUri: Uri, requestedName: String): ArchiveFolder =
        withContext(Dispatchers.IO) {
            val name = requestedName.trim()
            require(name.isNotEmpty()) { "Folder name cannot be empty" }
            require('/' !in name && '\\' !in name) { "Folder name cannot contain / or \\" }

            val archiveRoot = root(rootUri)
            val existing = archiveRoot.findFile(name)
            if (existing != null) {
                require(existing.isDirectory) { "A document with that name already exists" }
                return@withContext ArchiveFolder(name)
            }

            checkNotNull(archiveRoot.createDirectory(name)) { "Could not create folder" }
            ArchiveFolder(name)
        }

    override suspend fun listDocuments(
        rootUri: Uri,
        folder: ArchiveFolder
    ): List<ArchiveDocument> = withContext(Dispatchers.IO) {
        resolveFolder(rootUri, folder)
            .listFiles()
            .asSequence()
            .filter { document ->
                document.isFile &&
                    (document.type == PDF_MIME_TYPE || document.name?.endsWith(".pdf", true) == true)
            }
            .mapNotNull { document ->
                document.name?.let { name ->
                    ArchiveDocument(name, document.uri, document.lastModified(), folder.name)
                }
            }
            .sortedByDescending(ArchiveDocument::lastModified)
            .toList()
    }

    override suspend fun savePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        requestedName: String
    ): String = withContext(Dispatchers.IO) {
        val fileName = DocumentNamePolicy.normalizePdfName(requestedName)
        val archiveFolder = resolveFolder(rootUri, folder)
        checkNameAvailable(archiveFolder, fileName)
        val destination = checkNotNull(
            archiveFolder.createFile(PDF_MIME_TYPE, fileName)
        ) { "Could not create the destination PDF" }

        try {
            contentResolver.openInputStream(sourceUri).use { input ->
                contentResolver.openOutputStream(destination.uri).use { output ->
                    requireNotNull(input) { "Could not open scanned PDF" }
                    requireNotNull(output) { "Could not open destination PDF" }
                    input.copyTo(output)
                }
            }
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
        destination.name ?: fileName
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
        checkNotNull(target) { "The document no longer exists" }

        val nativeRenameSucceeded = runCatching { target.renameTo(fileName) }.getOrDefault(false)
        if (nativeRenameSucceeded) return@withContext target.name ?: fileName

        // Some document providers allow create/read/delete but do not implement native rename.
        // If rename actually succeeded despite reporting failure, the refreshed folder reveals it.
        archiveFolder.listFiles()
            .firstOrNull { it.name.equals(fileName, ignoreCase = true) }
            ?.let { renamed -> return@withContext renamed.name ?: fileName }

        copyDocumentAndDeleteOriginal(archiveFolder, document.uri, target, fileName)
    }

    override suspend fun deleteDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument
    ) = withContext(Dispatchers.IO) {
        val archiveFolder = resolveFolder(rootUri, folder)
        val target = archiveFolder.listFiles().firstOrNull { it.uri == document.uri }
        checkNotNull(target) { "The document no longer exists" }
        check(target.delete()) { "The storage provider could not delete the document" }
    }

    private fun root(rootUri: Uri): DocumentFile {
        val permission = contentResolver.persistedUriPermissions.firstOrNull { it.uri == rootUri }
        check(permission?.isReadPermission == true && permission.isWritePermission) {
            "Android no longer grants access to this archive. Select the same directory again"
        }
        val root = DocumentFile.fromTreeUri(appContext, rootUri)
        checkNotNull(root) { "The archive location is no longer available" }
        check(root.isDirectory) { "The selected archive directory is unavailable" }
        return root
    }

    private fun resolveFolder(rootUri: Uri, folder: ArchiveFolder): DocumentFile {
        val result = root(rootUri).findFile(folder.name)
        checkNotNull(result) { "Folder '${folder.name}' no longer exists" }
        check(result.isDirectory) { "'${folder.name}' is not a folder" }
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
        require(duplicate == null) { "A document named '$fileName' already exists" }
    }

    private fun copyDocumentAndDeleteOriginal(
        folder: DocumentFile,
        sourceUri: Uri,
        source: DocumentFile,
        fileName: String
    ): String {
        val destination = checkNotNull(folder.createFile(PDF_MIME_TYPE, fileName)) {
            "This storage provider supports neither renaming nor creating a replacement PDF"
        }

        try {
            contentResolver.openInputStream(sourceUri).use { input ->
                contentResolver.openOutputStream(destination.uri).use { output ->
                    requireNotNull(input) { "Could not open the original PDF" }
                    requireNotNull(output) { "Could not open the renamed PDF" }
                    input.copyTo(output)
                }
            }
        } catch (error: Exception) {
            destination.delete()
            throw IOException("Could not copy the PDF while renaming", error)
        }

        if (!source.delete()) {
            destination.delete()
            throw IOException(
                "The provider cannot rename or delete the original PDF; the original was preserved"
            )
        }

        return destination.name ?: fileName
    }

    private companion object {
        val ARCHIVE_ROOT_URI = stringPreferencesKey("archive_root_uri")
        const val PDF_MIME_TYPE = "application/pdf"
    }
}
