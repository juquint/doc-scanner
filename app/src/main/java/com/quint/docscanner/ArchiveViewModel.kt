package com.quint.docscanner

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quint.docscanner.data.ArchiveDocument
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
    val isLoading: Boolean = true,
    val message: String? = null
)

class ArchiveViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ArchiveRepository(application)

    var uiState by mutableStateOf(ArchiveUiState())
        private set

    init {
        viewModelScope.launch {
            repository.archiveRootUri.collectLatest { rootUri ->
                if (rootUri == null) {
                    uiState = ArchiveUiState(isLoading = false)
                } else {
                    loadArchive(rootUri)
                }
            }
        }
    }

    fun selectArchiveRoot(uri: Uri) {
        viewModelScope.launch {
            runOperation("Could not select archive") {
                repository.selectArchiveRoot(uri)
            }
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
                    documents = repository.listDocuments(rootUri, folder),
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
                    selectedFolder = folder,
                    documents = repository.listDocuments(rootUri, folder)
                )
            }
        }
    }

    fun saveScannedPdf(sourceUri: Uri) {
        val rootUri = uiState.rootUri
        val folder = uiState.selectedFolder
        if (rootUri == null || folder == null) {
            showMessage("Select a folder before scanning")
            return
        }

        viewModelScope.launch {
            runOperation("Could not save document") {
                val fileName = "${FILE_NAME_FORMAT.format(LocalDateTime.now())}_document.pdf"
                repository.savePdf(sourceUri, rootUri, folder, fileName)
                uiState = uiState.copy(
                    documents = repository.listDocuments(rootUri, folder),
                    message = "Document saved as $fileName"
                )
            }
        }
    }

    fun showMessage(message: String) {
        uiState = uiState.copy(message = message)
    }

    private suspend fun loadArchive(rootUri: Uri) {
        runOperation("Could not open archive") {
            val folders = repository.listFolders(rootUri)
            val selected = uiState.selectedFolder
                ?.let { current -> folders.find { it.name == current.name } }
                ?: folders.firstOrNull()
            uiState = ArchiveUiState(
                rootUri = rootUri,
                rootName = repository.rootName(rootUri),
                folders = folders,
                selectedFolder = selected,
                documents = selected?.let { repository.listDocuments(rootUri, it) }.orEmpty(),
                isLoading = false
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
            uiState = uiState.copy(message = "$errorPrefix: ${error.message ?: "unknown error"}")
        } finally {
            uiState = uiState.copy(isLoading = false)
        }
    }

    private companion object {
        val FILE_NAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")
    }
}
