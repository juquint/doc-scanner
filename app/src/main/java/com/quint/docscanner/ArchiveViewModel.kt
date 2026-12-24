package com.quint.docscanner

import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveDataSource
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.suggestName
import com.quint.docscanner.recognition.DocumentRecognizer
import com.quint.docscanner.recognition.RecognizedDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class ArchiveUiState(
    val rootUri: Uri? = null,
    val rootName: String? = null,
    val folders: List<ArchiveFolder> = emptyList(),
    val selectedFolder: ArchiveFolder? = null,
    val documents: List<ArchiveDocument> = emptyList(),
    val pendingScanUri: Uri? = null,
    val documentBeingRenamed: ArchiveDocument? = null,
    val documentBeingEdited: ArchiveDocument? = null,
    val documentPendingDeletion: ArchiveDocument? = null,
    /** The current name when renaming, the time of the scan when naming a new one. */
    val suggestedDocumentName: String? = null,
    /** What was recognised on the pending scan. Empty while recognising. */
    val recognizedDocument: RecognizedDocument = RecognizedDocument(),
    val isRecognizing: Boolean = false,
    val searchFilter: DocumentSearchFilter = DocumentSearchFilter(),
    val archiveLoadFailed: Boolean = false,
    val isLoading: Boolean = true,
    val message: UiText? = null
) {
    /** The name for the pending scan, given the [documentDate] that is now set in the dialog. */
    fun suggestedScanName(documentDate: LocalDate?): String = suggestName(
        documentDate = documentDate,
        kind = recognizedDocument.kind,
        sender = recognizedDocument.sender,
        fallback = suggestedDocumentName.orEmpty(),
        takenNames = documents.filter { it.folderName == selectedFolder?.name }.map { it.name }
    )
}

class ArchiveViewModel(
    private val repository: ArchiveDataSource,
    private val documentRecognizer: DocumentRecognizer,
    private val currentTime: () -> LocalDateTime = LocalDateTime::now
) : ViewModel() {

    var uiState by mutableStateOf(ArchiveUiState())
        private set

    private var recognition: Job? = null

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
            runOperation(R.string.failed_select_archive) {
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
            runOperation(R.string.failed_create_folder) {
                val folder = repository.createFolder(rootUri, name)
                val folders = repository.listFolders(rootUri)
                uiState = uiState.copy(
                    folders = folders,
                    selectedFolder = folder,
                    documents = loadAllDocuments(rootUri, folders),
                    message = UiText(R.string.folder_ready, folder.name)
                )
            }
        }
    }

    fun selectFolder(folder: ArchiveFolder) {
        val rootUri = uiState.rootUri ?: return
        viewModelScope.launch {
            runOperation(R.string.failed_open_folder) {
                uiState = uiState.copy(
                    selectedFolder = folder,
                    searchFilter = uiState.searchFilter.copy(folderName = folder.name)
                )
            }
        }
    }

    fun updateFolderColor(folder: ArchiveFolder, color: FolderColor) {
        val rootUri = uiState.rootUri ?: return
        viewModelScope.launch {
            runOperation(R.string.failed_change_folder_color) {
                repository.updateFolderColor(rootUri, folder, color)
                val folders = repository.listFolders(rootUri)
                uiState = uiState.copy(
                    folders = folders,
                    selectedFolder = uiState.selectedFolder?.let { selected ->
                        folders.firstOrNull { it.name == selected.name }
                    },
                    message = UiText(R.string.folder_color_updated)
                )
            }
        }
    }

    /** [pages] are images of the scanned pages, used only to recognise what the document is. */
    fun prepareScannedPdf(sourceUri: Uri, pages: List<Uri>) {
        recognition?.cancel()
        uiState = uiState.copy(
            pendingScanUri = sourceUri,
            documentBeingRenamed = null,
            documentBeingEdited = null,
            suggestedDocumentName = "${FILE_NAME_FORMAT.format(currentTime())}_document.pdf",
            recognizedDocument = RecognizedDocument(),
            isRecognizing = true,
            message = null
        )
        recognition = viewModelScope.launch {
            val recognized = try {
                documentRecognizer.recognize(pages)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // The user can still name and date the scan by hand, so this is not worth a message.
                Log.w(TAG, "Could not recognise the document", error)
                RecognizedDocument()
            }
            uiState = uiState.copy(recognizedDocument = recognized, isRecognizing = false)
        }
    }

    fun savePendingScan(requestedName: String, documentDate: LocalDate?) {
        val rootUri = uiState.rootUri
        val folder = uiState.selectedFolder
        val sourceUri = uiState.pendingScanUri
        if (rootUri == null || folder == null || sourceUri == null) {
            showMessage(UiText(R.string.save_needs_folder))
            return
        }

        viewModelScope.launch {
            runOperation(R.string.failed_save_document) {
                val savedName = repository.savePdf(
                    sourceUri,
                    rootUri,
                    folder,
                    requestedName,
                    documentDate
                )
                val documents = loadAllDocuments(rootUri, uiState.folders)
                recognition?.cancel()
                uiState = uiState.copy(
                    documents = documents,
                    pendingScanUri = null,
                    suggestedDocumentName = null,
                    recognizedDocument = RecognizedDocument(),
                    isRecognizing = false,
                    message = UiText(R.string.document_saved, savedName)
                )
            }
        }
    }

    fun cancelPendingScan() {
        recognition?.cancel()
        uiState = uiState.copy(
            pendingScanUri = null,
            suggestedDocumentName = null,
            recognizedDocument = RecognizedDocument(),
            isRecognizing = false,
            message = null
        )
    }

    fun beginRename(document: ArchiveDocument) {
        uiState = uiState.copy(
            documentBeingRenamed = document,
            pendingScanUri = null,
            documentBeingEdited = null,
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
            runOperation(R.string.failed_rename_document) {
                val renamedTo = repository.renameDocument(rootUri, folder, document, requestedName)
                uiState = uiState.copy(
                    documents = loadAllDocuments(rootUri, uiState.folders),
                    documentBeingRenamed = null,
                    suggestedDocumentName = null,
                    message = UiText(R.string.document_renamed, renamedTo)
                )
            }
        }
    }

    fun cancelRename() {
        uiState = uiState.copy(
            documentBeingRenamed = null,
            suggestedDocumentName = null,
            message = null
        )
    }

    fun beginEditDetails(document: ArchiveDocument) {
        uiState = uiState.copy(
            documentBeingEdited = document,
            documentBeingRenamed = null,
            pendingScanUri = null,
            message = null
        )
    }

    fun updateDocumentDate(documentDate: LocalDate?) {
        val rootUri = uiState.rootUri ?: return
        val document = uiState.documentBeingEdited ?: return
        viewModelScope.launch {
            runOperation(R.string.failed_update_details) {
                repository.updateDocumentDate(rootUri, document, documentDate)
                uiState = uiState.copy(
                    documents = loadAllDocuments(rootUri, uiState.folders),
                    documentBeingEdited = null,
                    message = UiText(R.string.details_updated)
                )
            }
        }
    }

    fun cancelEditDetails() {
        uiState = uiState.copy(documentBeingEdited = null)
    }

    fun updateSearchQuery(query: String) {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.copy(query = query))
    }

    fun updateFolderFilter(folderName: String?) {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.copy(folderName = folderName))
    }

    fun updateSortOrder(sortOrder: DocumentSortOrder) {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.copy(sortOrder = sortOrder))
    }

    fun updateDateFilter(dateFilter: DocumentDateFilter?) {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.copy(dateFilter = dateFilter))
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
            runOperation(R.string.failed_delete_document) {
                repository.deleteDocument(rootUri, folder, document)
                uiState = uiState.copy(
                    documents = loadAllDocuments(rootUri, uiState.folders),
                    documentPendingDeletion = null,
                    message = UiText(R.string.document_deleted)
                )
            }
        }
    }

    fun showMessage(message: UiText) {
        uiState = uiState.copy(message = message)
    }

    /** Forgets the message, or it would appear again when a change of language recreates the screen. */
    fun messageShown() {
        uiState = uiState.copy(message = null)
    }

    private suspend fun loadArchive(rootUri: Uri) {
        val currentSearchFilter = uiState.searchFilter
        uiState = uiState.copy(isLoading = true, message = null, archiveLoadFailed = false)
        try {
            val folders = repository.listFolders(rootUri)
            val selected = uiState.selectedFolder
                ?.let { current -> folders.find { it.name == current.name } }
                ?: folders.firstOrNull()
            val rootName = repository.rootName(rootUri)
            val documents = loadAllDocuments(rootUri, folders)
            // Read the state only now: a scan may have returned while the archive was loading.
            uiState = uiState.copy(
                rootUri = rootUri,
                rootName = rootName,
                folders = folders,
                selectedFolder = selected,
                documents = documents,
                documentBeingRenamed = null,
                documentBeingEdited = null,
                documentPendingDeletion = null,
                searchFilter = currentSearchFilter.copy(
                    folderName = currentSearchFilter.folderName
                        ?.takeIf { name -> folders.any { it.name == name } }
                ),
                isLoading = false
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            uiState = uiState.copy(
                isLoading = false,
                archiveLoadFailed = true,
                message = failureText(R.string.failed_open_archive, causeOf(error))
            )
        }
    }

    private suspend fun runOperation(@StringRes whatFailed: Int, block: suspend () -> Unit) {
        uiState = uiState.copy(isLoading = true, message = null)
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            uiState = uiState.copy(message = failureText(whatFailed, causeOf(error)))
        } finally {
            uiState = uiState.copy(isLoading = false)
        }
    }

    private fun causeOf(error: Exception): Any = (error as? ArchiveException)?.text
        ?: error.message?.takeIf(String::isNotBlank)
        ?: error.javaClass.simpleName

    private suspend fun loadAllDocuments(
        rootUri: Uri,
        folders: List<ArchiveFolder>
    ): List<ArchiveDocument> {
        val documents = folders
            .flatMap { folder -> repository.listDocuments(rootUri, folder) }
            .sortedByDescending(ArchiveDocument::lastModified)
        repository.reconcileArchive(rootUri, documents.map { it.uri.toString() }.toSet())
        return documents
    }

    private companion object {
        const val TAG = "ArchiveViewModel"
        val FILE_NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")
    }

    class Factory(
        private val repository: ArchiveDataSource,
        private val documentRecognizer: DocumentRecognizer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ArchiveViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return ArchiveViewModel(repository, documentRecognizer) as T
        }
    }
}
