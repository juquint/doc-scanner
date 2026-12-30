package com.quint.docscanner

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.SavedStateHandle
import com.quint.docscanner.acceptance.SampleFiles
import com.quint.docscanner.acceptance.samplePdf
import com.quint.docscanner.data.ArchiveDataSource
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ChangeUnconfirmedException
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderUnconfirmedException
import com.quint.docscanner.data.FolderExistsException
import com.quint.docscanner.data.FolderAttempt
import com.quint.docscanner.data.ImportStore
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.data.ReadingProgress
import com.quint.docscanner.data.SavedScan
import com.quint.docscanner.data.ScanFate
import com.quint.docscanner.data.UnreadableDocument
import com.quint.docscanner.data.LearnedSenders
import com.quint.docscanner.data.Listing
import com.quint.docscanner.data.SenderSuggestion
import com.quint.docscanner.reading.TextSearch
import com.quint.docscanner.reading.UnreadablePdfException
import com.quint.docscanner.recognition.DocumentRecognizer
import com.quint.docscanner.recognition.RecognizedDocument
import com.quint.docscanner.recognition.SenderMark
import com.quint.docscanner.recognition.SenderMarkType
import com.quint.docscanner.recognition.TextLine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.mockito.Mockito.mock
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ArchiveViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var repository: FakeArchiveDataSource
    private val rootUri: Uri = mock(Uri::class.java)
    private val scanUri: Uri = mock(Uri::class.java)
    private val returningUri = Uri.parse("file:///cache/1.pdf")
    private val returningPage = Uri.parse("file:///cache/1.jpg")
    private val returningRoot = Uri.parse("content://archive/returning")
    private val documentUri: Uri = mock(Uri::class.java)
    private val pageUri: Uri = mock(Uri::class.java)
    private val pageText = CompletableDeferred<String>()
    private var readPage: suspend (Uri) -> String = { pageText.await() }
    private val taught = FakeLearnedSenders()
    private var learnedSenders: LearnedSenders = taught
    private val domain = SenderMark(SenderMarkType.DOMAIN, "musterfunk.de")

    /** What the texts say to each query, or an endless wait without an entry. */
    private val textResults = mutableMapOf<String, Flow<List<ArchiveDocument>>>()
    private val textSearch = TextSearch { _, _, filter ->
        (textResults[filter.query] ?: flow { awaitCancellation() })
            .map { documents -> documents.map { TextMatch(it, Passage("Kabel", 0..4, page = 1)) } }
    }
    private val ArchiveViewModel.foundInText get() = uiState.documentsFoundInText?.map { it.document }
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
        assertEquals(insurance, viewModel.uiState.scanFolder)
        assertEquals(listOf(document), viewModel.uiState.documents)
        assertFalse(viewModel.uiState.isLoading)
    }

    @Test
    fun `prepares and cancels a scanned document`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))

        assertSame(scanUri, viewModel.uiState.pendingScanUri)
        assertEquals(LocalDateTime.of(2026, 8, 30, 12, 34, 56), viewModel.uiState.scannedAt)

        viewModel.cancelPendingScan()

        assertNull(viewModel.uiState.pendingScanUri)
        assertNull(viewModel.uiState.scannedAt)
    }

    @Test
    fun `a scan that returns while the archive is loading is kept`() =
        runTest(mainDispatcherRule.dispatcher) {
            val documentsRead = CompletableDeferred<Unit>()
            repository.folders = listOf(insurance)
            repository.beforeListingDocuments = { documentsRead.await() }
            repository.root.value = rootUri
            readPage = { "Rechnung" }
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()
            documentsRead.complete(Unit)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.isLoading)
            assertEquals(insurance, viewModel.uiState.scanFolder)
            assertSame(scanUri, viewModel.uiState.pendingScanUri)
            assertEquals("Rechnung", viewModel.uiState.recognizedDocument.kind)
        }

    @Test
    fun `document date is added once it is recognised`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        advanceUntilIdle()

        assertTrue(viewModel.uiState.isRecognizing)
        assertNull(viewModel.uiState.recognizedDocument.date)

        pageText.complete("Rechnungsdatum: 20.08.2026")
        advanceUntilIdle()

        assertFalse(viewModel.uiState.isRecognizing)
        assertEquals(LocalDate.of(2026, 8, 20), viewModel.uiState.recognizedDocument.date)
    }

    /** Android has ended the app while the scanner was open, and then the settings cannot be read. */
    @Test
    fun `a scan that returns before any archive is known waits for one`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            val viewModel = viewModel()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()
            assertNull(viewModel.uiState.scanToName)

            repository.root.value = rootUri
            advanceUntilIdle()
            assertSame(scanUri, viewModel.uiState.scanToName)
            assertEquals(insurance, viewModel.uiState.scanFolder)
        }

    @Test
    fun `a returning scan keeps its time and folder and is recognised again`() =
        runTest(mainDispatcherRule.dispatcher) {
            readPage = { page -> if (page == returningPage) "Datum: 03.12.2025" else "" }
            repository.folders = listOf(insurance, taxes)
            repository.root.value = returningRoot
            val viewModel = returnWithScan()
            advanceUntilIdle()

            assertEquals(returningUri, viewModel.uiState.scanToName)
            assertEquals(taxes, viewModel.uiState.scanFolder)
            assertEquals(LocalDateTime.of(2026, 8, 29, 8, 0), viewModel.uiState.scannedAt)
            assertEquals(LocalDate.of(2025, 12, 3), viewModel.uiState.recognizedDocument.date)
        }

    @Test
    fun `a returning scan waits for its archive, also if the settings cannot be read`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            // As after a failure to read them: nothing is stored, and later changes are not seen either.
            repository.archiveRootUri = flowOf(null)
            val recognized = CompletableDeferred<String>()
            readPage = { recognized.await() }
            val viewModel = returnWithScan()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.isScanWaiting)
            assertTrue(viewModel.uiState.isRecognizing)
            assertEquals(LocalDateTime.of(2026, 8, 29, 8, 0), viewModel.uiState.scannedAt)
            recognized.complete("Datum: 03.12.2025")

            viewModel.selectArchiveRoot(returningRoot)
            advanceUntilIdle()
            assertEquals(returningUri, viewModel.uiState.scanToName)
            assertEquals(taxes, viewModel.uiState.scanFolder)
            assertEquals(LocalDate.of(2025, 12, 3), viewModel.uiState.recognizedDocument.date)
        }

    @Test
    fun `in another archive, a returning scan gets a folder of that one`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            repository.root.value = rootUri
            val viewModel = returnWithScan()
            advanceUntilIdle()
            assertEquals(returningUri, viewModel.uiState.scanToName)
            assertEquals(insurance, viewModel.uiState.scanFolder)
        }

    @Test
    fun `a folder created while a scan waits does not become its folder`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            repository.archiveUnreadable = true
            repository.root.value = returningRoot
            val viewModel = returnWithScan()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.isScanWaiting)

            viewModel.createFolder("Travel")
            advanceUntilIdle()
            assertEquals("Taxes", viewModel.uiState.scanFolder?.name)
        }

    @Test
    fun `a lost scan is mentioned without an archive too, until the user takes note or scans again`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.fateOfScan = ScanFate.GONE
            val viewModel = returnWithScan()
            advanceUntilIdle()
            assertNull(viewModel.uiState.pendingScanUri)
            assertEquals(returningUri, viewModel.uiState.lostScan?.uri)

            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            assertNull(viewModel.uiState.lostScan)
        }

    @Test
    fun `kind and sender of an earlier scan never reach a later one`() =
        runTest(mainDispatcherRule.dispatcher) {
            readPage = { "Rechnung" }
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()
            assertEquals("Rechnung", viewModel.uiState.recognizedDocument.kind)

            viewModel.cancelPendingScan()
            readPage = { pageText.await() }
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()

            assertEquals(RecognizedDocument(), viewModel.uiState.recognizedDocument)
        }

    @Test
    fun `document date stays empty when recognition fails`() =
        runTest(mainDispatcherRule.dispatcher) {
            readPage = { throw IOException("page image is gone") }
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()

            assertFalse(viewModel.uiState.isRecognizing)
            assertNull(viewModel.uiState.recognizedDocument.date)
            assertSame(scanUri, viewModel.uiState.pendingScanUri)
            assertNull(viewModel.uiState.message)
        }

    @Test
    fun `date of an earlier scan never reaches a later one`() =
        runTest(mainDispatcherRule.dispatcher) {
            val laterPage: Uri = mock(Uri::class.java)
            val laterText = CompletableDeferred<String>()
            readPage = { page -> if (page === laterPage) laterText.await() else pageText.await() }
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()
            viewModel.cancelPendingScan()
            viewModel.prepareScannedPdf(scanUri, listOf(laterPage))
            pageText.complete("Datum: 01.08.2026")
            advanceUntilIdle()

            assertTrue(viewModel.uiState.isRecognizing)
            assertNull(viewModel.uiState.recognizedDocument.date)

            laterText.complete("Datum: 02.08.2026")
            advanceUntilIdle()

            assertEquals(LocalDate.of(2026, 8, 2), viewModel.uiState.recognizedDocument.date)
        }

    @Test
    fun `saving before the date is recognised saves without a date`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))

            viewModel.savePendingScan("Letter", DocumentDetails(), suggestionSeen = true)
            advanceUntilIdle()
            pageText.complete("Datum: 20.08.2026")
            advanceUntilIdle()

            assertEquals(DocumentDetails(), repository.lastSavedDetails)
            assertNull(viewModel.uiState.pendingScanUri)
            assertNull(viewModel.uiState.recognizedDocument.date)
            assertFalse(viewModel.uiState.isRecognizing)
        }

    @Test
    fun `saving pending scan forwards name refreshes documents and closes dialog`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))

            val details = DocumentDetails(LocalDate.of(2026, 8, 20), "Vertrag", "Musterversicherung")
            viewModel.savePendingScan("Car policy", details, suggestionSeen = true)
            advanceUntilIdle()

            assertEquals("Car policy", repository.lastRequestedSaveName)
            assertSame(scanUri, repository.lastSavedSource)
            assertEquals(details, repository.lastSavedDetails)
            assertNull(viewModel.uiState.pendingScanUri)
            assertEquals("Document saved as Car policy.pdf", viewModel.shownMessage())
            assertEquals("Car policy.pdf", viewModel.uiState.documents.single().name)
        }

    @Test
    fun `a scan goes to the folder the list is filtered by`() = runTest(mainDispatcherRule.dispatcher) {
        repository.folders = listOf(insurance, taxes)
        val viewModel = viewModelWithDocument()
        viewModel.updateFolderFilter("Taxes")

        scanAndSave(viewModel)

        assertEquals("Taxes", repository.lastSavedFolder)
    }

    @Test
    fun `without a folder filter, a scan goes to the folder of the last one, also after a restart`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            viewModel.updateFolderFilter("Taxes")
            scanAndSave(viewModel)
            viewModel.updateFolderFilter(null)
            assertEquals(taxes, viewModel.uiState.scanFolder)

            val restarted = viewModel()
            advanceUntilIdle()
            assertEquals(taxes, restarted.uiState.scanFolder)

            repository.folders = listOf(insurance)
            restarted.reloadQuietly()
            advanceUntilIdle()
            assertEquals(insurance, restarted.uiState.scanFolder)
        }

    @Test
    fun `the folder of the last scan counts only in its archive`() = runTest(mainDispatcherRule.dispatcher) {
        val other = mock(Uri::class.java)
        repository.folders = listOf(insurance, taxes)
        val viewModel = viewModelWithDocument()
        viewModel.updateFolderFilter("Taxes")
        scanAndSave(viewModel)

        viewModel.selectArchiveRoot(other)
        advanceUntilIdle()
        assertEquals(insurance, viewModel.uiState.scanFolder)

        viewModel.selectArchiveRoot(rootUri)
        advanceUntilIdle()
        assertEquals(taxes, viewModel.uiState.scanFolder)
    }

    @Test
    fun `a scan saved to the previous archive says nothing about the folder in the next one`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            viewModel.updateFolderFilter("Taxes")
            val saving = CompletableDeferred<Unit>()
            repository.beforeSaving = { saving.await() }
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            viewModel.savePendingScan("Letter", DocumentDetails(), suggestionSeen = true)
            advanceUntilIdle()
            viewModel.selectArchiveRoot(mock(Uri::class.java))
            advanceUntilIdle()
            saving.complete(Unit)
            advanceUntilIdle()

            assertEquals("Taxes", repository.lastSavedFolder)
            assertEquals(insurance, viewModel.uiState.scanFolder)
        }

    @Test
    fun `the folder chosen for a scan stays when the archive is loaded again`() =
        runTest(mainDispatcherRule.dispatcher) {
            val accounts = ArchiveFolder("Accounts")
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))

            // A new first folder does not take the scan over, whether the user has chosen or not.
            repository.folders = listOf(accounts, insurance, taxes)
            viewModel.reloadQuietly()
            advanceUntilIdle()
            assertEquals(insurance, viewModel.uiState.scanFolder)

            viewModel.chooseScanFolder(taxes)
            viewModel.reloadQuietly()
            advanceUntilIdle()
            assertEquals(taxes, viewModel.uiState.scanFolder)

            viewModel.cancelPendingScan()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            assertEquals(accounts, viewModel.uiState.scanFolder)
        }

    @Test
    fun `a chosen folder that is gone is not replaced silently`() = runTest(mainDispatcherRule.dispatcher) {
        repository.folders = listOf(insurance, taxes)
        val viewModel = viewModelWithDocument()
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        viewModel.chooseScanFolder(taxes)
        repository.folders = listOf(insurance)
        viewModel.reloadQuietly()
        advanceUntilIdle()

        assertEquals("Taxes", viewModel.uiState.scanFolder?.name)
        assertEquals(listOf(insurance), viewModel.uiState.folders)
    }

    @Test
    fun `a scan that waits for another archive goes to a folder of that one`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            viewModel.chooseScanFolder(taxes)
            repository.folders = listOf(ArchiveFolder("Medical"), taxes)
            viewModel.selectArchiveRoot(mock(Uri::class.java))
            advanceUntilIdle()

            assertEquals("Medical", viewModel.uiState.scanFolder?.name)
        }

    @Test
    fun `the number of a taken name follows the chosen folder`() = runTest(mainDispatcherRule.dispatcher) {
        repository.folders = listOf(insurance, taxes)
        repository.documents["Taxes"] =
            listOf(ArchiveDocument("Rechnung.pdf", mock(Uri::class.java), 1L, folderName = "Taxes"))
        val viewModel = viewModelWithDocument()
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        fun name() = viewModel.uiState.suggestedScanName(DocumentDetails(kind = "Rechnung"), TextLanguage.GERMAN)

        assertEquals("Rechnung", name())
        viewModel.chooseScanFolder(taxes)
        assertEquals("Rechnung (2)", name())
    }

    @Test
    fun `while a scan is being saved, its folder is settled, and an error goes with another choice`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            val saving = CompletableDeferred<Unit>()
            repository.beforeSaving = { saving.await() }
            repository.saveFailure = ArchiveException(R.string.cause_name_taken, "Letter.pdf")
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            viewModel.savePendingScan("Letter", DocumentDetails(), suggestionSeen = true)
            advanceUntilIdle()
            viewModel.chooseScanFolder(taxes)
            assertEquals(insurance, viewModel.uiState.scanFolder)
            saving.complete(Unit)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.message != null)

            viewModel.chooseScanFolder(taxes)
            assertEquals(taxes, viewModel.uiState.scanFolder)
            assertNull(viewModel.uiState.message)
        }

    @Test
    fun `a folder created for a scan is chosen, also before it is listed, and no message says so`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            val listed = CompletableDeferred<Unit>()
            repository.beforeListingDocuments = { listed.await() }

            viewModel.createFolder("Travel", FolderColor.PINK)
            advanceUntilIdle()
            assertNull(viewModel.uiState.newFolder)
            assertEquals(ArchiveFolder("Travel", FolderColor.PINK), viewModel.uiState.scanFolder)
            assertEquals(listOf("Insurance", "Travel"), viewModel.uiState.folders.map { it.name })

            listed.complete(Unit)
            advanceUntilIdle()
            assertEquals("Travel", viewModel.uiState.scanFolder?.name)
            assertNull(viewModel.uiState.message)
        }

    @Test
    fun `failed save keeps pending scan available for retry`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            repository.saveFailure = ArchiveException(R.string.cause_name_taken, "Duplicate.pdf")
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))

            viewModel.savePendingScan("Duplicate", DocumentDetails(), suggestionSeen = true)
            advanceUntilIdle()

            assertSame(scanUri, viewModel.uiState.pendingScanUri)
            assertEquals(
                "Could not save document: A document named 'Duplicate.pdf' already exists",
                viewModel.shownMessage()
            )
            assertFalse(viewModel.uiState.isLoading)
        }

    @Test
    fun `creating folder refreshes contents, and the first one gets the next scan`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.createFolder("Taxes")
            advanceUntilIdle()

            assertEquals(taxes, viewModel.uiState.scanFolder)
            assertTrue(viewModel.uiState.folders.contains(taxes))
            assertEquals("Folder 'Taxes' ready", viewModel.shownMessage())
        }

    @Test
    fun `the dialog for a new folder starts empty and blue each time`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            viewModel.beginNewFolder()
            assertEquals(NewFolder(name = "", color = FolderColor.BLUE), viewModel.uiState.newFolder)

            viewModel.changeNewFolder("Travel", FolderColor.PINK)
            viewModel.cancelNewFolder()
            assertNull(viewModel.uiState.newFolder)
            viewModel.beginNewFolder()
            assertEquals(NewFolder(name = "", color = FolderColor.BLUE), viewModel.uiState.newFolder)
        }

    @Test
    fun `a second tap on create does nothing, and the dialog waits for the answer`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val answered = CompletableDeferred<Unit>()
            repository.beforeCreatingFolder = { answered.await() }

            viewModel.createFolder("Travel", FolderColor.PINK)
            viewModel.createNewFolder()
            advanceUntilIdle()
            viewModel.createNewFolder()
            viewModel.cancelNewFolder()
            viewModel.changeNewFolder("Other", FolderColor.RED)
            advanceUntilIdle()
            assertEquals(NewFolder("Travel", FolderColor.PINK, isCreating = true), viewModel.uiState.newFolder)

            answered.complete(Unit)
            advanceUntilIdle()
            assertNull(viewModel.uiState.newFolder)
            assertEquals(listOf(ArchiveFolder("Travel", FolderColor.PINK)), repository.folders - insurance)
        }

    @Test
    fun `the dialog closes before the archive is loaded again`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            repository.beforeListingDocuments = { awaitCancellation() }

            viewModel.createFolder("Travel", FolderColor.PINK)
            advanceUntilIdle()

            assertNull(viewModel.uiState.newFolder)
        }

    @Test
    fun `an error stays in the dialog with what was entered`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithDocument()
        repository.folderFailure = ArchiveException(R.string.cause_folder_name_slash)

        viewModel.createFolder("Car/House", FolderColor.PINK)
        advanceUntilIdle()

        assertEquals("Folder name cannot contain / or \\", viewModel.newFolderError())
        assertEquals("Car/House", viewModel.uiState.newFolder?.name)
        assertEquals(FolderColor.PINK, viewModel.uiState.newFolder?.color)
        assertEquals(insurance, viewModel.uiState.scanFolder)
        assertNull(viewModel.uiState.message)
        assertFalse(viewModel.uiState.isLoading)
    }

    @Test
    fun `a folder that exists but was not listed yet appears behind the open dialog`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            repository.folders += taxes
            repository.folderFailure = FolderExistsException("Taxes")

            viewModel.createFolder("taxes")
            advanceUntilIdle()

            assertEquals("There is already a folder 'Taxes'", viewModel.newFolderError())
            assertTrue(viewModel.uiState.folders.contains(taxes))
            assertEquals(insurance, viewModel.uiState.scanFolder)
        }

    @Test
    fun `trying again mentions the unconfirmed attempt, also after a failure in between`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val attempt = FolderAttempt("Travel", emptySet())
            repository.folderFailure = FolderUnconfirmedException(R.string.cause_folder_unconfirmed, attempt)
            viewModel.createFolder("Travel")
            advanceUntilIdle()
            repository.folderFailure = ArchiveException(R.string.cause_archive_not_read)
            viewModel.createNewFolder()
            advanceUntilIdle()
            repository.folderFailure = null
            viewModel.createNewFolder()
            advanceUntilIdle()
            viewModel.createFolder("Phone")
            advanceUntilIdle()

            assertEquals(listOf(null, attempt, attempt, null), repository.folderAttempts)
        }

    @Test
    fun `cancelling after an unconfirmed attempt shows the folder if it is there`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            repository.folderFailure =
                FolderUnconfirmedException(R.string.cause_folder_unconfirmed, FolderAttempt("Taxes", emptySet()))
            viewModel.createFolder("Taxes")
            advanceUntilIdle()
            repository.folders += taxes

            viewModel.cancelNewFolder()
            advanceUntilIdle()

            assertNull(viewModel.uiState.newFolder)
            assertTrue(viewModel.uiState.folders.contains(taxes))
        }

    @Test
    fun `another archive closes the dialog, and a late failure does not reach a new one`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val answered = CompletableDeferred<Unit>()
            repository.beforeCreatingFolder = { answered.await() }
            repository.folderFailure = ArchiveException(R.string.cause_folder_not_created)
            viewModel.createFolder("Travel")
            advanceUntilIdle()

            repository.root.value = mock(Uri::class.java)
            advanceUntilIdle()
            assertNull(viewModel.uiState.newFolder)
            viewModel.beginNewFolder()
            answered.complete(Unit)
            runCurrent()

            assertEquals(NewFolder(), viewModel.uiState.newFolder)
        }

    @Test
    fun `renaming document forwards target refreshes list and closes dialog`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument("Old.pdf", documentUri, 1L, insurance.name)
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
            assertEquals("Document renamed to New name.pdf", viewModel.shownMessage())
        }

    @Test
    fun `failed rename with blank exception message keeps dialog and reports exception type`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument("Old.pdf", documentUri, 1L, insurance.name)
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
            assertEquals("Could not rename document: IOException", viewModel.shownMessage())
        }

    @Test
    fun `the second of two quick taps does not move the document again`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithDocument()
        repository.folders += ArchiveFolder("Taxes")
        viewModel.beginMove(viewModel.uiState.documents.single())
        viewModel.chooseMoveTarget(ArchiveFolder("Taxes"))

        viewModel.moveDocuments()
        viewModel.moveDocuments()
        advanceUntilIdle()

        // The second move would add it once more.
        assertEquals("Taxes", viewModel.uiState.documents.single().folderName)
        assertEquals("Document moved to 'Taxes'", viewModel.shownMessage())
    }

    @Test
    fun `the second of two quick taps does not delete the selected documents again`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithSelection()
            viewModel.requestDeleteSelection()

            viewModel.confirmDeleteSelection()
            viewModel.confirmDeleteSelection()
            advanceUntilIdle()

            assertEquals(2, repository.deletions)
            assertEquals("2 documents deleted", viewModel.shownMessage())
            assertNull(viewModel.uiState.selection)
            assertNull(viewModel.uiState.selectionPendingDeletion)
        }

    @Test
    fun `selected documents that were deleted are not reported as failed when the reload fails`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithSelection()
            viewModel.requestDeleteSelection()
            repository.archiveUnreadable = true

            viewModel.confirmDeleteSelection()
            advanceUntilIdle()

            assertEquals("Could not open archive: The archive could not be read", viewModel.shownMessage())
            assertNull(viewModel.uiState.incompleteChange)
            assertNull(viewModel.uiState.selection)
        }

    @Test
    fun `selected documents that are gone count as deleted, whatever failed afterwards`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithSelection()
            repository.failureAfterDeleting = IOException("disk full")
            viewModel.requestDeleteSelection()

            viewModel.confirmDeleteSelection()
            advanceUntilIdle()

            assertNull(viewModel.uiState.incompleteChange)
            assertEquals("2 documents deleted", viewModel.shownMessage())
        }

    @Test
    fun `selected documents that are still there keep the reason why they were not deleted`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithSelection()
            repository.deleteFailure = IOException("disk full")
            viewModel.requestDeleteSelection()

            viewModel.confirmDeleteSelection()
            advanceUntilIdle()

            assertEquals(
                listOf("Bill 0.pdf (Insurance): disk full", "Bill 1.pdf (Insurance): disk full"),
                viewModel.shownFailures()
            )
            assertEquals(setOf(1L, 2L), viewModel.uiState.selection)
        }

    @Test
    fun `a deletion of selected documents stays uncertain while folders are still loading`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithSelection()
            repository.failureAfterDeleting =
                ChangeUnconfirmedException(UiText(R.string.cause_deletion_unconfirmed))
            repository.foldersStillLoading += "Taxes"
            viewModel.requestDeleteSelection()

            viewModel.confirmDeleteSelection()
            advanceUntilIdle()

            val cause = "The connection was lost, so it is not certain whether the document was deleted"
            assertEquals(
                listOf("Bill 0.pdf (Insurance): $cause", "Bill 1.pdf (Insurance): $cause"),
                viewModel.shownFailures()
            )
            assertEquals(setOf(1L, 2L), viewModel.uiState.selection)
        }

    @Test
    fun `a scan that returns closes the questions before deleting`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithSelection()
        viewModel.requestDeleteSelection()
        viewModel.requestDelete(viewModel.uiState.documents.first())

        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))

        assertNull(viewModel.uiState.selectionPendingDeletion)
        assertNull(viewModel.uiState.documentPendingDeletion)
    }

    @Test
    fun `the selection does not outlive its archive`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithSelection()

        repository.root.value = mock(Uri::class.java)
        advanceUntilIdle()

        assertNull(viewModel.uiState.selection)
    }

    /** Two documents, both selected. */
    private fun TestScope.viewModelWithSelection(): ArchiveViewModel {
        repository.folders = listOf(insurance)
        repository.documents[insurance.name] = List(2) {
            ArchiveDocument("Bill $it.pdf", Uri.parse("content://archive/$it"), 1L, insurance.name, metadataId = it + 1L)
        }
        repository.root.value = rootUri
        return viewModel().also {
            advanceUntilIdle()
            it.selectAllShown()
        }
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
            assertEquals("Document deleted", viewModel.shownMessage())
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
                viewModel.shownMessage()
            )
        }

    @Test
    fun `an unconfirmed deletion loads the archive again and closes the confirmation`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            repository.deleteFailure = ChangeUnconfirmedException(UiText(R.string.cause_deletion_unconfirmed))
            fun delete(message: String) {
                viewModel.requestDelete(viewModel.uiState.documents.single())
                viewModel.confirmDelete()
                advanceUntilIdle()
                assertNull(viewModel.uiState.documentPendingDeletion)
                assertEquals(message, viewModel.shownMessage())
            }

            delete("Could not delete document: It is still there. It may be open on a computer")
            assertFalse(viewModel.uiState.archiveLoadFailed)

            repository.archiveUnreadable = true
            delete(
                "Could not delete document: The connection was lost, " +
                    "so it is not certain whether the document was deleted"
            )
            assertTrue(viewModel.uiState.archiveLoadFailed)
        }

    @Test
    fun `documents can be sorted by timestamp and name in both directions`() {
        val alpha = ArchiveDocument("Alpha.pdf", mock(Uri::class.java), 20L)
        val beta = ArchiveDocument("beta.pdf", mock(Uri::class.java), 10L)
        val documents = listOf(beta, alpha)

        assertEquals(
            listOf(alpha, beta),
            filterAndSortDocuments(
                documents,
                DocumentSearchFilter(sortOrder = DocumentSortOrder.FILE_NEWEST)
            )
        )
        assertEquals(
            listOf(beta, alpha),
            filterAndSortDocuments(
                documents,
                DocumentSearchFilter(sortOrder = DocumentSortOrder.FILE_OLDEST)
            )
        )
        assertEquals(
            listOf(alpha, beta),
            filterAndSortDocuments(
                documents,
                DocumentSearchFilter(sortOrder = DocumentSortOrder.NAME_ASCENDING)
            )
        )
        assertEquals(
            listOf(beta, alpha),
            filterAndSortDocuments(
                documents,
                DocumentSearchFilter(sortOrder = DocumentSortOrder.NAME_DESCENDING)
            )
        )
    }

    @Test
    fun `editing details refreshes metadata and closes details dialog`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument(
                "Letter.pdf",
                documentUri,
                1L,
                insurance.name
            )
            repository.folders = listOf(insurance)
            repository.documents[insurance.name] = listOf(document)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.beginEditDetails(document)
            viewModel.updateDocumentDetails(
                DocumentDetails(LocalDate.of(2025, 6, 12), "Vertrag", "Musterversicherung")
            )
            advanceUntilIdle()

            assertNull(viewModel.uiState.documentBeingEdited)
            assertEquals(
                document.copy(
                    documentDate = LocalDate.of(2025, 6, 12),
                    kind = "Vertrag",
                    sender = "Musterversicherung"
                ),
                viewModel.uiState.documents.single()
            )
            assertEquals("Document details updated", viewModel.shownMessage())
        }

    @Test
    fun `a change that succeeded is not reported as failed when the reload fails`() {
        val changes = mapOf<String, ArchiveViewModel.(ArchiveDocument) -> Unit>(
            "create folder" to { createFolder("Phone") },
            "change colour" to { updateFolderColor(insurance, FolderColor.RED) },
            "rename" to { beginRename(it); renameDocument("New") },
            "move" to { beginMove(it); chooseMoveTarget(ArchiveFolder("Taxes")); moveDocuments() },
            "edit details" to { beginEditDetails(it); updateDocumentDetails(DocumentDetails(kind = "Rechnung")) },
            "delete" to { requestDelete(it); confirmDelete() }
        )
        changes.forEach { (name, change) ->
            runTest(mainDispatcherRule.dispatcher) {
                val viewModel = viewModelWithDocument()
                repository.archiveUnreadable = true

                viewModel.change(viewModel.uiState.documents.single())
                advanceUntilIdle()

                assertEquals(name, "Could not open archive: The archive could not be read", viewModel.shownMessage())
                assertTrue(name, viewModel.uiState.archiveLoadFailed)
                assertNull(name, viewModel.uiState.documentBeingRenamed)
                assertNull(name, viewModel.uiState.move)
                assertNull(name, viewModel.uiState.documentBeingEdited)
                assertNull(name, viewModel.uiState.documentPendingDeletion)
            }
        }
    }

    @Test
    fun `the archive is shown again once a change could reload it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithDocument()
        repository.archiveUnreadable = true
        viewModel.createFolder("Phone")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.archiveLoadFailed)

        repository.archiveUnreadable = false
        viewModel.createFolder("Medical")
        advanceUntilIdle()

        assertFalse(viewModel.uiState.archiveLoadFailed)
        assertTrue(viewModel.uiState.folders.any { it.name == "Medical" })
    }

    @Test
    fun `a folder deleted outside the app disappears with the next change`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(ArchiveFolder("Medical"))
            val viewModel = viewModelWithDocument()
            repository.folders = listOf(insurance)

            viewModel.beginEditDetails(viewModel.uiState.documents.single())
            viewModel.updateDocumentDetails(DocumentDetails(kind = "Rechnung"))
            advanceUntilIdle()

            assertFalse(viewModel.uiState.archiveLoadFailed)
            assertEquals(listOf("Insurance"), viewModel.uiState.folders.map { it.name })
            assertEquals("Rechnung", viewModel.uiState.documents.single().kind)
        }

    @Test
    fun `an unreadable folder of a new archive keeps its details when a folder is created`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            repository.folders = listOf(insurance, ArchiveFolder("Medical"))
            repository.unreadableFolders += "Medical"
            repository.root.value = mock(Uri::class.java)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.archiveLoadFailed)
            repository.storedDetails += "content://medical/record"

            viewModel.createFolder("Phone")
            advanceUntilIdle()

            assertTrue(repository.folders.any { it.name == "Phone" })
            assertEquals(setOf("content://medical/record"), repository.storedDetails)
            assertTrue(viewModel.uiState.archiveLoadFailed)
        }

    @Test
    fun `a selected folder that is not listed yet stays selected`() = runTest(mainDispatcherRule.dispatcher) {
        val medical = ArchiveFolder("Medical")
        repository.folders = listOf(insurance, medical)
        val viewModel = viewModelWithDocument()
        viewModel.selectFolder(medical)
        advanceUntilIdle()
        repository.foldersStillLoading += "Medical"

        viewModel.beginEditDetails(viewModel.uiState.documents.single())
        viewModel.updateDocumentDetails(DocumentDetails(kind = "Rechnung"))
        advanceUntilIdle()

        assertEquals(listOf("Insurance"), viewModel.uiState.folders.map { it.name })
        assertEquals("Medical", viewModel.uiState.scanFolder?.name)
        assertEquals("Medical", viewModel.uiState.searchFilter.folderName)
    }

    @Test
    fun `choosing another archive loads it only once`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithDocument()
        var loads = 0
        repository.beforeReconciling = { loads++ }

        val other = mock(Uri::class.java)
        viewModel.selectArchiveRoot(other)
        advanceUntilIdle()

        assertEquals(1, loads)
        assertSame(other, viewModel.uiState.rootUri)
    }

    @Test
    fun `choosing the same archive again loads it once it can be read`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.archiveUnreadable = true
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.archiveLoadFailed)

            repository.archiveUnreadable = false
            viewModel.selectArchiveRoot(rootUri)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.archiveLoadFailed)
            assertEquals(listOf("Insurance"), viewModel.uiState.folders.map { it.name })
        }

    @Test
    fun `until the stored choice is read, it is open whether there is an archive`() =
        runTest(mainDispatcherRule.dispatcher) {
            val stored = MutableSharedFlow<Uri?>()
            repository.archiveRootUri = stored
            repository.folders = listOf(insurance)
            val viewModel = viewModel()
            advanceUntilIdle()
            assertTrue(viewModel.uiState.isFindingArchive)

            // While the archive itself is being read, it is known already.
            val listing = CompletableDeferred<Unit>()
            repository.beforeListingDocuments = { listing.await() }
            stored.emit(rootUri)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.isFindingArchive)
            assertSame(rootUri, viewModel.uiState.rootUri)
            listing.complete(Unit)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.isFindingArchive)
        }

    @Test
    fun `an archive can be chosen after the settings could not be read`() =
        runTest(mainDispatcherRule.dispatcher) {
            // What the repository does then: it reports no archive, and nothing more after that.
            repository.archiveRootUri = flowOf(null)
            repository.folders = listOf(insurance)
            val viewModel = viewModel()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.isFindingArchive)

            viewModel.selectArchiveRoot(rootUri)
            advanceUntilIdle()

            assertSame(rootUri, viewModel.uiState.rootUri)
            assertEquals(listOf("Insurance"), viewModel.uiState.folders.map { it.name })
        }

    @Test
    fun `nothing of the previous archive can be changed after a failed switch`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val document = viewModel.uiState.documents.single()
            viewModel.beginRename(document)
            viewModel.requestDelete(document)
            repository.archiveUnreadable = true

            viewModel.selectArchiveRoot(mock(Uri::class.java))
            advanceUntilIdle()

            assertTrue(viewModel.uiState.archiveLoadFailed)
            assertNull(viewModel.uiState.documentBeingRenamed)
            assertNull(viewModel.uiState.documentPendingDeletion)
            assertEquals(emptyList<ArchiveDocument>(), viewModel.uiState.documents)
            assertEquals(emptyList<ArchiveFolder>(), viewModel.uiState.folders)
            assertNull(viewModel.uiState.rootName)
        }

    @Test
    fun `a switch closes the details dialog`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithDocument()
        viewModel.beginEditDetails(viewModel.uiState.documents.single())
        repository.archiveUnreadable = true

        viewModel.selectArchiveRoot(mock(Uri::class.java))
        advanceUntilIdle()

        assertNull(viewModel.uiState.documentBeingEdited)
    }

    @Test
    fun `a pending scan survives a switch to another archive`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithDocument()
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))

        viewModel.selectArchiveRoot(mock(Uri::class.java))
        advanceUntilIdle()

        assertSame(scanUri, viewModel.uiState.pendingScanUri)
    }

    @Test
    fun `a change that waited for a switch leaves nothing of the previous archive`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val reloaded = CompletableDeferred<Unit>()
            repository.beforeReconciling = { reloaded.await() }
            viewModel.updateFolderColor(insurance, FolderColor.RED)
            advanceUntilIdle()

            viewModel.selectArchiveRoot(mock(Uri::class.java))
            viewModel.createFolder("Phone")
            advanceUntilIdle()
            repository.archiveUnreadable = true
            reloaded.complete(Unit)
            advanceUntilIdle()

            assertTrue(repository.folders.any { it.name == "Phone" })
            assertTrue(viewModel.uiState.archiveLoadFailed)
            assertNull(viewModel.uiState.scanFolder)
        }

    @Test
    fun `a waiting change leaves the error of the one before it on screen`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val saving = CompletableDeferred<Unit>()
            repository.beforeSaving = { saving.await() }
            repository.saveFailure = IllegalStateException("Disk full")
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            viewModel.savePendingScan("Letter", DocumentDetails(), suggestionSeen = false)
            advanceUntilIdle()
            val reloaded = CompletableDeferred<Unit>()
            repository.beforeReconciling = { reloaded.await() }

            viewModel.updateFolderColor(insurance, FolderColor.RED)
            saving.complete(Unit)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.isLoading)
            assertEquals("Could not save document: Disk full", viewModel.shownMessage())
            reloaded.complete(Unit)
        }

    @Test
    fun `another archive does not inherit the selected folder while it is still loading`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            viewModel.selectFolder(insurance)
            advanceUntilIdle()
            repository.folders = listOf(ArchiveFolder("Medical"), taxes)
            repository.foldersStillLoading += "Taxes"

            viewModel.selectArchiveRoot(mock(Uri::class.java))
            advanceUntilIdle()

            assertEquals("Medical", viewModel.uiState.scanFolder?.name)
            assertNull(viewModel.uiState.searchFilter.folderName)
        }

    @Test
    fun `a scan saved while the archive is being reloaded keeps its details`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val reloaded = CompletableDeferred<Unit>()
            repository.beforeReconciling = { reloaded.await() }
            viewModel.updateFolderColor(insurance, FolderColor.RED)
            advanceUntilIdle()

            viewModel.selectFolder(insurance)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.isLoading)
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            viewModel.savePendingScan("Letter", DocumentDetails(kind = "Rechnung"), suggestionSeen = false)
            advanceUntilIdle()
            reloaded.complete(Unit)
            advanceUntilIdle()

            val letter = viewModel.uiState.documents.single()
            assertEquals("Letter.pdf", letter.name)
            assertEquals(setOf(letter.uri.toString()), repository.storedDetails)
            assertFalse(viewModel.uiState.isLoading)
        }

    @Test
    fun `a load keeps the details of a document that a backup restores meanwhile`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.storedDetails += "gone"
            repository.beforeListingDocuments = { repository.storedDetails += "restored" }

            viewModelWithDocument()

            assertEquals(setOf("restored"), repository.storedDetails)
        }

    @Test
    fun `a reload the user has not asked for shows new documents but neither fails nor hides a message`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val message = UiText(R.string.backup_location_removed)
            viewModel.showMessage(message)
            repository.archiveUnreadable = true
            viewModel.reloadQuietly()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.archiveLoadFailed)
            assertEquals(1, viewModel.uiState.documents.size)

            // Made up for when the user opens the app again.
            repository.archiveUnreadable = false
            repository.documents["Insurance"] = repository.documents.getValue("Insurance") +
                ArchiveDocument("Restored.pdf", mock(Uri::class.java), 2L, folderName = "Insurance")
            viewModel.appOpened()
            advanceUntilIdle()
            assertEquals(2, viewModel.uiState.documents.size)
            assertEquals(message, viewModel.uiState.message)
        }

    @Test
    fun `an operation that waits for a quiet reload already shows as busy`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            val reloaded = CompletableDeferred<Unit>()
            repository.beforeReconciling = { reloaded.await() }
            viewModel.reloadQuietly()
            advanceUntilIdle()
            assertFalse(viewModel.uiState.isLoading)

            viewModel.createFolder("Phone")
            advanceUntilIdle()
            assertTrue(viewModel.uiState.isLoading)
            reloaded.complete(Unit)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.isLoading)
        }

    /** Has loaded one document in "Insurance", besides any folders the archive already has. */
    private fun TestScope.viewModelWithDocument(): ArchiveViewModel {
        repository.archiveUnreadable = false
        repository.folders = (repository.folders + insurance).distinctBy { it.name }
        repository.documents["Insurance"] =
            listOf(ArchiveDocument("Policy.pdf", mock(Uri::class.java), 1L, folderName = "Insurance"))
        repository.root.value = rootUri
        return viewModel().also { advanceUntilIdle() }
    }

    @Test
    fun `matches in the text appear once they are there, and those by name do not wait`() =
        runTest(mainDispatcherRule.dispatcher) {
            val result = CompletableDeferred<List<ArchiveDocument>>()
            textResults["cable"] = flow { emit(result.await()) }
            val viewModel = viewModelWithDocument()
            val policy = viewModel.uiState.documents
            assertEquals(emptyList<ArchiveDocument>(), viewModel.foundInText)

            viewModel.updateSearchQuery("cable")
            assertEquals("cable", viewModel.uiState.searchFilter.query)
            advanceUntilIdle()
            assertNull(viewModel.foundInText)

            result.complete(policy)
            advanceUntilIdle()
            assertEquals(policy, viewModel.foundInText)

            viewModel.updateSearchQuery("")
            assertEquals(emptyList<ArchiveDocument>(), viewModel.foundInText)
        }

    @Test
    fun `a late result for an earlier input is never shown for a later one`() =
        runTest(mainDispatcherRule.dispatcher) {
            val slow = CompletableDeferred<List<ArchiveDocument>>()
            // Does not even notice that nobody waits for it any more.
            textResults["ca"] = flow { emit(withContext(NonCancellable) { slow.await() }) }
            textResults["cable"] = flowOf(emptyList())
            val viewModel = viewModelWithDocument()
            val policy = viewModel.uiState.documents

            viewModel.updateSearchQuery("ca")
            advanceUntilIdle()
            viewModel.updateSearchQuery("cable")
            advanceUntilIdle()
            slow.complete(policy)
            advanceUntilIdle()

            assertEquals(emptyList<ArchiveDocument>(), viewModel.foundInText)
        }

    @Test
    fun `matches in the text are looked up again for another filter, order or list of documents`() =
        runTest(mainDispatcherRule.dispatcher) {
            val results = Channel<List<ArchiveDocument>>()
            textResults["cable"] = flow { emit(results.receive()) }
            val viewModel = viewModelWithDocument()
            val policy = viewModel.uiState.documents
            suspend fun assertLookedUpAgain(change: () -> Unit) {
                results.send(policy)
                advanceUntilIdle()
                assertEquals(policy, viewModel.foundInText)
                change()
                advanceUntilIdle()
                assertNull(viewModel.foundInText)
            }
            viewModel.updateSearchQuery("cable")

            assertLookedUpAgain { viewModel.updateSortOrder(DocumentSortOrder.NAME_ASCENDING) }
            assertLookedUpAgain { viewModel.updateKindFilter(DetailFilter("Rechnung")) }
            assertLookedUpAgain {
                repository.documents["Insurance"] =
                    policy + ArchiveDocument("Cable.pdf", mock(Uri::class.java), 2L, folderName = "Insurance")
                viewModel.reloadQuietly()
            }
            assertLookedUpAgain { repository.root.value = mock(Uri::class.java) }
        }

    @Test
    fun `a reload keeps the matches in the text to which it makes no difference`() =
        runTest(mainDispatcherRule.dispatcher) {
            val uris = List(5) { mock(Uri::class.java) }
            fun document(id: Int, name: String, sender: String? = "Muster") = ArchiveDocument(
                name, uris[id], lastModified = 10L - id, folderName = "Insurance", metadataId = id.toLong(), sender = sender
            )
            val results = Channel<List<ArchiveDocument>>()
            textResults["cable muster"] = flow { emit(results.receive()) }
            val viewModel = viewModelWithDocument()
            suspend fun reload(vararg documents: ArchiveDocument) {
                repository.documents["Insurance"] = documents.toList()
                viewModel.reloadQuietly()
                advanceUntilIdle()
            }
            val before = listOf(document(0, "A.pdf"), document(1, "B.pdf"), document(2, "C.pdf"), document(3, "D.pdf"))
            reload(*before.toTypedArray())
            viewModel.updateSearchQuery("cable muster")
            results.send(before)
            advanceUntilIdle()
            assertEquals(before, viewModel.foundInText)

            // One is renamed, one is deleted, one is found by its name now, one needs its text for another
            // word too, and one is new.
            val renamed = document(0, "Renamed.pdf")
            val named = document(2, "Cable.pdf")
            val needsMore = document(3, "D.pdf", sender = null)
            val new = document(4, "New.pdf")
            reload(renamed, named, needsMore, new)
            assertEquals(listOf(renamed), viewModel.foundInText)
            results.send(listOf(renamed, needsMore, new))
            advanceUntilIdle()
            assertEquals(listOf(renamed, needsMore, new), viewModel.foundInText)

            // Whether there are others is not known yet.
            reload(named)
            assertNull(viewModel.foundInText)
        }

    @Test
    fun `the search works without the texts if they cannot be read, and does not say that they lack a match`() =
        runTest(mainDispatcherRule.dispatcher) {
            textResults["cable"] = flow { throw IOException("cable in a private letter") }
            val viewModel = viewModelWithDocument()

            viewModel.updateSearchQuery("cable")
            advanceUntilIdle()

            assertNull(viewModel.foundInText)
            assertTrue(ShadowLog.getLogs().none { "private letter" in "${it.msg} ${it.throwable}" })
        }

    @Test
    fun `after a passing failure, the texts and the numbers come by themselves`() =
        runTest(mainDispatcherRule.dispatcher) {
            var failures = 0
            fun failTwice() {
                if (failures++ < 2) throw IOException()
            }
            val viewModel = viewModelWithDocument()
            val policy = viewModel.uiState.documents
            textResults["cable"] = flow {
                failTwice()
                emit(policy)
            }
            viewModel.updateSearchQuery("cable")
            advanceUntilIdle()
            assertEquals(policy, viewModel.foundInText)

            failures = 0
            repository.progressOf = {
                flow {
                    failTwice()
                    emit(ReadingProgress(read = 1, unread = 3))
                }
            }
            repository.root.value = mock(Uri::class.java)
            advanceUntilIdle()
            assertEquals(3, viewModel.uiState.unreadInSearch)
        }

    @Test
    fun `the search says how many documents are unread, until all are read`() =
        runTest(mainDispatcherRule.dispatcher) {
            val progress = MutableStateFlow(ReadingProgress(read = 1, unread = 3))
            repository.progressOf = { progress }
            val viewModel = viewModelWithDocument()
            assertEquals("No search", 0, viewModel.uiState.unreadInSearch)

            viewModel.updateSearchQuery("cable")
            assertEquals(3, viewModel.uiState.unreadInSearch)
            viewModel.updateSearchQuery("  ")
            assertEquals("No search", 0, viewModel.uiState.unreadInSearch)
            viewModel.updateSearchQuery("cable")

            progress.value = ReadingProgress(read = 3, unread = 0, unreadable = listOf(UnreadableDocument("A.pdf", "B")))
            advanceUntilIdle()
            assertEquals(0, viewModel.uiState.unreadInSearch)
        }

    @Test
    fun `before the archive has loaded, the search has no notice and the settings show what is known`() =
        runTest(mainDispatcherRule.dispatcher) {
            val listed = CompletableDeferred<Unit>()
            val progress = MutableStateFlow(ReadingProgress(read = 0, unread = 0))
            repository.progressOf = { progress }
            repository.folders = listOf(insurance)
            repository.beforeListingDocuments = { listed.await() }
            val viewModel = viewModel()
            advanceUntilIdle()
            assertNull("No archive", viewModel.uiState.shownReadingProgress)

            repository.root.value = rootUri
            viewModel.updateSearchQuery("cable")
            advanceUntilIdle()
            assertNull("Not known to be empty yet", viewModel.uiState.shownReadingProgress)
            progress.value = ReadingProgress(read = 1, unread = 3)
            advanceUntilIdle()
            assertEquals(progress.value, viewModel.uiState.shownReadingProgress)
            assertEquals(0, viewModel.uiState.unreadInSearch)

            listed.complete(Unit)
            advanceUntilIdle()
            assertEquals(3, viewModel.uiState.unreadInSearch)
            // It stays while the user changes something and the archive is loaded again.
            repository.beforeListingDocuments = { awaitCancellation() }
            viewModel.createFolder("New")
            advanceUntilIdle()
            assertTrue(viewModel.uiState.isLoading)
            assertEquals(3, viewModel.uiState.unreadInSearch)
        }

    @Test
    fun `an empty archive is shown as such once it has loaded`() = runTest(mainDispatcherRule.dispatcher) {
        repository.root.value = rootUri
        val viewModel = viewModel()
        viewModel.updateSearchQuery("cable")
        advanceUntilIdle()

        assertEquals(ReadingProgress(read = 0, unread = 0), viewModel.uiState.shownReadingProgress)
        assertEquals(0, viewModel.uiState.unreadInSearch)
    }

    @Test
    fun `the numbers of the previous archive are never shown for another one`() =
        runTest(mainDispatcherRule.dispatcher) {
            val late = CompletableDeferred<Unit>()
            val otherUri = mock(Uri::class.java)
            repository.progressOf = { uri ->
                flow {
                    if (uri == rootUri) {
                        emit(ReadingProgress(read = 1, unread = 3))
                        // Does not even notice that nobody waits for it any more.
                        withContext(NonCancellable) { late.await() }
                        emit(ReadingProgress(read = 2, unread = 2))
                    } else {
                        awaitCancellation()
                    }
                }
            }
            val viewModel = viewModelWithDocument()
            viewModel.updateSearchQuery("cable")
            assertEquals(3, viewModel.uiState.unreadInSearch)

            repository.root.value = otherUri
            advanceUntilIdle()
            assertEquals(otherUri, viewModel.uiState.rootUri)
            assertNull(viewModel.uiState.shownReadingProgress)
            late.complete(Unit)
            advanceUntilIdle()
            assertNull(viewModel.uiState.shownReadingProgress)
            assertEquals(0, viewModel.uiState.unreadInSearch)
        }

    @Test
    fun `numbers that cannot be read are not shown, and the archive is`() = runTest(mainDispatcherRule.dispatcher) {
        repository.progressOf = {
            flow {
                emit(ReadingProgress(read = 1, unread = 3))
                throw IOException("private letter")
            }
        }
        val viewModel = viewModelWithDocument()

        assertNull(viewModel.uiState.shownReadingProgress)
        assertEquals(1, viewModel.uiState.documents.size)
        assertTrue(ShadowLog.getLogs().none { "private letter" in "${it.msg} ${it.throwable}" })
    }

    @Test
    fun `search and folder changes made while the archive is loading stay`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            val documentsRead = CompletableDeferred<Unit>()
            repository.beforeListingDocuments = { documentsRead.await() }
            val dateFilter = DocumentDateFilter(
                DocumentDateField.CREATED_AT,
                LocalDate.of(2025, 6, 1),
                LocalDate.of(2025, 7, 1)
            )

            viewModel.selectArchiveRoot(rootUri)
            advanceUntilIdle()
            viewModel.selectFolder(taxes)
            viewModel.updateSearchQuery("policy")
            viewModel.updateSortOrder(DocumentSortOrder.NAME_ASCENDING)
            viewModel.updateDateFilter(dateFilter)
            assertTrue(viewModel.uiState.isLoading)
            documentsRead.complete(Unit)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.isLoading)
            assertEquals(taxes, viewModel.uiState.scanFolder)
            assertEquals(
                DocumentSearchFilter("policy", "Taxes", dateFilter, DocumentSortOrder.NAME_ASCENDING),
                viewModel.uiState.searchFilter
            )
        }

    @Test
    fun `a folder chosen while a new one is being loaded stays selected`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            val documentsRead = CompletableDeferred<Unit>()
            repository.beforeListingDocuments = { documentsRead.await() }

            viewModel.createFolder("Phone")
            advanceUntilIdle()
            viewModel.selectFolder(taxes)
            documentsRead.complete(Unit)
            advanceUntilIdle()

            assertEquals(taxes, viewModel.uiState.scanFolder)
            assertEquals("Taxes", viewModel.uiState.searchFilter.folderName)
        }

    @Test
    fun `a folder chosen while a new one waits to be created stays selected`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance, taxes)
            val viewModel = viewModelWithDocument()
            val documentsRead = CompletableDeferred<Unit>()
            repository.beforeListingDocuments = { documentsRead.await() }
            viewModel.updateFolderColor(insurance, FolderColor.RED)
            advanceUntilIdle()

            viewModel.createFolder("Phone")
            viewModel.selectFolder(taxes)
            documentsRead.complete(Unit)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.folders.any { it.name == "Phone" })
            assertEquals(taxes, viewModel.uiState.scanFolder)
        }

    @Test
    fun `a folder chosen while loading is dropped if it is gone`() = runTest(mainDispatcherRule.dispatcher) {
        repository.folders = listOf(insurance, taxes)
        val viewModel = viewModelWithDocument()
        val documentsRead = CompletableDeferred<Unit>()
        repository.beforeListingDocuments = { documentsRead.await() }
        repository.folders = listOf(insurance)

        viewModel.selectArchiveRoot(rootUri)
        advanceUntilIdle()
        viewModel.selectFolder(taxes)
        documentsRead.complete(Unit)
        advanceUntilIdle()

        assertEquals(insurance, viewModel.uiState.scanFolder)
        assertNull(viewModel.uiState.searchFilter.folderName)
    }

    @Test
    fun `search filter changes are stored in view model state`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModel()
            advanceUntilIdle()
            val dateFilter = DocumentDateFilter(
                DocumentDateField.CREATED_AT,
                LocalDate.of(2025, 6, 1),
                LocalDate.of(2025, 7, 1)
            )

            viewModel.updateSearchQuery("policy")
            viewModel.updateFolderFilter("Insurance")
            viewModel.updateSortOrder(DocumentSortOrder.UPDATED_NEWEST)
            viewModel.updateDateFilter(dateFilter)

            assertEquals("policy", viewModel.uiState.searchFilter.query)
            assertEquals("Insurance", viewModel.uiState.searchFilter.folderName)
            assertEquals(
                DocumentSortOrder.UPDATED_NEWEST,
                viewModel.uiState.searchFilter.sortOrder
            )
            assertEquals(dateFilter, viewModel.uiState.searchFilter.dateFilter)

            viewModel.updateKindFilter(DetailFilter("Rechnung"))
            viewModel.updateSenderFilter(DetailFilter("Vodafone", null))
            assertEquals(DetailFilter("Rechnung"), viewModel.uiState.searchFilter.kinds)
            assertEquals(DetailFilter("Vodafone", null), viewModel.uiState.searchFilter.senders)

            viewModel.resetFilters()
            assertEquals(
                DocumentSearchFilter(sortOrder = DocumentSortOrder.UPDATED_NEWEST),
                viewModel.uiState.searchFilter
            )
        }

    @Test
    fun `filters for kind and sender survive a reload but not a switch to another archive`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithDocument()
            viewModel.updateSearchQuery("policy")
            viewModel.updateKindFilter(DetailFilter("Rechnung"))
            viewModel.updateSenderFilter(DetailFilter("Vodafone"))
            viewModel.updateFolderColor(insurance, FolderColor.RED)
            advanceUntilIdle()
            // No document has them. The user removes them, not the app.
            assertEquals(DetailFilter("Rechnung"), viewModel.uiState.searchFilter.kinds)
            assertEquals(DetailFilter("Vodafone"), viewModel.uiState.searchFilter.senders)

            viewModel.selectArchiveRoot(mock(Uri::class.java))
            advanceUntilIdle()

            assertEquals(DocumentSearchFilter(query = "policy"), viewModel.uiState.searchFilter)
        }

    @Test
    fun `changing folder color refreshes folder and scan folder`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.updateFolderColor(insurance, FolderColor.PURPLE)
            advanceUntilIdle()

            assertEquals(FolderColor.PURPLE, viewModel.uiState.folders.single().color)
            assertEquals(FolderColor.PURPLE, viewModel.uiState.scanFolder?.color)
            assertEquals("Folder color updated", viewModel.shownMessage())
        }

    @Test
    fun `a message follows the language, except for technical text`() =
        runTest(mainDispatcherRule.dispatcher) {
            val document = ArchiveDocument("Old.pdf", documentUri, 1L, insurance.name)
            repository.folders = listOf(insurance)
            repository.documents[insurance.name] = listOf(document)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.beginRename(document)

            repository.renameFailure = ArchiveException(R.string.cause_name_taken, "New.pdf")
            viewModel.renameDocument("New")
            advanceUntilIdle()
            assertEquals(
                "Das Dokument konnte nicht umbenannt werden: " +
                    "Es gibt bereits ein Dokument mit dem Namen „New.pdf“",
                viewModel.shownMessage("de-DE")
            )

            repository.renameFailure = IOException("provider refused")
            viewModel.renameDocument("New")
            advanceUntilIdle()
            assertEquals(
                "Das Dokument konnte nicht umbenannt werden: provider refused",
                viewModel.shownMessage("de-DE")
            )
        }

    @Test
    fun `an error does not outlive the dialog it belongs to`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            repository.saveFailure = IOException("provider refused")
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            viewModel.savePendingScan("Letter", DocumentDetails(), suggestionSeen = true)
            advanceUntilIdle()

            viewModel.cancelPendingScan()

            assertNull(viewModel.uiState.message)
        }

    @Test
    fun `saving a sender the user entered teaches its marks, not the name of the document`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithScan("www.musterfunk.de")

            viewModel.savePendingScan("Phone bill", DocumentDetails(sender = "Musterfunk"), suggestionSeen = false)
            advanceUntilIdle()

            assertEquals(listOf("Musterfunk" to listOf(domain)), taught.lessons)
            assertEquals("Phone bill.pdf", viewModel.uiState.documents.single().name)
        }

    @Test
    fun `correcting only the case of a recognised sender teaches it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithScan("MUSTERFUNK MOBIL GMBH")
            assertEquals(SenderSuggestion("MUSTERFUNK MOBIL"), viewModel.uiState.senderSuggestion)

            viewModel.savePendingScan("Bill", DocumentDetails(sender = "Musterfunk Mobil"), suggestionSeen = true)
            advanceUntilIdle()

            val recognizedName = SenderMark(SenderMarkType.RECOGNIZED_SENDER, "MUSTERFUNK MOBIL")
            assertEquals(listOf("Musterfunk Mobil" to listOf(recognizedName)), taught.lessons)
        }

    @Test
    fun `replacing a learned suggestion tells which mark was misleading`() =
        runTest(mainDispatcherRule.dispatcher) {
            taught.all.value = listOf(LearnedSender(1, "Musterfunk", listOf(domain)))
            val viewModel = viewModelWithScan("www.musterfunk.de")

            viewModel.savePendingScan("Bill", DocumentDetails(sender = "Muster Shop"), suggestionSeen = true)
            advanceUntilIdle()

            assertEquals(listOf("Muster Shop" to listOf(domain)), taught.lessons)
            assertEquals(domain, taught.replaced)
        }

    @Test
    fun `a sender entered before the learned suggestion was there replaces nothing`() =
        runTest(mainDispatcherRule.dispatcher) {
            taught.all.value = listOf(LearnedSender(1, "Musterfunk", listOf(domain)))
            val viewModel = viewModelWithScan("www.musterfunk.de")

            viewModel.savePendingScan("Bill", DocumentDetails(sender = "Muster Shop"), suggestionSeen = false)
            advanceUntilIdle()

            assertEquals(listOf("Muster Shop" to listOf(domain)), taught.lessons)
            assertNull(taught.replaced)
        }

    @Test
    fun `replacing what the app recognised by itself replaces no learned sender`() =
        runTest(mainDispatcherRule.dispatcher) {
            taught.all.value = listOf(LearnedSender(1, "Muster Shop", listOf(domain)))
            val viewModel = viewModelWithScan("MUSTERFUNK MOBIL GMBH")

            viewModel.savePendingScan("Bill", DocumentDetails(sender = "Musterfunk"), suggestionSeen = true)
            advanceUntilIdle()

            assertEquals("Musterfunk", taught.lessons.single().first)
            assertNull(taught.replaced)
        }

    @Test
    fun `an unchanged suggestion in the spelling of an entry teaches nothing`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.documents[insurance.name] =
                listOf(ArchiveDocument("Bill.pdf", documentUri, 1L, sender = "Musterfunk Mobil"))
            val viewModel = viewModelWithScan("MUSTERFUNK MOBIL GMBH")
            assertEquals(SenderSuggestion("Musterfunk Mobil"), viewModel.uiState.senderSuggestion)

            viewModel.savePendingScan("Bill 2", DocumentDetails(sender = "Musterfunk Mobil"), suggestionSeen = true)
            advanceUntilIdle()

            assertEquals(emptyList<Any>(), taught.lessons)
            assertNull(viewModel.uiState.pendingScanUri)
        }

    @Test
    fun `an unchanged suggestion or an empty field teaches nothing`() =
        runTest(mainDispatcherRule.dispatcher) {
            taught.all.value = listOf(LearnedSender(1, "Musterfunk Mobil", listOf(domain)))
            listOf("Musterfunk Mobil", null).forEach { sender ->
                val viewModel = viewModelWithScan("www.musterfunk.de")
                assertEquals(SenderSuggestion("Musterfunk Mobil", domain), viewModel.uiState.senderSuggestion)

                viewModel.savePendingScan("Named after Someone", DocumentDetails(sender = sender), suggestionSeen = true)
                advanceUntilIdle()
                assertNull(viewModel.uiState.pendingScanUri)
            }

            assertEquals(emptyList<Any>(), taught.lessons)
        }

    @Test
    fun `a cancelled scan and one that cannot be saved teach nothing`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithScan("www.musterfunk.de")
            repository.saveFailure = IOException("provider refused")
            viewModel.savePendingScan("Bill", DocumentDetails(sender = "Musterfunk"), suggestionSeen = false)
            advanceUntilIdle()
            viewModel.cancelPendingScan()
            advanceUntilIdle()

            assertEquals(emptyList<Any>(), taught.lessons)
        }

    @Test
    fun `a scan saved before recognition is done teaches nothing`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.beforeSaving = {
                pageText.complete("www.musterfunk.de")
                yield()
            }
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            val viewModel = viewModel()
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()

            viewModel.savePendingScan("Bill", DocumentDetails(sender = "Musterfunk"), suggestionSeen = false)
            advanceUntilIdle()

            assertEquals("Bill", repository.lastRequestedSaveName)
            assertEquals(emptyList<Any>(), taught.lessons)
        }

    @Test
    fun `the document is saved even if learning fails`() = runTest(mainDispatcherRule.dispatcher) {
        taught.failure = IOException("disk full at musterfunk.de")
        val viewModel = viewModelWithScan("www.musterfunk.de")

        viewModel.savePendingScan("Bill", DocumentDetails(sender = "Musterfunk"), suggestionSeen = false)
        advanceUntilIdle()

        assertEquals("Document saved as Bill.pdf", viewModel.shownMessage())
        assertNull(viewModel.uiState.pendingScanUri)
        // Marks are never logged, not even by way of an error.
        val logged = ShadowLog.getLogs().map { "${it.msg} ${it.throwable}" }
        assertTrue(logged.any { "Could not learn the sender" in it })
        assertTrue(logged.none { "musterfunk" in it })
    }

    @Test
    fun `learned senders apply to every archive`() = runTest(mainDispatcherRule.dispatcher) {
        taught.all.value = listOf(LearnedSender(1, "Musterfunk", listOf(domain)))
        readPage = { "www.musterfunk.de" }
        val viewModel = viewModel()
        advanceUntilIdle()

        // No archive at first, then one after the other.
        listOf(rootUri, mock(Uri::class.java)).forEach { archive ->
            repository.root.value = archive
            advanceUntilIdle()
            viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
            advanceUntilIdle()
            assertEquals(SenderSuggestion("Musterfunk", domain), viewModel.uiState.senderSuggestion)
            assertEquals(listOf("Musterfunk"), viewModel.uiState.senderSelection.entries)
        }
    }

    @Test
    fun `a deleted sender stays in the selection only while a document has it`() =
        runTest(mainDispatcherRule.dispatcher) {
            taught.all.value = listOf(
                LearnedSender(1, "Musterfunk", listOf(domain)),
                LearnedSender(2, "Muster Shop", listOf(SenderMark(SenderMarkType.DOMAIN, "shop.example")))
            )
            val document = ArchiveDocument("Bill.pdf", documentUri, 1L, insurance.name, sender = "Musterfunk")
            repository.documents[insurance.name] = listOf(document)
            val viewModel = viewModelWithScan("www.musterfunk.de")

            viewModel.deleteLearnedSender(1)
            viewModel.deleteLearnedSender(2)
            advanceUntilIdle()

            assertEquals(emptyList<LearnedSender>(), viewModel.uiState.learnedSenders)
            assertNull(viewModel.uiState.senderSuggestion)
            assertEquals(listOf("Musterfunk"), viewModel.uiState.senderSelection.entries)
            assertEquals(listOf(document), viewModel.uiState.documents)
        }

    @Test
    fun `a sender deleted while a new folder is being loaded stays deleted`() =
        runTest(mainDispatcherRule.dispatcher) {
            repository.folders = listOf(insurance)
            repository.root.value = rootUri
            taught.all.value = listOf(LearnedSender(1, "Musterfunk", listOf(domain)))
            val viewModel = viewModel()
            advanceUntilIdle()
            val documentsRead = CompletableDeferred<Unit>()
            repository.beforeListingDocuments = { documentsRead.await() }

            viewModel.createFolder("Phone")
            advanceUntilIdle()
            viewModel.deleteLearnedSender(1)
            advanceUntilIdle()
            documentsRead.complete(Unit)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.folders.any { it.name == "Phone" })
            assertEquals(emptyList<LearnedSender>(), viewModel.uiState.learnedSenders)
        }

    @Test
    fun `deleting a learned sender does not end the loading of the archive`() =
        runTest(mainDispatcherRule.dispatcher) {
            val documentsRead = CompletableDeferred<Unit>()
            repository.folders = listOf(insurance)
            repository.beforeListingDocuments = { documentsRead.await() }
            repository.root.value = rootUri
            taught.all.value = listOf(LearnedSender(1, "Musterfunk", listOf(domain)))
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.deleteLearnedSender(1)
            advanceUntilIdle()

            assertEquals(emptyList<LearnedSender>(), viewModel.uiState.learnedSenders)
            assertTrue(viewModel.uiState.isLoading)
            documentsRead.complete(Unit)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.isLoading)
        }

    @Test
    fun `a learned sender that cannot be deleted stays, with a message`() =
        runTest(mainDispatcherRule.dispatcher) {
            taught.all.value = listOf(LearnedSender(1, "Musterfunk", listOf(domain)))
            taught.failure = IOException("disk full")
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.deleteLearnedSender(1)
            advanceUntilIdle()

            assertEquals("Could not delete learned sender: disk full", viewModel.shownMessage())
            assertEquals(listOf("Musterfunk"), viewModel.uiState.learnedSenders.map { it.name })
        }

    @Test
    fun `editing details teaches nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val document = ArchiveDocument("Bill.pdf", documentUri, 1L, insurance.name)
        repository.documents[insurance.name] = listOf(document)
        repository.folders = listOf(insurance)
        repository.root.value = rootUri
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.beginEditDetails(document)
        viewModel.updateDocumentDetails(DocumentDetails(sender = "Musterfunk"))
        advanceUntilIdle()

        assertEquals("Musterfunk", viewModel.uiState.documents.single().sender)
        assertEquals(emptyList<Any>(), taught.lessons)
    }

    @Test
    fun `scanning works when the learned senders cannot be read`() =
        runTest(mainDispatcherRule.dispatcher) {
            learnedSenders = object : LearnedSenders by FakeLearnedSenders() {
                override val all = flow<List<LearnedSender>> { throw IOException("disk error") }
            }
            val viewModel = viewModelWithScan("Musterfunk GmbH")

            assertEquals(SenderSuggestion("Musterfunk"), viewModel.uiState.senderSuggestion)
        }

    /** The page of the scan says [text], and recognition is done. */
    private fun TestScope.viewModelWithScan(text: String): ArchiveViewModel {
        readPage = { text }
        repository.folders = listOf(insurance)
        repository.root.value = rootUri
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.scanAndSave(viewModel: ArchiveViewModel) {
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        viewModel.savePendingScan("Letter", DocumentDetails(), suggestionSeen = true)
        advanceUntilIdle()
    }

    /** An archive with "Insurance" and "Taxes", which the list is filtered by none of. */
    private fun TestScope.viewModelWithFolders(): ArchiveViewModel {
        repository.folders = listOf(insurance, taxes)
        repository.root.value = rootUri
        return viewModel().also { advanceUntilIdle() }
    }

    /** Has the app import a PDF with each of these [names], and waits until it has the copies. */
    private suspend fun TestScope.import(viewModel: ArchiveViewModel, vararg names: String) {
        viewModel.importPdfs(names.map { files.put("$it.pdf", samplePdf(it)) }).join()
        advanceUntilIdle()
    }

    private fun TestScope.save(viewModel: ArchiveViewModel, name: String = "Letter") {
        viewModel.savePendingScan(name, DocumentDetails(), suggestionSeen = true)
        advanceUntilIdle()
    }

    private val files by lazy { SampleFiles(temporaryFolder.newFolder()) }

    private fun copies() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "imports").listFiles().orEmpty().size

    /** They are deleted on another thread, one after the other. */
    private fun TestScope.assertCopiesBecome(expected: Int) {
        val end = System.currentTimeMillis() + 5_000
        while (copies() != expected && System.currentTimeMillis() < end) {
            Thread.sleep(10)
            advanceUntilIdle()
        }
        assertEquals(expected, copies())
    }

    private fun ArchiveViewModel.shownImport() = uiState.importRow.run { current?.let { "${it.originalName} $position/$total" } }

    @Test
    fun `imports come in their order, and later ones at the end`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A", "B")
        assertEquals("A.pdf 1/2", viewModel.shownImport())
        import(viewModel, "C")
        assertEquals("A.pdf 1/3", viewModel.shownImport())
        save(viewModel)
        assertEquals("B.pdf 2/3", viewModel.shownImport())
        assertNull(viewModel.shownMessage())
        viewModel.skipImport()
        advanceUntilIdle()
        assertEquals("C.pdf 3/3", viewModel.shownImport())
        assertCopiesBecome(1)
        save(viewModel)
        assertEquals("PDFs saved: 2, skipped: 1", viewModel.shownMessage())
        assertEquals(ImportRow(), viewModel.uiState.importRow)
        assertCopiesBecome(0)
    }

    @Test
    fun `the next import goes to the folder of the previous one, not to the one of the filter`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithFolders()
            viewModel.updateFolderFilter("Insurance")
            import(viewModel, "A", "B")
            assertEquals("Insurance", viewModel.uiState.scanFolder?.name)
            viewModel.chooseScanFolder(taxes)
            save(viewModel)
            assertEquals("Taxes", viewModel.uiState.scanFolder?.name)
            // What was only chosen does not count.
            viewModel.chooseScanFolder(insurance)
            import(viewModel, "C")
            viewModel.skipImport()
            advanceUntilIdle()
            assertEquals("Taxes", viewModel.uiState.scanFolder?.name)
            save(viewModel)

            import(viewModel, "D")
            assertEquals("Insurance", viewModel.uiState.scanFolder?.name)
        }

    @Test
    fun `a scan between two imports follows its own rule for the folder`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        viewModel.updateFolderFilter("Insurance")
        import(viewModel, "A", "B")
        viewModel.chooseScanFolder(taxes)
        save(viewModel)
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        advanceUntilIdle()
        assertEquals("Insurance", viewModel.uiState.scanFolder?.name)
        assertNull(viewModel.shownImport())
        save(viewModel, "Scan")
        assertEquals("B.pdf 2/2", viewModel.shownImport())
        assertEquals("Taxes", viewModel.uiState.scanFolder?.name)
    }

    @Test
    fun `another archive does not get the folder of the row`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A", "B")
        viewModel.chooseScanFolder(taxes)
        save(viewModel)
        repository.root.value = mock(Uri::class.java)
        advanceUntilIdle()
        assertNull(viewModel.uiState.importRow.folder)
        assertEquals("B.pdf 2/2", viewModel.shownImport())
        assertEquals("Insurance", viewModel.uiState.scanFolder?.name)
    }

    @Test
    fun `cancelling all leaves a scan in front of the row alone`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A", "B")
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        viewModel.cancelAllImports()
        viewModel.skipImport()
        advanceUntilIdle()
        assertSame(scanUri, viewModel.uiState.pendingScanUri)
        assertEquals(2, viewModel.uiState.importRow.left.size)
        viewModel.cancelPendingScan()
        advanceUntilIdle()
        assertEquals("A.pdf 1/2", viewModel.shownImport())
        assertEquals(2, copies())

        viewModel.cancelAllImports()
        advanceUntilIdle()
        assertNull(viewModel.uiState.pendingScanUri)
        assertEquals("PDFs saved: 0, skipped: 2", viewModel.shownMessage())
        assertCopiesBecome(0)
    }

    @Test
    fun `cancelling a single import says nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A")
        viewModel.cancelPendingScan()
        advanceUntilIdle()
        assertNull(viewModel.shownMessage())
        import(viewModel, "B")
        assertEquals("B.pdf 1/1", viewModel.shownImport())
        assertCopiesBecome(1)
    }

    @Test
    fun `while an import is being saved, it cannot be left out`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A", "B")
        val gate = CompletableDeferred<Unit>()
        repository.beforeSaving = { gate.await() }
        save(viewModel)
        viewModel.skipImport()
        viewModel.cancelAllImports()
        advanceUntilIdle()
        assertEquals("A.pdf 1/2", viewModel.shownImport())
        assertEquals(2, copies())
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("B.pdf 2/2", viewModel.shownImport())
        assertCopiesBecome(1)
    }

    @Test
    fun `a scan that returns while an import is being saved stays open`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A")
        val gate = CompletableDeferred<Unit>()
        repository.beforeSaving = { gate.await() }
        save(viewModel)
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        gate.complete(Unit)
        advanceUntilIdle()
        assertSame(scanUri, viewModel.uiState.pendingScanUri)
        // It would look like an error in the dialog of the scan, which stays open.
        assertNull(viewModel.shownMessage())
        assertCopiesBecome(0)
        viewModel.cancelPendingScan()
        advanceUntilIdle()
        assertEquals("Document saved as Letter.pdf", viewModel.shownMessage())
    }

    @Test
    fun `an import that could not be saved behind a scan is not lost`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A", "B")
        val gate = CompletableDeferred<Unit>()
        repository.beforeSaving = { gate.await() }
        repository.saveFailure = IOException("disk error")
        save(viewModel)
        viewModel.prepareScannedPdf(scanUri, listOf(pageUri))
        gate.complete(Unit)
        advanceUntilIdle()
        viewModel.cancelPendingScan()
        advanceUntilIdle()
        assertEquals("A.pdf 1/2", viewModel.shownImport())
        assertEquals(2, copies())
    }

    @Test
    fun `an import that arrives while the last one is being decided belongs to the same row`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = viewModelWithFolders()
            import(viewModel, "A")
            val gate = CountDownLatch(1)
            files.onRead = { gate.await(20, TimeUnit.SECONDS) }
            val arrival = viewModel.importPdfs(listOf(files.put("B.pdf", samplePdf("B"))))
            save(viewModel)
            assertEquals("Document saved as Letter.pdf", viewModel.shownMessage())
            gate.countDown()
            arrival.join()
            advanceUntilIdle()
            assertEquals("B.pdf 2/2", viewModel.shownImport())
            save(viewModel)
            assertEquals("2 PDFs saved", viewModel.shownMessage())
        }

    @Test
    fun `an import that arrives after all were cancelled begins another row`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A", "B")
        val gate = CountDownLatch(1)
        files.onRead = { gate.await(20, TimeUnit.SECONDS) }
        val arrival = viewModel.importPdfs(listOf(files.put("C.pdf", samplePdf("C"))))
        viewModel.cancelAllImports()
        gate.countDown()
        arrival.join()
        advanceUntilIdle()
        assertEquals("C.pdf 1/1", viewModel.shownImport())
    }

    /** The answer to the first attempt was lost, and the user has entered something else since. */
    @Test
    fun `an import of a row that was saved before is named with its place`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A", "B")
        repository.isSavedElsewhere = true
        save(viewModel, "First")
        assertEquals("B.pdf 2/2", viewModel.shownImport())
        val notice = "This import was already saved as First.pdf in folder 'Insurance'"
        assertEquals(listOf(notice), viewModel.uiState.noticesInDialog.map { it.resolve(contextFor("en-US").resources) })
        repository.isSavedElsewhere = false
        save(viewModel)
        assertEquals("2 PDFs saved", viewModel.shownMessage())
        assertEquals(emptyList<UiText>(), viewModel.uiState.noticesInDialog)
    }

    @Test
    fun `a tap on a document just when an import opens does not close it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModelWithFolders()
        import(viewModel, "A")
        val document = ArchiveDocument("Policy.pdf", documentUri, 10L)
        viewModel.beginRename(document)
        viewModel.beginEditDetails(document)
        assertEquals("A.pdf 1/1", viewModel.shownImport())
        assertNull(viewModel.uiState.documentBeingRenamed)
        assertNull(viewModel.uiState.documentBeingEdited)
        save(viewModel)
        assertCopiesBecome(0)
    }

    /** Creates a folder through the dialog. */
    private fun ArchiveViewModel.createFolder(name: String, color: FolderColor = FolderColor.BLUE) {
        beginNewFolder()
        changeNewFolder(name, color)
        createNewFolder()
    }

    private fun ArchiveViewModel.newFolderError() =
        uiState.newFolder?.error?.resolve(contextFor("en-US").resources)

    private fun ArchiveViewModel.shownMessage(phoneLanguages: String = "en-US") =
        uiState.message?.resolve(contextFor(phoneLanguages).resources)

    private fun ArchiveViewModel.shownFailures() =
        uiState.incompleteChange?.failures?.map { it.resolve(contextFor("en-US").resources) }

    /** Starts the app with what Android has kept of a scan for "Taxes". */
    private fun returnWithScan() = viewModel(
        SavedStateHandle(
            mapOf(
                "unsaved_scan" to UnsavedScan(
                    returningUri, listOf(returningPage), LocalDateTime.of(2026, 8, 29, 8, 0), returningRoot, "Taxes"
                ).toBundle()
            )
        )
    )

    private fun viewModel(savedState: SavedStateHandle = SavedStateHandle()) = ArchiveViewModel(
        repository = repository,
        documentRecognizer = DocumentRecognizer(
            reader = { page -> listOf(TextLine(readPage(page), 0, 0, 100, 20)) },
            today = { LocalDate.of(2026, 8, 30) }
        ),
        learnedSenders = learnedSenders,
        textSearch = textSearch,
        importStore = ImportStore(RuntimeEnvironment.getApplication()),
        // What is on the pages of an import makes no difference here.
        pdfPageDrawer = { throw UnreadablePdfException() },
        savedState = savedState,
        currentTime = { LocalDateTime.of(2026, 8, 30, 12, 34, 56) }
    )

    private class FakeLearnedSenders : LearnedSenders {
        override val all = MutableStateFlow(emptyList<LearnedSender>())
        val lessons = mutableListOf<Pair<String, List<SenderMark>>>()

        /** What the last lesson corrected. */
        var replaced: SenderMark? = null
        var failure: Exception? = null

        override suspend fun learn(name: String, marks: List<SenderMark>, replaced: SenderMark?) {
            failure?.let { throw it }
            if (marks.isNotEmpty()) lessons += name to marks
            this.replaced = replaced
        }

        override suspend fun delete(id: Long) {
            failure?.let { throw it }
            all.value = all.value.filterNot { it.id == id }
        }
    }

    private class FakeArchiveDataSource : ArchiveDataSource {
        val root = MutableStateFlow<Uri?>(null)
        override var archiveRootUri: Flow<Uri?> = root
        var folders: List<ArchiveFolder> = emptyList()
        val documents = mutableMapOf<String, List<ArchiveDocument>>()
        var archiveUnreadable = false
        val unreadableFolders = mutableSetOf<String>()
        val foldersStillLoading = mutableSetOf<String>()

        /** URIs of the documents that have stored details. */
        val storedDetails = mutableSetOf<String>()
        var beforeListingDocuments: suspend () -> Unit = {}
        var progressOf: (Uri) -> Flow<ReadingProgress> = { flowOf(ReadingProgress(read = 0, unread = 0)) }
        var beforeReconciling: suspend () -> Unit = {}
        var beforeSaving: suspend () -> Unit = {}
        var beforeCreatingFolder: suspend () -> Unit = {}
        var folderFailure: Exception? = null

        /** What each request to create a folder said about an earlier attempt. */
        val folderAttempts = mutableListOf<FolderAttempt?>()
        var saveFailure: Exception? = null
        var isSavedElsewhere = false
        var renameFailure: Exception? = null
        var deleteFailure: Exception? = null
        var lastRequestedSaveName: String? = null
        var lastRequestedRenameName: String? = null
        var lastSavedSource: Uri? = null
        var lastSavedDetails: DocumentDetails? = null
        var lastSavedFolder: String? = null

        /** What is stored for each archive. */
        val lastScanFolders = mutableMapOf<Uri, String>()
        var fateOfScan = ScanFate.UNSAVED
        var lastRenamedDocument: ArchiveDocument? = null
        var lastDeletedDocument: ArchiveDocument? = null
        var deletions = 0
        var failureAfterDeleting: Exception? = null

        override suspend fun selectArchiveRoot(uri: Uri) {
            root.value = uri
        }

        override suspend fun rootName(rootUri: Uri) = "My archive"

        override suspend fun lastScanFolder(rootUri: Uri) = lastScanFolders[rootUri]

        override suspend fun fateOfScan(sourceUri: Uri) = fateOfScan

        override suspend fun listFolders(rootUri: Uri): Listing<ArchiveFolder> {
            if (archiveUnreadable) throw ArchiveException(R.string.cause_archive_not_read)
            return Listing(folders.filterNot { it.name in foldersStillLoading }, foldersStillLoading.isEmpty())
        }

        override suspend fun createFolder(
            rootUri: Uri,
            requestedName: String,
            color: FolderColor,
            earlierAttempt: FolderAttempt?
        ): ArchiveFolder {
            folderAttempts += earlierAttempt
            beforeCreatingFolder()
            folderFailure?.let { throw it }
            val folder = ArchiveFolder(requestedName.trim(), color)
            folders = folders + folder
            return folder
        }

        override suspend fun updateFolderColor(
            rootUri: Uri,
            folder: ArchiveFolder,
            color: FolderColor
        ) {
            folders = folders.map { current ->
                if (current.name == folder.name) current.copy(color = color) else current
            }
        }

        override suspend fun listDocuments(
            rootUri: Uri,
            folder: ArchiveFolder
        ): Listing<ArchiveDocument> {
            beforeListingDocuments()
            if (folders.none { it.name == folder.name }) {
                throw ArchiveException(R.string.cause_folder_gone, folder.name)
            }
            if (folder.name in unreadableFolders) {
                throw ArchiveException(R.string.cause_folder_not_read, folder.name)
            }
            return Listing(documents[folder.name].orEmpty(), isComplete = true)
        }

        override suspend fun savePdf(
            sourceUri: Uri,
            rootUri: Uri,
            folder: ArchiveFolder,
            requestedName: String,
            details: DocumentDetails
        ): SavedScan {
            beforeSaving()
            saveFailure?.let { throw it }
            lastSavedSource = sourceUri
            lastRequestedSaveName = requestedName
            lastSavedDetails = details
            lastSavedFolder = folder.name
            lastScanFolders[rootUri] = folder.name
            val savedName = "$requestedName.pdf"
            val savedUri = mock(Uri::class.java)
            documents[folder.name] = listOf(ArchiveDocument(savedName, savedUri, 2L))
            storedDetails += savedUri.toString()
            return SavedScan(savedName, folder.name, isElsewhere = isSavedElsewhere)
        }

        override suspend fun readUnreadDocuments(rootUri: Uri) = Unit

        override fun readingProgress(rootUri: Uri): Flow<ReadingProgress> = progressOf(rootUri)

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

        override suspend fun moveDocument(
            rootUri: Uri,
            folder: ArchiveFolder,
            document: ArchiveDocument,
            target: ArchiveFolder
        ) {
            documents[folder.name] = documents[folder.name].orEmpty().filterNot { it.uri == document.uri }
            documents[target.name] = documents[target.name].orEmpty() + document.copy(folderName = target.name)
        }

        override suspend fun settleMove(rootUri: Uri) = Unit

        override suspend fun deleteDocument(
            rootUri: Uri,
            folder: ArchiveFolder,
            document: ArchiveDocument
        ) {
            deletions++
            deleteFailure?.let { throw it }
            lastDeletedDocument = document
            documents[folder.name] = documents[folder.name].orEmpty()
                .filterNot { it.uri == document.uri }
            failureAfterDeleting?.let { throw it }
        }

        override suspend fun updateDocumentDetails(
            rootUri: Uri,
            document: ArchiveDocument,
            details: DocumentDetails
        ) {
            val folderName = requireNotNull(document.folderName)
            documents[folderName] = documents[folderName].orEmpty().map {
                if (it.uri == document.uri) {
                    it.copy(documentDate = details.date, kind = details.kind, sender = details.sender)
                } else {
                    it
                }
            }
        }

        override suspend fun knownDocumentIds(rootUri: Uri): Set<Long> = storedDetails.map(::idOf).toSet()

        private fun idOf(uri: String) = uri.hashCode().toLong()

        override suspend fun reconcileArchive(
            rootUri: Uri,
            existingDocumentUris: Set<String>,
            knownBefore: Set<Long>
        ) {
            beforeReconciling()
            storedDetails.removeAll { idOf(it) in knownBefore && it !in existingDocumentUris }
        }
    }
}
