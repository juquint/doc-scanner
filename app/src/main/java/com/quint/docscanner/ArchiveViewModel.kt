package com.quint.docscanner

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveDataSource
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class ArchiveUiState(
    val rootUri: Uri? = null,
    val rootName: String? = null,
    val folders: List<ArchiveFolder> = emptyList(),
    val selectedFolder: ArchiveFolder? = null,
    val documents: List<ArchiveDocument> = emptyList(),
    val pendingScanUri: Uri? = null,
    val documentBeingRenamed: ArchiveDocument? = null,
    val documentPendingDeletion: ArchiveDocument? = null,
    val suggestedDocumentName: String? = null,
    val archiveLoadFailed: Boolean = false,
    val isLoading: Boolean = true,
    val message: String? = null
)

class ArchiveViewModel(
    private val repository: ArchiveDataSource,
    private val currentTime: () -> LocalDateTime = LocalDateTime::now
) : ViewModel() {

    var uiState by mutableStateOf(ArchiveUiState())
        private set

    init {
        viewModelScope.launch {
            repository.archiveRootUri.collectLatest { rootUri ->
                if (rootUri == null) {
                    uiState = ArchiveUiState(isLoading = false)
                } else {
                    // Adopt the persisted selection before querying the provider. If the provider
                    // later fails, the UI can show that error instead of returning to setup.
                    uiState = uiState.copy(rootUri = rootUri)
                    loadArchive(rootUri)
                }
            }
        }
    }

    fun selectArchiveRoot(uri: Uri) {
        viewModelScope.launch {
            runOperation("Could not select archive") {
                repository.selectArchiveRoot(uri)
                // Selecting the same URI does not make DataStore emit again. This explicit reload
                // is also what makes reconnecting an expired Android folder grant work.
                uiState = uiState.copy(rootUri = uri, archiveLoadFailed = false)
            }
            loadArchive(uri)
        }
    }

    fun createFolder(name: String) {
        val rootUri = uiState.rootUri ?: return
        viewModelScope.launch {
            runOperation("Could not create folder") {
                val folder = repository.createFolder(rootUri, name)
                val folders = repository.listFolders(rootUri)
                uiState = uiState.copy(
                    folders = folders,
                    selectedFolder = folder,
                    documents = loadAllDocuments(rootUri, folders),
                    message = "Folder '${folder.name}' ready"
                )
            }
        }
    }

    fun selectFolder(folder: ArchiveFolder) {
        val rootUri = uiState.rootUri ?: return
        viewModelScope.launch {
            runOperation("Could not open folder") {
                uiState = uiState.copy(
                    selectedFolder = folder
                )
            }
        }
    }

    fun prepareScannedPdf(sourceUri: Uri) {
        uiState = uiState.copy(
            pendingScanUri = sourceUri,
            documentBeingRenamed = null,
            suggestedDocumentName = "${FILE_NAME_FORMAT.format(currentTime())}_document.pdf",
            message = null
        )
    }

    fun savePendingScan(requestedName: String) {
        val rootUri = uiState.rootUri
        val folder = uiState.selectedFolder
        val sourceUri = uiState.pendingScanUri
        if (rootUri == null || folder == null || sourceUri == null) {
            showMessage("Select a folder before scanning")
            return
        }

        viewModelScope.launch {
            runOperation("Could not save document") {
                val savedName = repository.savePdf(sourceUri, rootUri, folder, requestedName)
                uiState = uiState.copy(
                    documents = loadAllDocuments(rootUri, uiState.folders),
                    pendingScanUri = null,
                    suggestedDocumentName = null,
                    message = "Document saved as $savedName"
                )
            }
        }
    }

    fun cancelPendingScan() {
        uiState = uiState.copy(pendingScanUri = null, suggestedDocumentName = null)
    }

    fun beginRename(document: ArchiveDocument) {
        uiState = uiState.copy(
            documentBeingRenamed = document,
            pendingScanUri = null,
            suggestedDocumentName = document.name,
            message = null
        )
    }

    fun renameDocument(requestedName: String) {
        val rootUri = uiState.rootUri ?: return
        val document = uiState.documentBeingRenamed ?: return
        val folder = uiState.folders.firstOrNull { it.name == document.folderName }
            ?: uiState.selectedFolder
            ?: return

        viewModelScope.launch {
            runOperation("Could not rename document") {
                val renamedTo = repository.renameDocument(rootUri, folder, document, requestedName)
                uiState = uiState.copy(
                    documents = loadAllDocuments(rootUri, uiState.folders),
                    documentBeingRenamed = null,
                    suggestedDocumentName = null,
                    message = "Document renamed to $renamedTo"
                )
            }
        }
    }

    fun cancelRename() {
        uiState = uiState.copy(documentBeingRenamed = null, suggestedDocumentName = null)
    }

    fun requestDelete(document: ArchiveDocument) {
        uiState = uiState.copy(documentPendingDeletion = document, message = null)
    }

    fun cancelDelete() {
        uiState = uiState.copy(documentPendingDeletion = null)
    }

    fun confirmDelete() {
        val rootUri = uiState.rootUri ?: return
        val document = uiState.documentPendingDeletion ?: return
        val folder = uiState.folders.firstOrNull { it.name == document.folderName }
            ?: uiState.selectedFolder
            ?: return

        viewModelScope.launch {
            runOperation("Could not delete document") {
                repository.deleteDocument(rootUri, folder, document)
                uiState = uiState.copy(
                    documents = loadAllDocuments(rootUri, uiState.folders),
                    documentPendingDeletion = null,
                    message = "Document deleted"
                )
            }
        }
    }

    fun showMessage(message: String) {
        uiState = uiState.copy(message = message)
    }

    private suspend fun loadArchive(rootUri: Uri) {
        uiState = uiState.copy(isLoading = true, message = null, archiveLoadFailed = false)
        try {
            val folders = repository.listFolders(rootUri)
            val selected = uiState.selectedFolder
                ?.let { current -> folders.find { it.name == current.name } }
                ?: folders.firstOrNull()
            uiState = ArchiveUiState(
                rootUri = rootUri,
                rootName = repository.rootName(rootUri),
                folders = folders,
                selectedFolder = selected,
                documents = loadAllDocuments(rootUri, folders),
                isLoading = false
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val detail = error.message?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName
            uiState = uiState.copy(
                isLoading = false,
                archiveLoadFailed = true,
                message = "Could not open archive: $detail"
            )
        }
    }

    private suspend fun runOperation(errorPrefix: String, block: suspend () -> Unit) {
        uiState = uiState.copy(isLoading = true, message = null)
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val detail = error.message?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName
            uiState = uiState.copy(message = "$errorPrefix: $detail")
        } finally {
            uiState = uiState.copy(isLoading = false)
        }
    }

    private suspend fun loadAllDocuments(
        rootUri: Uri,
        folders: List<ArchiveFolder>
    ): List<ArchiveDocument> = folders
        .flatMap { folder -> repository.listDocuments(rootUri, folder) }
        .sortedByDescending(ArchiveDocument::lastModified)

    private companion object {
        val FILE_NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")
    }

    class Factory(private val repository: ArchiveDataSource) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ArchiveViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return ArchiveViewModel(repository) as T
        }
    }
}
