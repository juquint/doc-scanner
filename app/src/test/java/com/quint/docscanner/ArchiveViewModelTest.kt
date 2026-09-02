package com.quint.docscanner

import android.net.Uri
import com.quint.docscanner.data.ArchiveDataSource
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.Mockito.mock
import java.io.IOException
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class ArchiveViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var repository: FakeArchiveDataSource
    private val rootUri: Uri = mock(Uri::class.java)
    private val scanUri: Uri = mock(Uri::class.java)
    private val documentUri: Uri = mock(Uri::class.java)
    private val insurance = ArchiveFolder("Insurance")
    private val taxes = ArchiveFolder("Taxes")

    @Before
    fun setUp() {
        repository = FakeArchiveDataSource()
    }

    @Test
    fun `loads archive and selects first folder`() = runTest(mainDispatcherRule.dispatcher) {
        val document = ArchiveDocument("Policy.pdf", documentUri, 10L)
        repository.folders = listOf(insurance, taxes)
        repository.documents[insurance.name] = listOf(document)
        repository.root.value = rootUri

        val viewModel = viewModel()
        advanceUntilIdle()

        assertSame(rootUri, viewModel.uiState.rootUri)
        assertEquals("My archive", viewModel.uiState.rootName)
        assertEquals(insurance, viewModel.uiState.selectedFolder)
        assertEquals(listOf(document), viewModel.uiState.documents)
        assertFalse(viewModel.uiState.isLoading)
    }

    @Test
    fun `prepares and cancels a scanned document`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.prepareScannedPdf(scanUri)

        assertSame(scanUri, viewModel.uiState.pendingScanUri)
        assertEquals("2026-08-30_123456_document.pdf", viewModel.uiState.suggestedDocumentName)

        viewModel.cancelPendingScan()

        assertNull(viewModel.uiState.pendingScanUri)
        assertNull(viewModel.uiState.suggestedDocumentName)
    }

    @Test
    fun `saving pending scan forwards name refreshes documents and closes dialog`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri)

            viewModel.savePendingScan("Car policy")
            advanceUntilIdle()

            assertEquals("Car policy", repository.lastRequestedSaveName)
            assertSame(scanUri, repository.lastSavedSource)
            assertNull(viewModel.uiState.pendingScanUri)
            assertEquals("Document saved as Car policy.pdf", viewModel.uiState.message)
            assertEquals("Car policy.pdf", viewModel.uiState.documents.single().name)
        }

    @Test
    fun `failed save keeps pending scan available for retry`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            repository.saveFailure = IllegalArgumentException("A document already exists")
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri)

            viewModel.savePendingScan("Duplicate")
            advanceUntilIdle()

            assertSame(scanUri, viewModel.uiState.pendingScanUri)
            assertEquals(
                "Could not save document: A document already exists",
                viewModel.uiState.message
            )
            assertFalse(viewModel.uiState.isLoading)
        }

    @Test
    fun `creating folder selects it and refreshes contents`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.createFolder("Taxes")
            advanceUntilIdle()

            assertEquals(taxes, viewModel.uiState.selectedFolder)
            assertTrue(viewModel.uiState.folders.contains(taxes))
            assertEquals("Folder 'Taxes' ready", viewModel.uiState.message)
        }

    @Test
    fun `renaming document forwards target refreshes list and closes dialog`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument("Old.pdf", documentUri, 1L)
            repository.folders = listOf(insurance)
            repository.documents[insurance.name] = listOf(document)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.beginRename(document)
            viewModel.renameDocument("New name")
            advanceUntilIdle()

            assertSame(document, repository.lastRenamedDocument)
            assertEquals("New name", repository.lastRequestedRenameName)
            assertNull(viewModel.uiState.documentBeingRenamed)
            assertEquals("New name.pdf", viewModel.uiState.documents.single().name)
            assertEquals("Document renamed to New name.pdf", viewModel.uiState.message)
        }

    @Test
    fun `failed rename with blank exception message keeps dialog and reports exception type`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument("Old.pdf", documentUri, 1L)
            repository.folders = listOf(insurance)
            repository.documents[insurance.name] = listOf(document)
            repository.renameFailure = IOException()
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.beginRename(document)
            viewModel.renameDocument("New")
            advanceUntilIdle()

            assertSame(document, viewModel.uiState.documentBeingRenamed)
            assertEquals("Could not rename document: IOException", viewModel.uiState.message)
        }

    @Test
    fun `confirming deletion removes document refreshes list and closes dialog`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument("Old.pdf", documentUri, 1L, insurance.name)
            repository.folders = listOf(insurance)
            repository.documents[insurance.name] = listOf(document)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.requestDelete(document)
            assertSame(document, viewModel.uiState.documentPendingDeletion)

            viewModel.confirmDelete()
            advanceUntilIdle()

            assertSame(document, repository.lastDeletedDocument)
            assertTrue(viewModel.uiState.documents.isEmpty())
            assertNull(viewModel.uiState.documentPendingDeletion)
            assertEquals("Document deleted", viewModel.uiState.message)
        }

    @Test
    fun `failed deletion keeps confirmation available for retry`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument("Old.pdf", documentUri, 1L, insurance.name)
            repository.folders = listOf(insurance)
            repository.documents[insurance.name] = listOf(document)
            repository.deleteFailure = IOException("provider refused")
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.requestDelete(document)
            viewModel.confirmDelete()
            advanceUntilIdle()

            assertSame(document, viewModel.uiState.documentPendingDeletion)
            assertEquals(
                "Could not delete document: provider refused",
                viewModel.uiState.message
            )
        }

    @Test
    fun `documents can be sorted by timestamp and name in both directions`() {
        val alpha = ArchiveDocument("Alpha.pdf", mock(Uri::class.java), 20L)
        val beta = ArchiveDocument("beta.pdf", mock(Uri::class.java), 10L)
        val documents = listOf(beta, alpha)

        assertEquals(
            listOf(alpha, beta),
            sortDocuments(documents, DocumentSortOrder.NEWEST_FIRST)
        )
        assertEquals(
            listOf(beta, alpha),
            sortDocuments(documents, DocumentSortOrder.OLDEST_FIRST)
        )
        assertEquals(
            listOf(alpha, beta),
            sortDocuments(documents, DocumentSortOrder.NAME_ASCENDING)
        )
        assertEquals(
            listOf(beta, alpha),
            sortDocuments(documents, DocumentSortOrder.NAME_DESCENDING)
        )
    }

    private fun viewModel() = ArchiveViewModel(
        repository = repository,
        currentTime = { LocalDateTime.of(2026, 8, 30, 12, 34, 56) }
    )

    private class FakeArchiveDataSource : ArchiveDataSource {
        val root = MutableStateFlow<Uri?>(null)
        override val archiveRootUri: Flow<Uri?> = root
        var folders: List<ArchiveFolder> = emptyList()
        val documents = mutableMapOf<String, List<ArchiveDocument>>()
        var saveFailure: Exception? = null
        var renameFailure: Exception? = null
        var deleteFailure: Exception? = null
        var lastRequestedSaveName: String? = null
        var lastRequestedRenameName: String? = null
        var lastSavedSource: Uri? = null
        var lastRenamedDocument: ArchiveDocument? = null
        var lastDeletedDocument: ArchiveDocument? = null

        override suspend fun selectArchiveRoot(uri: Uri) {
            root.value = uri
        }

        override suspend fun rootName(rootUri: Uri) = "My archive"

        override suspend fun listFolders(rootUri: Uri) = folders

        override suspend fun createFolder(rootUri: Uri, requestedName: String): ArchiveFolder {
            val folder = ArchiveFolder(requestedName.trim())
            folders = folders + folder
            return folder
        }

        override suspend fun listDocuments(rootUri: Uri, folder: ArchiveFolder) =
            documents[folder.name].orEmpty()

        override suspend fun savePdf(
            sourceUri: Uri,
            rootUri: Uri,
            folder: ArchiveFolder,
            requestedName: String
        ): String {
            saveFailure?.let { throw it }
            lastSavedSource = sourceUri
            lastRequestedSaveName = requestedName
            val savedName = "$requestedName.pdf"
            documents[folder.name] = listOf(
                ArchiveDocument(savedName, mock(Uri::class.java), 2L)
            )
            return savedName
        }

        override suspend fun renameDocument(
            rootUri: Uri,
            folder: ArchiveFolder,
            document: ArchiveDocument,
            requestedName: String
        ): String {
            renameFailure?.let { throw it }
            lastRenamedDocument = document
            lastRequestedRenameName = requestedName
            val renamedName = "$requestedName.pdf"
            documents[folder.name] = listOf(document.copy(name = renamedName))
            return renamedName
        }

        override suspend fun deleteDocument(
            rootUri: Uri,
            folder: ArchiveFolder,
            document: ArchiveDocument
        ) {
            deleteFailure?.let { throw it }
            lastDeletedDocument = document
            documents[folder.name] = documents[folder.name].orEmpty()
                .filterNot { it.uri == document.uri }
        }
    }
}
