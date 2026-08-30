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

class ArchiveRepository(context: Context) {
    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver

    val archiveRootUri: Flow<Uri?> = appContext.archiveDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { preferences ->
            preferences[ARCHIVE_ROOT_URI]?.let(Uri::parse)
        }

    suspend fun selectArchiveRoot(uri: Uri) {
        appContext.archiveDataStore.edit { preferences ->
            preferences[ARCHIVE_ROOT_URI] = uri.toString()
        }
    }

    suspend fun rootName(rootUri: Uri): String = withContext(Dispatchers.IO) {
        root(rootUri).name ?: "Selected archive"
    }

    suspend fun listFolders(rootUri: Uri): List<ArchiveFolder> = withContext(Dispatchers.IO) {
        root(rootUri)
            .listFiles()
            .asSequence()
            .filter(DocumentFile::isDirectory)
            .mapNotNull { folder -> folder.name?.let(::ArchiveFolder) }
            .sortedBy { folder -> folder.name.lowercase() }
            .toList()
    }

    suspend fun createFolder(rootUri: Uri, requestedName: String): ArchiveFolder =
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

    suspend fun listDocuments(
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
                    ArchiveDocument(name, document.uri, document.lastModified())
                }
            }
            .sortedByDescending(ArchiveDocument::lastModified)
            .toList()
    }

    suspend fun savePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        fileName: String
    ) = withContext(Dispatchers.IO) {
        val destination = checkNotNull(
            resolveFolder(rootUri, folder).createFile(PDF_MIME_TYPE, fileName)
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
    }

    private fun root(rootUri: Uri): DocumentFile {
        val root = DocumentFile.fromTreeUri(appContext, rootUri)
        checkNotNull(root) { "The archive location is no longer available" }
        check(root.canRead() && root.canWrite()) { "The archive location is not writable" }
        return root
    }

    private fun resolveFolder(rootUri: Uri, folder: ArchiveFolder): DocumentFile {
        val result = root(rootUri).findFile(folder.name)
        checkNotNull(result) { "Folder '${folder.name}' no longer exists" }
        check(result.isDirectory) { "'${folder.name}' is not a folder" }
        return result
    }

    private companion object {
        val ARCHIVE_ROOT_URI = stringPreferencesKey("archive_root_uri")
        const val PDF_MIME_TYPE = "application/pdf"
    }
}
