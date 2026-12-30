package com.quint.docscanner

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveDataSource
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.ChangeUnconfirmedException
import com.quint.docscanner.data.DocumentChangedException
import com.quint.docscanner.data.DocumentNamePolicy
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderExistsException
import com.quint.docscanner.data.ImportStore
import com.quint.docscanner.data.ImportedCopy
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.data.LearnedSenders
import com.quint.docscanner.data.Listing
import com.quint.docscanner.data.ReadingProgress
import com.quint.docscanner.data.ScanFate
import com.quint.docscanner.data.SenderSuggestion
import com.quint.docscanner.data.importName
import com.quint.docscanner.data.scanTimeName
import com.quint.docscanner.data.suggestName
import com.quint.docscanner.data.suggestSender
import com.quint.docscanner.reading.PdfPageDrawer
import com.quint.docscanner.reading.TextSearch
import com.quint.docscanner.reading.UnreadablePdfException
import com.quint.docscanner.reading.drawFirstAndLastPage
import com.quint.docscanner.recognition.DocumentRecognizer
import com.quint.docscanner.recognition.Kind
import com.quint.docscanner.recognition.RecognizedDocument
import com.quint.docscanner.recognition.SenderMark
import com.quint.docscanner.recognition.kindToStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.LocalDateTime

/** Everything that decides which documents the search finds in the texts. */
data class TextSearchRequest(
    val rootUri: Uri,
    val documents: List<ArchiveDocument>,
    val filter: DocumentSearchFilter
)

data class TextMatches(val request: TextSearchRequest, val matches: List<TextMatch>)

data class ArchiveUiState(
    /** Whether the app has just started and does not know yet which archive the user has chosen, or whether any. */
    val isFindingArchive: Boolean = false,
    val rootUri: Uri? = null,
    val rootName: String? = null,
    val folders: List<ArchiveFolder> = emptyList(),
    /** The name of the folder that the last scan in this archive was saved to, or null if none was yet. */
    val lastScanFolder: String? = null,
    val documents: List<ArchiveDocument> = emptyList(),
    /** A scan that is not saved yet, or the copy of [ImportRow.current], which takes its place. */
    val pendingScanUri: Uri? = null,
    /** Whether the scanner is opening or in front of the app. */
    val isScannerOpen: Boolean = false,
    /** Whether a dialog is open that only the screen knows of, such as one in the settings. */
    val isOwnDialogOpen: Boolean = false,
    /** The imports that become pending one after the other. */
    val importRow: ImportRow = ImportRow(),
    /** Whether files are being copied, after which they are at the end of [importRow]. */
    val isImporting: Boolean = false,
    /** What the user has to know about imports, such as files that were refused, until it can be shown. */
    val importNotices: List<UiText> = emptyList(),
    /** Those of [importNotices] that the dialog of the pending import shows. */
    val noticesInDialog: List<UiText> = emptyList(),
    /** A scan or import whose file was gone when the user returned, until they have taken note of it. */
    val lostScan: UnsavedScan? = null,
    /**
     * The folder of the pending scan, which the user can change. Without such a scan it says nothing. It
     * stays even if a reload does not list it: saving then says that it is gone, instead of filing the
     * scan somewhere else.
     */
    val chosenScanFolder: ArchiveFolder? = null,
    /** What is in the dialog for a new folder, or null if it is closed. */
    val newFolder: NewFolder? = null,
    val documentBeingRenamed: ArchiveDocument? = null,
    /** What is in the dialog for moving a document, or null if it is closed. */
    val move: DocumentMove? = null,
    val documentBeingEdited: ArchiveDocument? = null,
    val documentPendingDeletion: ArchiveDocument? = null,
    /**
     * The [ArchiveDocument.metadataId] of each selected document, which stays the same when it is moved. Null
     * if the user is not selecting any.
     */
    val selection: Set<Long>? = null,
    /** The selected documents that the user is asked about before they are deleted, or null. */
    val selectionPendingDeletion: List<ArchiveDocument>? = null,
    val incompleteChange: IncompleteChange? = null,
    /** The document in the viewer, or null if that is closed. */
    val openDocument: OpenDocument? = null,
    val scannedAt: LocalDateTime? = null,
    /** The current name when renaming. */
    val suggestedDocumentName: String? = null,
    /** What was recognised on the pending scan. Empty while recognising. */
    val recognizedDocument: RecognizedDocument = RecognizedDocument(),
    val isRecognizing: Boolean = false,
    /** The image of the first page of the pending import. Null for a scan, and until it is drawn. */
    val firstPage: Bitmap? = null,
    /** Whether the pending import has a password or damage, so that the app can neither show nor search it. */
    val isImportUnreadable: Boolean = false,
    /** What the app has learned in any archive. */
    val learnedSenders: List<LearnedSender> = emptyList(),
    val searchFilter: DocumentSearchFilter = DocumentSearchFilter(),
    /** What was found last in the texts. It can belong to an earlier search. */
    val textMatches: TextMatches? = null,
    /** Null until it is known. */
    val readingProgress: ReadingProgress? = null,
    /** Whether [documents] has been loaded since the app was started or this archive was chosen. */
    val hasLoadedArchive: Boolean = false,
    /** Whether [folders] are all there are. A storage provider that is still loading lists only a part. */
    val areFoldersComplete: Boolean = false,
    val archiveLoadFailed: Boolean = false,
    val isLoading: Boolean = true,
    val message: UiText? = null
) {
    /**
     * The folder that the pending scan goes to, or the next one: the folder that the list is filtered by,
     * else that of the last scan if it is still there, else the first. Null without any folder.
     */
    val scanFolder: ArchiveFolder?
        get() = chosenScanFolder?.takeIf { pendingScanUri != null }
            ?: searchFilter.folderName?.let { name -> folders.find { it.name == name } ?: ArchiveFolder(name) }
            ?: folders.find { it.name == lastScanFolder }
            ?: folders.firstOrNull()

    /** What the file of the pending import was called before. Null if a scan is pending. */
    val importedName: String? get() = importRow.current?.originalName

    /** The folder [document] is in, even if it is not listed any more. Changing the document then says that it is gone. */
    fun folderOf(document: ArchiveDocument): ArchiveFolder? =
        folders.find { it.name == document.folderName } ?: document.folderName?.let { ArchiveFolder(it) }

    /**
     * The pending scan, once the archive has been loaded. Before that, the dialog could do nothing yet and
     * would be in front of the page for choosing or reconnecting the archive. If it opened and closed again,
     * it would also lose what was typed before Android ended the app. An archive that cannot be loaded again
     * later leaves the dialog open, unless there is no folder for the scan.
     */
    val scanToName: Uri?
        get() = pendingScanUri?.takeIf { hasLoadedArchive && !(archiveLoadFailed && scanFolder == null) }

    /** Whether there is a scan that the user cannot save yet. Another one would replace it. */
    val isScanWaiting: Boolean get() = pendingScanUri != null && scanToName == null

    /** Whether [importRow] cannot go on because the archive is loading or cannot be read. */
    private val isImportWaitingForArchive: Boolean
        get() = importRow.waiting.isNotEmpty() && pendingScanUri == null && hasLoadedArchive && (isLoading || archiveLoadFailed)

    /** Whether the user has to know that something is kept for them, which they cannot save before the archive is there. */
    val isWaitingForArchive: Boolean get() = isScanWaiting || isImportWaitingForArchive

    /** Whether the user is busy with something that nothing may get in front of. */
    private val isOccupied: Boolean
        get() = isScannerOpen || isOwnDialogOpen || pendingScanUri != null || newFolder != null || documentBeingRenamed != null || move != null ||
            documentBeingEdited != null || documentPendingDeletion != null || selectionPendingDeletion != null ||
            incompleteChange != null

    /**
     * The next one of [importRow] if it is its turn. Before the archive has been loaded, it becomes pending
     * at once: that opens nothing yet, and Android keeps it.
     */
    val nextImport: ImportedCopy? get() = importRow.waiting.firstOrNull()?.takeUnless { isOccupied || isImportWaitingForArchive }

    /**
     * The first of [importNotices] if it would be seen now and replaces no other message. The setup page keeps its
     * own. If an import is left, its dialog shows them.
     */
    val nextImportNotice: UiText?
        get() = importNotices.firstOrNull()?.takeUnless {
            isOccupied || importRow.waiting.isNotEmpty() || isFindingArchive || rootUri != null && (isLoading || message != null)
        }

    /** Whether [openDocument] is as the archive has it. Otherwise its details are not known, or it may be gone. */
    val canChangeOpenDocument: Boolean get() = openDocument?.document in documents

    /** Whether the archive was read and does not have [openDocument] any more, for example because it was deleted on a PC. */
    val isOpenDocumentGone: Boolean
        get() = openDocument != null && hasLoadedArchive && documents.none(openDocument::shows)

    /** Those in the list and those that the search and the filters hide. None before the archive has loaded. */
    val selectedDocuments: List<ArchiveDocument> by lazy {
        selection?.let { ids -> documents.filter { it.metadataId in ids } }.orEmpty()
    }

    /** After Android has ended the app, the selection is back before the archive has loaded. */
    val selectedCount: Int get() = if (hasLoadedArchive) selectedDocuments.size else selection.orEmpty().size

    /** The documents that the search finds without their text. */
    val documentsFoundInFields: List<ArchiveDocument> by lazy { filterAndSortDocuments(documents, searchFilter) }

    /** All documents in the list right now. */
    val shownDocuments: List<ArchiveDocument>
        get() = documentsFoundInFields + documentsFoundInText.orEmpty().map { it.document }

    /** How many of [selectedDocuments] the search and the filters hide. */
    val selectedButNotShown: Int by lazy {
        val shown = shownDocuments.map { it.metadataId }.toSet()
        selectedDocuments.count { it.metadataId !in shown }
    }

    /** Whether the archive is known to have no folders. */
    val hasNoFolders: Boolean get() = areFoldersComplete && !archiveLoadFailed && folders.isEmpty()

    val senderSelection: DetailSelection by lazy { DetailSelection.ofSenders(documents, learnedSenders) }

    /**
     * The documents that the search finds only with their text. Null while they are being looked up: those
     * of an earlier search or filter could be in the upper group now. If only the list of documents has
     * changed, those stay to which that makes no difference, so that the user does not lose their place.
     */
    val documentsFoundInText: List<TextMatch>? by lazy {
        val request = textSearchRequest
        val found = textMatches
        when {
            request == null -> emptyList()
            found == null -> null
            found.request == request -> found.matches
            found.request.copy(documents = request.documents) == request ->
                matchesStillIn(request.documents, request.filter, found.matches).ifEmpty { null }
            else -> null
        }
    }

    /** What to look up in the texts, or null if nothing. */
    val textSearchRequest: TextSearchRequest?
        get() = rootUri?.takeIf { searchFilter.query.isNotBlank() }
            ?.let { TextSearchRequest(it, documents, searchFilter) }

    /**
     * How many documents the running search may miss because their text is not read. None before the
     * archive has loaded, because until then no document is shown either.
     */
    val unreadInSearch: Int
        get() = readingProgress?.takeIf { hasLoadedArchive && searchFilter.query.isNotBlank() }?.unread ?: 0

    /** Null while an archive that is loaded for the first time could still turn out not to be empty. */
    val shownReadingProgress: ReadingProgress?
        get() = readingProgress?.takeIf { hasLoadedArchive || it.total > 0 }

    /** Not kept, because this state outlives a change of the language. */
    fun kindSelection(language: TextLanguage) = DetailSelection.ofKinds(documents, language)

    /** What the filter for the kind offers in [language] while [chosen] is selected in it. */
    fun kindOptions(chosen: DetailFilter, language: TextLanguage) =
        detailOptions(documents.map { it.kind?.let(::kindToStore) }, chosen, kindSelection(language))

    /** The same for the sender. */
    fun senderOptions(chosen: DetailFilter) = detailOptions(documents.map { it.sender }, chosen, senderSelection)

    /** What the sender field of the pending scan starts with, in the spelling of an existing entry. */
    val senderSuggestion: SenderSuggestion? by lazy {
        suggestSender(recognizedDocument, learnedSenders)
            ?.let { it.copy(sender = senderSelection.spellingOf(it.sender)) }
    }

    /**
     * What to store when the user has edited [document] and its fields, shown in [language], now say
     * [entered]. What they left alone stays as it is, also a kind that is stored in English or another case.
     */
    fun editedDetails(document: ArchiveDocument, entered: DocumentDetails, language: TextLanguage) = entered.copy(
        kind = entered.kind?.let {
            val storedKind = document.kind.orEmpty()
            if (Kind.of(it) != null && Kind.of(it) == Kind.of(storedKind)) storedKind
            else kindSelection(language).toStoreAfterChange(from = storedKind, to = it)
        },
        sender = entered.sender?.let { senderSelection.toStoreAfterChange(from = document.sender.orEmpty(), to = it) }
    )

    /** The name for the pending scan in [language], made from the [details] that are now in the dialog. */
    fun suggestedScanName(details: DocumentDetails, language: TextLanguage): String {
        val takenNames = documents.filter { it.folderName == scanFolder?.name }.map { it.name }
        return suggestName(
            details = details,
            fallback = importedName?.let { importName(it, takenNames) }
                ?: scannedAt?.let { scanTimeName(it, language) }.orEmpty(),
            takenNames = takenNames,
            language = language
        )
    }
}

class ArchiveViewModel(
    private val repository: ArchiveDataSource,
    private val documentRecognizer: DocumentRecognizer,
    private val learnedSenders: LearnedSenders,
    private val textSearch: TextSearch,
    private val importStore: ImportStore,
    private val pdfPageDrawer: PdfPageDrawer,
    /** Keeps an unsaved scan, and the open document or the selection with the search, when Android ends the app. */
    private val savedState: SavedStateHandle,
    private val currentTime: () -> LocalDateTime = LocalDateTime::now
) : ViewModel() {

    private val currentState = mutableStateOf(
        ArchiveUiState(
            isFindingArchive = true,
            openDocument = savedState.get<Bundle>(OPEN_DOCUMENT)?.let(OpenDocument::fromBundle),
            selection = savedState.get<Bundle>(SELECTION)?.getLongArray(SELECTION)?.toSet(),
            searchFilter = savedState.get<Bundle>(SEARCH_FILTER)?.let(::searchFilterFrom) ?: DocumentSearchFilter()
        )
    )
    var uiState: ArchiveUiState
        get() = currentState.value
        private set(value) {
            currentState.value = value
            textSearchRequest.value = value.textSearchRequest
            shownRoot.value = value.rootUri
            nextImport.value = value.nextImport
            nextImportNotice.value = value.nextImportNotice
        }

    private val textSearchRequest = MutableStateFlow<TextSearchRequest?>(null)
    private val shownRoot = MutableStateFlow<Uri?>(null)
    private val nextImport = MutableStateFlow<ImportedCopy?>(null)
    private val nextImportNotice = MutableStateFlow<UiText?>(null)

    private var recognition: Job? = null

    /** Of [lookForOpenDocument]. */
    private var lookup: Job? = null

    /** The images of the pending scan, for the recognition. */
    private var scannedPages = emptyList<Uri>()

    /** The scan that was pending or lost when Android ended the app, until the archive with its folder is known. */
    private var returningScan: UnsavedScan? = savedState.get<Bundle>(UNSAVED_SCAN)?.let(UnsavedScan::from)
    private val selectionObserver: Job

    /** Held while files are copied, so that they wait in the order in which they came. */
    private val arrivals = Mutex()
    private var arrivalCount = 0

    /** The copy that is being saved. That goes on after the screen is gone. */
    private var importBeingSaved: ImportedCopy? = null

    /** Whether the last quiet reload has failed, so that what is shown may be outdated. */
    private var hasMissedReload = false

    /**
     * Held by each load, and by each change together with its reload. A load deletes the details of
     * every document that was known when it began and that it has not listed, so nothing may be saved,
     * renamed or moved while it runs. A backup that restores documents does not hold it: those are new.
     */
    private val archiveAccess = Mutex()

    init {
        savedState.setSavedStateProvider(UNSAVED_SCAN) {
            (unsavedScan() ?: returningScan ?: uiState.lostScan)?.toBundle() ?: Bundle()
        }
        savedState.setSavedStateProvider(OPEN_DOCUMENT) { uiState.openDocument?.toBundle() ?: Bundle() }
        // Sharing leads to another app, and the selection is to be there afterwards.
        savedState.setSavedStateProvider(SELECTION) {
            Bundle().apply { uiState.selection?.let { putLongArray(SELECTION, it.toLongArray()) } }
        }
        // Going back leads to the same list. Without an open document or a selection, the app starts with the
        // whole archive.
        savedState.setSavedStateProvider(SEARCH_FILTER) {
            if (uiState.openDocument != null || uiState.selection != null) uiState.searchFilter.toBundle() else Bundle()
        }
        viewModelScope.launch {
            // Scanning works without them, so a failure is not worth a message.
            learnedSenders.all
                .catch { error -> Log.w(TAG, "Could not read the learned senders", error) }
                .collect { uiState = uiState.copy(learnedSenders = it) }
        }
        // Forgets the search for an earlier input as soon as there is a later one.
        viewModelScope.launch {
            textSearchRequest.collectLatest { request -> if (request != null) searchTexts(request) }
        }
        viewModelScope.launch {
            shownRoot.collectLatest { rootUri -> if (rootUri != null) followReading(rootUri) }
        }
        viewModelScope.launch {
            while (true) {
                val notice = nextImportNotice.filterNotNull().first()
                uiState = uiState.copy(importNotices = uiState.importNotices - notice, message = notice)
            }
        }
        returningScan?.takeIf { it.importedName != null }?.let { importStore.hold(it.uri) }
        selectionObserver = viewModelScope.launch {
            bringBackScan()
            launch { importStore.deleteLeftovers() }
            // Not before the scan or import from before is back, which comes first.
            viewModelScope.launch { openWaitingImports() }
            repository.archiveRootUri.collectLatest { rootUri ->
                if (rootUri == null) {
                    // A pending scan waits until the user has chosen an archive.
                    uiState = ArchiveUiState(
                        isLoading = false,
                        learnedSenders = uiState.learnedSenders,
                        pendingScanUri = uiState.pendingScanUri,
                        isScannerOpen = uiState.isScannerOpen,
                        isOwnDialogOpen = uiState.isOwnDialogOpen,
                        importRow = uiState.importRow.copy(folder = null),
                        isImporting = uiState.isImporting,
                        importNotices = uiState.importNotices,
                        noticesInDialog = uiState.noticesInDialog,
                        scannedAt = uiState.scannedAt,
                        recognizedDocument = uiState.recognizedDocument,
                        isRecognizing = uiState.isRecognizing,
                        firstPage = uiState.firstPage,
                        isImportUnreadable = uiState.isImportUnreadable,
                        lostScan = uiState.lostScan
                    )
                } else {
                    loadArchive(rootUri)
                }
            }
        }
    }

    fun selectArchiveRoot(uri: Uri) {
        viewModelScope.launch {
            val isSameArchive = uri == uiState.rootUri
            // It ends when the stored selection could not be read.
            val isObserved = selectionObserver.isActive
            runOperation(R.string.failed_select_archive) { repository.selectArchiveRoot(uri) }
            // DataStore emits another URI, which loads it, but not the same one again. This explicit
            // reload is what makes reconnecting an expired Android folder grant work.
            if (isSameArchive || !isObserved) {
                loadArchive(uri)
            }
        }
    }

    fun appOpened() {
        if (hasMissedReload) reloadQuietly()
    }

    /**
     * Finds out what has become of the open document, which cannot be loaded. Only once at a time, however
     * often the user tries again.
     */
    fun lookForOpenDocument() {
        if (lookup?.isActive != true) lookup = reloadQuietly()
    }

    /**
     * Shows what a backup has put into the archive, or what has become of a document that cannot be
     * opened. The user has not asked for this, so a message and an open dialog stay, and a failure is no
     * reason to tell them that the archive is lost.
     */
    fun reloadQuietly(): Job = viewModelScope.launch {
        archiveAccess.withLock {
            val rootUri = uiState.rootUri ?: return@withLock
            try {
                val archive = readArchive(rootUri)
                if (rootUri == uiState.rootUri) uiState = uiState.withArchive(archive)
                hasMissedReload = false
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not reload the archive", error)
                hasMissedReload = true
            }
        }
    }

    /**
     * Opens the dialog for a new folder. Once that is created, the dialog closes, and the folder is chosen for the
     * document or the scan whose dialog is open.
     */
    fun beginNewFolder() {
        if (uiState.rootUri == null || uiState.newFolder != null) return
        uiState = uiState.copy(newFolder = NewFolder(), message = null)
    }

    fun changeNewFolder(name: String, color: FolderColor) {
        val newFolder = uiState.newFolder?.takeUnless { it.isCreating } ?: return
        uiState = uiState.copy(newFolder = newFolder.copy(name = name, color = color))
    }

    fun cancelNewFolder() {
        val newFolder = uiState.newFolder?.takeUnless { it.isCreating } ?: return
        uiState = uiState.copy(newFolder = null)
        // The folder may be there after all.
        if (newFolder.unconfirmedAttempt != null) reloadQuietly()
    }

    fun createNewFolder() {
        val rootUri = uiState.rootUri ?: return
        // The second of two quick taps finds it creating already.
        val newFolder = uiState.newFolder?.takeUnless { it.isCreating } ?: return
        uiState = uiState.copy(newFolder = newFolder.copy(isCreating = true, error = null))
        viewModelScope.launch {
            runOperation(R.string.failed_create_folder) {
                val folder = try {
                    repository.createFolder(rootUri, newFolder.name, newFolder.color, newFolder.unconfirmedAttempt)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // If the user has chosen another archive meanwhile, the dialog is gone.
                    if (rootUri != uiState.rootUri) throw error
                    uiState = uiState.copy(newFolder = newFolder.withFailure(error))
                    // It was created outside the app, so the user does not see it yet.
                    if (error is FolderExistsException && uiState.folders.none { it.name == error.existingName }) {
                        reloadQuietly()
                    }
                    return@runOperation
                }
                // Before the reload, which can take long or fail.
                if (rootUri == uiState.rootUri) {
                    uiState = uiState.copy(
                        newFolder = null,
                        move = uiState.move?.copy(target = folder),
                        folders = (uiState.folders.filterNot { it.name == folder.name } + folder)
                            .sortedBy { it.name.lowercase() },
                        // A scan that waits for the archive keeps the folder it was meant for, if any.
                        chosenScanFolder = if (uiState.move != null || uiState.isScanWaiting) uiState.chosenScanFolder else folder
                    )
                }
                finishAndReload(rootUri) {
                    // The dialog after a scan or for a move shows the folder itself, and a message there as an error.
                    if (it.pendingScanUri != null || it.move != null) it
                    else it.copy(message = UiText(R.string.folder_ready, folder.name))
                }
            }
        }
    }

    fun selectFolder(folder: ArchiveFolder) = updateFolderFilter(folder.name)

    /** Has the pending scan saved to [folder]. While it is being saved, that is settled already. */
    fun chooseScanFolder(folder: ArchiveFolder) {
        if (uiState.pendingScanUri == null || uiState.isLoading) return
        // An error, such as a taken name, was about the folder before.
        uiState = uiState.copy(chosenScanFolder = folder, message = null)
    }

    fun updateFolderColor(folder: ArchiveFolder, color: FolderColor) {
        val rootUri = uiState.rootUri ?: return
        viewModelScope.launch {
            runOperation(R.string.failed_change_folder_color) {
                repository.updateFolderColor(rootUri, folder, color)
                finishAndReload(rootUri) { it.copy(message = UiText(R.string.folder_color_updated)) }
            }
        }
    }

    /** After Android has ended the app: the scan is pending again, unless it was saved meanwhile or is gone. */
    private suspend fun bringBackScan() {
        val scan = returningScan ?: return
        val fate = repository.fateOfScan(scan.uri)
        // The scanner may have returned another one meanwhile.
        if (uiState.pendingScanUri != null || fate != ScanFate.UNSAVED) {
            returningScan = null
            if (scan.importedName != null) importStore.release(scan.uri)
        }
        if (uiState.pendingScanUri != null) return
        when (fate) {
            ScanFate.UNSAVED ->
                if (scan.importedName != null) openPending(scan.uri, scan.scannedAt, ImportedCopy(scan.uri, scan.importedName))
                else prepareScannedPdf(scan.uri, scan.pages, scan.scannedAt)
            ScanFate.GONE -> uiState = uiState.copy(lostScan = scan)
            ScanFate.SAVED -> Unit
        }
    }

    /** What Android has to keep of the pending scan. Its folder is not in the state before the archive is. */
    private fun unsavedScan(): UnsavedScan? = uiState.pendingScanUri?.let { uri ->
        UnsavedScan(
            uri,
            scannedPages,
            uiState.scannedAt ?: currentTime(),
            rootUri = uiState.rootUri ?: returningScan?.rootUri,
            folderName = if (uiState.rootUri == null) returningScan?.folderName else uiState.chosenScanFolder?.name,
            importedName = uiState.importedName
        )
    }

    fun scannerOpened() {
        uiState = uiState.copy(isScannerOpen = true, message = UiText(R.string.scanner_opening))
    }

    /** The scanner has closed without a scan, or did not open at all. The [message] says so. */
    fun scannerClosed(message: UiText) {
        uiState = uiState.copy(isScannerOpen = false, message = message)
    }

    fun ownDialogsChanged(isOpen: Boolean) {
        uiState = uiState.copy(isOwnDialogOpen = isOpen)
    }

    /** [pages] are images of the scanned pages, used only to recognise what the document is. */
    fun prepareScannedPdf(sourceUri: Uri, pages: List<Uri>, scannedAt: LocalDateTime = currentTime()) {
        // The user has just made the scan, so it comes first.
        uiState = uiState.copy(
            importRow = uiState.importRow.postponed(),
            importNotices = uiState.noticesInDialog + uiState.importNotices
        )
        openPending(sourceUri, scannedAt, import = null)
        // Only now, or a waiting import would open before the scan.
        uiState = uiState.copy(isScannerOpen = false)
        scannedPages = pages
        recognize { documentRecognizer.recognize(pages) }
    }

    /** Draws the pages of the pending import, of which there are no images yet, and recognises it from them. */
    private fun recognizeImport(copy: Uri) = recognize {
        val pages = pdfPageDrawer.drawFirstAndLastPage(File(copy.path.orEmpty()))
        uiState = uiState.copy(firstPage = pages.first())
        importStore.withPageImages(copy, pages) { documentRecognizer.recognize(it) }
    }

    /** Fills in what [read] finds out about the pending scan or import, unless that is closed before. */
    private fun recognize(read: suspend () -> RecognizedDocument) {
        uiState = uiState.copy(isRecognizing = true)
        recognition = viewModelScope.launch {
            val recognized = try {
                read()
            } catch (error: CancellationException) {
                throw error
            } catch (error: UnreadablePdfException) {
                uiState = uiState.copy(isImportUnreadable = true)
                RecognizedDocument()
            } catch (error: Exception) {
                // The user can still name and date the document by hand, so this is not worth a message.
                Log.w(TAG, "Could not recognise the document", error)
                RecognizedDocument()
            }
            uiState = uiState.copy(recognizedDocument = recognized, isRecognizing = false)
        }
    }

    /** Copies the PDFs among the files at [sources], which other apps have. Then they are at the end of the row. */
    fun importPdfs(sources: List<Uri>): Job {
        arrivalCount++
        uiState = uiState.copy(isImporting = true)
        return viewModelScope.launch {
            try {
                val taken = arrivals.withLock { importStore.take(sources) }
                // At once, or the first dialog would open without the notices.
                uiState = uiState.copy(
                    importRow = uiState.importRow.copy(waiting = uiState.importRow.waiting + taken.copies),
                    importNotices = uiState.importNotices + taken.problems
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                uiState = uiState.copy(importNotices = uiState.importNotices + failureText(R.string.failed_import, error))
            } finally {
                arrivalCount--
                uiState = uiState.copy(isImporting = arrivalCount > 0).withoutEndedRow()
            }
        }
    }

    private suspend fun openWaitingImports(): Nothing {
        while (true) {
            val import = nextImport.filterNotNull().first()
            openPending(import.uri, currentTime(), import)
        }
    }

    /** Has the user file the scan at [uri], or the [import] whose copy is there, in place of whatever dialog is open. */
    private fun openPending(uri: Uri, scannedAt: LocalDateTime, import: ImportedCopy?) {
        recognition?.cancel()
        scannedPages = emptyList()
        uiState = uiState.withoutDialogs().copy(
            pendingScanUri = uri,
            importRow = if (import == null) uiState.importRow else uiState.importRow.beginning(import),
            // Only a dialog for an import shows them.
            importNotices = if (import == null) uiState.importNotices else emptyList(),
            noticesInDialog = if (import == null) emptyList() else uiState.importNotices,
            // The user has scanned again. An import may be another one.
            lostScan = uiState.lostScan.takeIf { import != null },
            // What was chosen for an earlier scan does not count.
            chosenScanFolder = uiState.folderOfRow.takeIf { import != null } ?: uiState.copy(chosenScanFolder = null).scanFolder,
            scannedAt = scannedAt,
            suggestedDocumentName = null,
            recognizedDocument = RecognizedDocument(),
            isRecognizing = false,
            firstPage = null,
            isImportUnreadable = false,
            message = null
        )
        if (import != null) recognizeImport(uri)
    }

    /** Closes the dialog for the pending scan or import. */
    private fun ArchiveUiState.withoutPending() = copy(
        pendingScanUri = null,
        noticesInDialog = emptyList(),
        scannedAt = null,
        recognizedDocument = RecognizedDocument(),
        isRecognizing = false,
        firstPage = null,
        isImportUnreadable = false
    )

    /**
     * Where the next import of the row goes, whatever the list is filtered by. Null if none was saved yet, or if the
     * folder is gone since.
     */
    private val ArchiveUiState.folderOfRow: ArchiveFolder?
        get() = importRow.folder?.let { name ->
            folders.find { it.name == name } ?: ArchiveFolder(name).takeUnless { areFoldersComplete }
        }

    /**
     * After [copies] were saved or left out. Once none is left, the user learns what became of the row, or [outcome] if
     * it was a single import.
     */
    private fun ArchiveUiState.withRowGoingOn(row: ImportRow, copies: List<ImportedCopy>, outcome: UiText? = null): ArchiveUiState {
        val isCurrentDone = importRow.current in copies
        val state = copy(importRow = row.without(copies)).let { if (isCurrentDone) it.withoutPending() else it }
        if (state.importRow.left.isNotEmpty()) return state.copy(message = null)
        val message = row.without(copies).summary() ?: outcome
        // In the dialog of a scan, a message would look like an error.
        return if (state.pendingScanUri == null) state.copy(message = message).withoutEndedRow()
        else state.copy(importNotices = importNotices + listOfNotNull(message)).withoutEndedRow()
    }

    /** What arrives while the user saves the last one still belongs to the same row. */
    private fun ArchiveUiState.withoutEndedRow() =
        if (isImporting || importRow.left.isNotEmpty()) this else copy(importRow = ImportRow())

    /**
     * Only lets go of the copies: Android may have kept the import. If the app was closed instead, its next start
     * deletes them.
     */
    override fun onCleared() {
        uiState.importRow.left.filterNot { it == importBeingSaved }.forEach { importStore.release(it.uri) }
    }

    /**
     * [suggestionSeen] says whether the sender field ever showed the suggestion. If the user entered
     * a sender before it was there, they have not replaced it.
     */
    fun savePendingScan(requestedName: String, details: DocumentDetails, suggestionSeen: Boolean) {
        val rootUri = uiState.rootUri
        val folder = uiState.scanFolder
        val sourceUri = uiState.pendingScanUri
        if (rootUri == null || folder == null || sourceUri == null) {
            showMessage(UiText(R.string.save_needs_folder))
            return
        }
        // The second of two quick taps would not find the copy any more.
        if (sourceUri == importBeingSaved?.uri) return

        // Taken now, because the recognition may still finish while the document is being saved.
        val marks = uiState.recognizedDocument.senderMarks
        val suggestion = uiState.senderSuggestion
        val import = uiState.importRow.current

        importBeingSaved = import
        viewModelScope.launch {
            try {
                runOperation(R.string.failed_save_document) {
                    val saved = repository.savePdf(
                        sourceUri,
                        rootUri,
                        folder,
                        requestedName,
                        details
                    )
                    if (details.sender != null && details.sender != suggestion?.sender) {
                        learnSender(details.sender, marks, replaced = suggestion?.learnedBy?.takeIf { suggestionSeen })
                    }
                    val outcome = if (saved.isElsewhere) {
                        UiText(
                            if (import != null) R.string.import_saved_before else R.string.document_saved_before,
                            saved.name,
                            saved.folderName
                        )
                    } else {
                        UiText(R.string.document_saved, saved.name)
                    }
                    finishAndReload(rootUri) {
                        // Unless a scan has come in front of it meanwhile.
                        if (it.pendingScanUri == sourceUri) recognition?.cancel()
                        // The user may have chosen another archive meanwhile.
                        val isSameArchive = rootUri == it.rootUri
                        val state = if (isSameArchive) it.copy(lastScanFolder = saved.folderName) else it
                        if (import == null) {
                            if (it.pendingScanUri == sourceUri) state.withoutPending().copy(message = outcome) else state
                        } else {
                            val row = it.importRow
                            // What the user has entered now does not count, so they learn that also in between.
                            val notices = listOfNotNull(outcome.takeIf { saved.isElsewhere && row.hasSeveral })
                            state.copy(importNotices = state.importNotices + notices).withRowGoingOn(
                                row.copy(saved = row.saved + 1, folder = if (isSameArchive) saved.folderName else row.folder),
                                listOf(import),
                                outcome
                            )
                        }
                    }
                }
            } finally {
                importBeingSaved = null
                if (import != null) {
                    // If the save has failed, the import is still in the row. If the app was closed, nobody shows it.
                    if (!isActive) importStore.release(import.uri)
                    else if (import !in uiState.importRow.left) importStore.discard(import.uri)
                }
            }
        }
    }

    private suspend fun learnSender(name: String, marks: List<SenderMark>, replaced: SenderMark?) {
        try {
            learnedSenders.learn(name, marks, replaced)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // The document itself is saved. Only the type is logged, never what was to be learned.
            Log.w(TAG, "Could not learn the sender: ${error.javaClass.simpleName}")
        }
    }

    fun deleteLearnedSender(id: Long) {
        viewModelScope.launch {
            // Not with runOperation: it would wait for the archive, which this does not touch.
            try {
                learnedSenders.delete(id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                uiState = uiState.copy(message = failureText(R.string.failed_delete_learned_sender, error))
            }
        }
    }

    fun cancelPendingScan() {
        // Others may have come after a single import just now, and they stay.
        if (uiState.importRow.current != null) return skipImport()
        recognition?.cancel()
        uiState = uiState.withoutPending().copy(message = null)
    }

    /** Leaves out the pending import and goes on with the next one. */
    fun skipImport() = leaveOut(listOfNotNull(uiState.importRow.current))

    /** Leaves out the pending import and all that wait behind it. */
    fun cancelAllImports() {
        // A scan in front of them hides the button.
        if (uiState.importRow.current == null) return
        leaveOut(uiState.importRow.left)
        // What is arriving now begins another row.
        if (uiState.importRow.left.isEmpty()) uiState = uiState.copy(importRow = ImportRow())
    }

    private fun leaveOut(copies: List<ImportedCopy>) {
        // A tap can come just after the one that saves.
        if (copies.isEmpty() || importBeingSaved in copies) return
        recognition?.cancel()
        val row = uiState.importRow
        uiState = uiState.withRowGoingOn(row.copy(skipped = row.skipped + copies.size), copies)
        viewModelScope.launch { copies.forEach { importStore.discard(it.uri) } }
    }

    /** Opens [document] in the viewer, at the page with the number [firstPage]. */
    fun openDocument(document: ArchiveDocument, firstPage: Int) {
        // The second of two quick taps finds it open already.
        if (uiState.openDocument != null) return
        uiState = uiState.copy(openDocument = OpenDocument(document, firstPage))
    }

    fun closeDocument() {
        uiState = uiState.copy(openDocument = null)
    }

    fun forgetLostScan() {
        uiState = uiState.copy(lostScan = null)
    }

    fun beginRename(document: ArchiveDocument) {
        // A tap can come just when an import opens, which must not be lost.
        if (uiState.pendingScanUri != null) return
        uiState = uiState.copy(
            documentBeingRenamed = document,
            documentBeingEdited = null,
            suggestedDocumentName = document.name,
            message = null
        )
    }

    fun renameDocument(requestedName: String) {
        val rootUri = uiState.rootUri ?: return
        val document = uiState.documentBeingRenamed ?: return
        val folder = uiState.folderOf(document) ?: return

        viewModelScope.launch {
            runOperation(R.string.failed_rename_document) {
                changeAndReload(
                    rootUri,
                    R.string.failed_rename_document,
                    change = {
                        UiText(R.string.document_renamed, repository.renameDocument(rootUri, folder, document, requestedName))
                    },
                    outcomeIn = { archive ->
                        val isOldGone = archive.isComplete && archive.documents.none { it.uri == document.uri }
                        archive.documents
                            .find { it.metadataId != null && it.metadataId == document.metadataId }
                            ?.takeIf { isOldGone && it.name == DocumentNamePolicy.normalizePdfName(requestedName) }
                            ?.let { Outcome(isDone = true, UiText(R.string.document_renamed, it.name)) }
                    }
                ) { it.copy(documentBeingRenamed = null, suggestedDocumentName = null) }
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

    fun beginMove(document: ArchiveDocument) {
        uiState = uiState.copy(move = DocumentMove(listOf(document), isSelection = false), message = null)
    }

    /** Like [beginMove] for the selected documents. */
    fun beginMoveSelection() {
        val documents = uiState.selectedDocuments.ifEmpty { return }
        uiState = uiState.copy(move = DocumentMove(documents, isSelection = true), message = null)
    }

    /** Has the documents moved to [folder]. While they are being moved, that is settled already. */
    fun chooseMoveTarget(folder: ArchiveFolder) {
        val move = uiState.move?.takeUnless { uiState.isLoading } ?: return
        // An error, such as a taken name, was about the folder before.
        uiState = uiState.copy(move = move.copy(target = folder), message = null)
    }

    /** Moves the document, or the selected ones, to the folder that was chosen. */
    fun moveDocuments() {
        val rootUri = uiState.rootUri ?: return
        // The second of two quick taps finds it moving already.
        val move = uiState.move?.takeUnless { uiState.isLoading } ?: return
        val target = move.target ?: return
        if (move.isSelection) {
            changeSelected(rootUri, move.documentsToMove, moveTo(rootUri, target))
            return
        }
        val document = move.documents.single()
        val folder = uiState.folderOf(document) ?: return
        val done = UiText(R.string.document_moved, target.name)

        uiState = uiState.copy(isLoading = true)
        viewModelScope.launch {
            runOperation(R.string.failed_move_document) {
                changeAndReload(
                    rootUri,
                    R.string.failed_move_document,
                    change = {
                        repository.moveDocument(rootUri, folder, document, target)
                        done
                    },
                    outcomeIn = { archive ->
                        archive.hasMoved(document, target)?.let { isMoved ->
                            if (isMoved) Outcome(isDone = true, done) else Outcome(
                                isDone = false,
                                failureText(R.string.failed_move_document, ArchiveException(R.string.cause_document_not_moved))
                            )
                        }
                    }
                ) { it.copy(move = null) }
            }
        }
    }

    fun cancelMove() {
        uiState = uiState.copy(move = null, message = null)
    }

    fun beginEditDetails(document: ArchiveDocument) {
        if (uiState.pendingScanUri != null) return
        uiState = uiState.copy(
            documentBeingEdited = document,
            documentBeingRenamed = null,
            message = null
        )
    }

    fun updateDocumentDetails(details: DocumentDetails) {
        val rootUri = uiState.rootUri ?: return
        val document = uiState.documentBeingEdited ?: return
        viewModelScope.launch {
            runOperation(R.string.failed_update_details) {
                repository.updateDocumentDetails(rootUri, document, details)
                finishAndReload(rootUri) {
                    it.copy(
                        documentBeingEdited = null,
                        message = UiText(R.string.details_updated)
                    )
                }
            }
        }
    }

    fun cancelEditDetails() {
        uiState = uiState.copy(documentBeingEdited = null)
    }

    fun updateSearchQuery(query: String) {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.copy(query = query))
    }

    private suspend fun searchTexts(request: TextSearchRequest) {
        textSearch.find(request.rootUri, request.documents, request.filter)
            .retrying("Could not search the texts")
            // The matches by name are there. No match in the texts would be a claim that nobody has checked.
            .catch { }
            .collect { uiState = uiState.copy(textMatches = TextMatches(request, it)) }
    }

    private suspend fun followReading(rootUri: Uri) {
        fun show(progress: ReadingProgress?) {
            // The user may have chosen another archive just now.
            if (rootUri == uiState.rootUri) uiState = uiState.copy(readingProgress = progress)
        }
        repository.readingProgress(rootUri)
            .retrying("Could not read how far the reading is")
            .catch { show(null) }
            .collect { show(it) }
    }

    /** Tries again a few times, a little later each time. Only the type is logged, never what was read or searched for. */
    private fun <T> Flow<T>.retrying(whatFailed: String): Flow<T> = retryWhen { error, attempt ->
        Log.w(TAG, "$whatFailed: ${error.javaClass.simpleName}")
        (attempt < MAX_RETRIES).also { if (it) delay(FIRST_RETRY_MILLIS shl attempt.toInt()) }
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

    fun updateKindFilter(kinds: DetailFilter) {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.copy(kinds = kinds))
    }

    fun updateSenderFilter(senders: DetailFilter) {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.copy(senders = senders))
    }

    fun resetFilters() {
        uiState = uiState.copy(searchFilter = uiState.searchFilter.reset())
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
        val folder = uiState.folderOf(document) ?: return

        viewModelScope.launch {
            runOperation(R.string.failed_delete_document) {
                val isDeleted = changeAndReload(
                    rootUri,
                    R.string.failed_delete_document,
                    change = {
                        repository.deleteDocument(rootUri, folder, document)
                        UiText(R.string.document_deleted)
                    },
                    outcomeIn = { archive ->
                        archive.hasDeleted(document)?.let { isDeleted ->
                            if (isDeleted) Outcome(isDone = true, UiText(R.string.document_deleted)) else Outcome(
                                isDone = false,
                                failureText(
                                    R.string.failed_delete_document,
                                    ArchiveException(R.string.cause_document_not_deleted)
                                )
                            )
                        }
                    }
                ) { it.copy(documentPendingDeletion = null) }
                if (isDeleted) {
                    uiState = uiState.copy(openDocument = uiState.openDocument?.takeUnless { it.shows(document) })
                }
            }
        }
    }

    /** Selects [document], or deselects it. The first one begins the selection, which stays until [endSelection]. */
    fun toggleSelected(document: ArchiveDocument) {
        val id = document.metadataId ?: return
        val selection = uiState.selection.orEmpty()
        uiState = uiState.copy(selection = if (id in selection) selection - id else selection + id)
    }

    /** Adds what the search and the filters show right now. What they hide stays selected. */
    fun selectAllShown() {
        uiState = uiState.copy(
            selection = uiState.selection.orEmpty() + uiState.shownDocuments.mapNotNull { it.metadataId }
        )
    }

    fun endSelection() {
        uiState = uiState.copy(selection = null)
    }

    fun requestDeleteSelection() {
        val documents = uiState.selectedDocuments.ifEmpty { return }
        uiState = uiState.copy(selectionPendingDeletion = documents, message = null)
    }

    fun cancelDeleteSelection() {
        uiState = uiState.copy(selectionPendingDeletion = null)
    }

    /** Deletes the documents that the user was asked about, whatever has happened to the selection since. */
    fun confirmDeleteSelection() {
        val rootUri = uiState.rootUri ?: return
        // The second of two quick taps finds them being deleted already.
        val documents = uiState.selectionPendingDeletion?.takeUnless { uiState.isLoading } ?: return
        changeSelected(rootUri, documents, deletionIn(rootUri))
    }

    fun forgetIncompleteChange() {
        uiState = uiState.copy(incompleteChange = null)
    }

    /** What to do with each of several documents, and how to speak about it. */
    private class SelectionChange(
        @param:StringRes val whatFailed: Int,
        @param:StringRes val titleIfIncomplete: Int,
        @param:StringRes val causeIfNotDone: Int,
        val make: suspend (ArchiveDocument, ArchiveFolder) -> Unit,
        /** Whether an archive that was loaded afterwards shows it as done, or null if it does not tell. */
        val isDoneIn: (LoadedArchive, ArchiveDocument) -> Boolean?,
        val doneText: (count: Int) -> UiText
    )

    private fun moveTo(rootUri: Uri, target: ArchiveFolder) = SelectionChange(
        whatFailed = R.string.failed_move_document,
        titleIfIncomplete = R.string.not_moved_title,
        causeIfNotDone = R.string.cause_document_not_moved,
        make = { document, folder -> repository.moveDocument(rootUri, folder, document, target) },
        isDoneIn = { archive, document -> archive.hasMoved(document, target) },
        doneText = { count ->
            if (count == 1) UiText(R.string.document_moved, target.name)
            else UiText(R.string.documents_moved, count.toString(), target.name)
        }
    )

    private fun deletionIn(rootUri: Uri) = SelectionChange(
        whatFailed = R.string.failed_delete_document,
        titleIfIncomplete = R.string.not_deleted_title,
        causeIfNotDone = R.string.cause_document_not_deleted,
        make = { document, folder -> repository.deleteDocument(rootUri, folder, document) },
        isDoneIn = { archive, document -> archive.hasDeleted(document) },
        doneText = { count ->
            if (count == 1) UiText(R.string.document_deleted)
            else UiText(R.string.documents_deleted, count.toString())
        }
    )

    /**
     * Makes the [change] to one of the [documents] after the other and loads the archive again. Those that
     * failed stay selected unless they are gone, and so do those that were not tried because the archive
     * could not be reached.
     */
    private fun changeSelected(rootUri: Uri, documents: List<ArchiveDocument>, change: SelectionChange) {
        uiState = uiState.copy(isLoading = true)
        viewModelScope.launch {
            runOperation(change.whatFailed) {
                val failures = LinkedHashMap<ArchiveDocument, Exception>()
                var untried = emptyList<ArchiveDocument>()
                for ((index, document) in documents.withIndex()) {
                    try {
                        val folder = uiState.folderOf(document) ?: throw ArchiveException(R.string.cause_document_gone)
                        change.make(document, folder)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        val canGoOn = settleAndCheckArchive(rootUri)
                        // Nothing has happened to this one, and the reason lies in the archive.
                        val isUntouched = error is ArchiveException && error !is DocumentChangedException
                        if (canGoOn || !isUntouched) failures[document] = error
                        if (!canGoOn) {
                            untried = documents.drop(if (isUntouched) index else index + 1)
                            break
                        }
                    }
                }
                val archive = finishAndReload(rootUri) {
                    it.copy(move = null, selectionPendingDeletion = null, message = null)
                }
                // The user has chosen another archive meanwhile, which has no selection yet.
                if (rootUri != uiState.rootUri) return@runOperation
                if (archive != null) {
                    // Storing the change can have failed after it was made, which says nothing about the file.
                    failures.filterValues { it is ChangeUnconfirmedException || it !is ArchiveException }
                        .forEach { (document, error) ->
                            val isDone = change.isDoneIn(archive, document)
                            if (isDone == true) failures -= document
                            if (isDone == false && error is ChangeUnconfirmedException) {
                                failures[document] = ArchiveException(change.causeIfNotDone)
                            }
                        }
                }
                showResult(change, documents.size, failures, untried, archive)
            }
        }
    }

    /** If all is done, the selection ends. The message of a failed reload stays, as it matters more. */
    private fun showResult(
        change: SelectionChange,
        count: Int,
        failures: Map<ArchiveDocument, Exception>,
        untried: List<ArchiveDocument>,
        archive: LoadedArchive?
    ) {
        val doneCount = count - failures.size - untried.size
        if (failures.isEmpty() && untried.isEmpty()) {
            uiState = uiState.copy(selection = null, message = uiState.message ?: change.doneText(doneCount))
            return
        }
        val left = (failures.keys + untried).mapNotNull { it.metadataId }.toSet()
        uiState = uiState.copy(
            selection = archive?.withoutGone(left) ?: left,
            incompleteChange = IncompleteChange(
                title = change.titleIfIncomplete,
                done = change.doneText(doneCount).takeIf { doneCount > 0 },
                failures = failures.map { (document, error) -> failureText(document, error) },
                untried = untried.size
            )
        )
    }

    /**
     * Settles a move that was not confirmed, which would be in the way of the next one, and returns whether
     * that has worked and the archive can be read.
     */
    private suspend fun settleAndCheckArchive(rootUri: Uri): Boolean = try {
        repository.settleMove(rootUri)
        repository.listFolders(rootUri)
        true
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Stopped, because the archive cannot be read: ${error.javaClass.simpleName}")
        false
    }

    fun showMessage(message: UiText) {
        uiState = uiState.copy(message = message)
    }

    /** Forgets the message, or it would appear again when a change of language recreates the screen. */
    fun messageShown() {
        uiState = uiState.copy(message = null)
    }

    /** Closes every dialog that asks for a change to documents. A new one belongs here too. */
    private fun ArchiveUiState.withoutDialogs() = copy(
        documentBeingRenamed = null,
        move = null,
        documentBeingEdited = null,
        documentPendingDeletion = null,
        selectionPendingDeletion = null
    )

    /** Another archive starts without anything that belongs to the previous one. A pending scan stays. */
    private fun ArchiveUiState.withRoot(uri: Uri) = if (uri == rootUri) this else withoutDialogs().copy(
        isFindingArchive = false,
        rootUri = uri,
        rootName = null,
        folders = emptyList(),
        lastScanFolder = null,
        chosenScanFolder = null,
        importRow = importRow.copy(folder = null),
        documents = emptyList(),
        newFolder = null,
        incompleteChange = null,
        // Without a previous archive, the app has just started, and all of these belong to this one.
        openDocument = openDocument.takeIf { rootUri == null },
        selection = selection.takeIf { rootUri == null },
        readingProgress = null,
        hasLoadedArchive = false,
        areFoldersComplete = false,
        searchFilter = if (rootUri == null) searchFilter
        else searchFilter.copy(folderName = null, kinds = DetailFilter(), senders = DetailFilter())
    )

    /** Clears the message before it waits, or it would erase the one of the operation it waits for. */
    private suspend fun withArchiveAccess(block: suspend () -> Unit) {
        // Busy already while waiting, or the user would tap again: a quiet reload does not show.
        uiState = uiState.copy(message = null, isLoading = true)
        archiveAccess.withLock {
            uiState = uiState.copy(isLoading = true)
            block()
        }
    }

    private suspend fun loadArchive(rootUri: Uri) {
        // Adopt the selection before querying the provider. If the provider later fails, the UI can
        // show that error instead of returning to setup.
        uiState = uiState.withRoot(rootUri)
        returningScan?.let { scan ->
            // Its folder belongs to the archive it was chosen in.
            if (scan.rootUri == rootUri) uiState = uiState.copy(chosenScanFolder = scan.folderName?.let { ArchiveFolder(it) })
            returningScan = null
        }
        withArchiveAccess { loadAdoptedArchive(rootUri) }
    }

    private suspend fun loadAdoptedArchive(rootUri: Uri) {
        uiState = uiState.copy(archiveLoadFailed = false)
        try {
            val archive = readArchive(rootUri)
            // Read the state only now: a scan may have returned while the archive was loading.
            uiState = uiState.withArchive(archive).withoutDialogs().copy(isLoading = false)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            uiState = uiState.copy(isLoading = false).withLoadFailure(error)
        }
    }

    private suspend fun runOperation(@StringRes whatFailed: Int, block: suspend () -> Unit) = withArchiveAccess {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            uiState = uiState.copy(message = failureText(whatFailed, error))
        } finally {
            uiState = uiState.copy(isLoading = false)
        }
    }

    /**
     * Loads the archive again after a change and applies [finish] to the state. If loading fails, the
     * user learns that, and not that the change itself has failed. If it has, [keepsMessage] lets the
     * message of [finish] say so instead. Returns what was loaded, or null.
     */
    private suspend fun finishAndReload(
        rootUri: Uri,
        keepsMessage: Boolean = false,
        finish: (ArchiveUiState) -> ArchiveUiState
    ): LoadedArchive? {
        if (rootUri != uiState.rootUri) {
            // The user has chosen another archive meanwhile, which is about to be loaded.
            uiState = finish(uiState)
            return null
        }
        return try {
            val archive = readArchive(rootUri)
            uiState = finish(uiState).withArchive(archive)
            archive
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val finished = finish(uiState)
            val failed = finished.withLoadFailure(error)
            uiState = if (keepsMessage) failed.copy(message = finished.message) else failed
            null
        }
    }

    /**
     * Makes a [change] to a document, which returns the message for it, and loads the archive again, also
     * if the change has failed but may have had an effect. If it is not confirmed, [outcomeIn] looks for it
     * in what was loaded, and returns null if that does not show it either. Returns whether it is done.
     */
    private suspend fun changeAndReload(
        rootUri: Uri,
        @StringRes whatFailed: Int,
        change: suspend () -> UiText,
        outcomeIn: (LoadedArchive) -> Outcome?,
        finish: (ArchiveUiState) -> ArchiveUiState
    ): Boolean {
        var failure: DocumentChangedException? = null
        val message = try {
            change()
        } catch (error: DocumentChangedException) {
            failure = error
            failureText(whatFailed, error)
        }
        val archive = finishAndReload(rootUri, keepsMessage = failure != null) { finish(it).copy(message = message) }
        if (failure == null) return true
        val outcome = archive?.takeIf { failure is ChangeUnconfirmedException }?.let(outcomeIn) ?: return false
        uiState = uiState.copy(message = outcome.message)
        return outcome.isDone
    }

    private class LoadedArchive(
        val rootName: String?,
        val lastScanFolder: String?,
        val folders: Listing<ArchiveFolder>,
        val documents: List<ArchiveDocument>,
        /** Whether a document that is not among [documents] is really gone. */
        val isComplete: Boolean
    ) {
        /** Whether [document] is in [target] now, or null if that is not certain. */
        fun hasMoved(document: ArchiveDocument, target: ArchiveFolder): Boolean? =
            when (documents.find { it.metadataId != null && it.metadataId == document.metadataId }?.folderName) {
                target.name -> true
                document.folderName -> false
                else -> null
            }

        /** Whether [document] is gone, or null if that is not certain. */
        fun hasDeleted(document: ArchiveDocument): Boolean? = when {
            documents.any { it.uri == document.uri } -> false
            isComplete -> true
            else -> null
        }

        /** The [ids] of documents without those that are certain to be gone. */
        fun withoutGone(ids: Set<Long>): Set<Long> =
            if (isComplete) ids intersect documents.mapNotNull { it.metadataId }.toSet() else ids
    }

    /** What a reload has shown about a change that was not confirmed. */
    private class Outcome(val isDone: Boolean, val message: UiText)

    /**
     * Always lists the folders anew: details of documents in a folder that is not listed are deleted.
     * Call it before `uiState.copy(...)`, not inside, or what changes meanwhile is overwritten.
     */
    private suspend fun readArchive(rootUri: Uri): LoadedArchive {
        repository.settleMove(rootUri)
        val knownBefore = repository.knownDocumentIds(rootUri)
        val folders = repository.listFolders(rootUri)
        val rootName = repository.rootName(rootUri)
        val listings = folders.entries.map { folder -> repository.listDocuments(rootUri, folder) }
        // `assets/backup-page.html` begins with the same order.
        val documents = listings.flatMap { it.entries }.sortedByDescending(ArchiveDocument::lastModified)
        // While the storage provider is still loading, a missing document need not be deleted.
        val isComplete = folders.isComplete && listings.all { it.isComplete }
        if (isComplete) {
            repository.reconcileArchive(rootUri, documents.map { it.uri.toString() }.toSet(), knownBefore)
        }
        // A scan whose reading could not be scheduled, or on a phone the app has just moved to.
        repository.readUnreadDocuments(rootUri)
        return LoadedArchive(rootName, repository.lastScanFolder(rootUri), folders, documents, isComplete)
    }

    /** Keeps the folder filter unless it is gone from [archive]. A scan that came before the folders gets its folder now. */
    private fun ArchiveUiState.withArchive(archive: LoadedArchive) = copy(
        rootName = archive.rootName,
        folders = archive.folders.entries,
        // What this app has saved is newer, even if it could not be stored.
        lastScanFolder = lastScanFolder ?: archive.lastScanFolder,
        documents = archive.documents,
        openDocument = openDocument?.updatedFrom(archive.documents),
        selection = selection?.let(archive::withoutGone),
        searchFilter = searchFilter.copy(
            folderName = searchFilter.folderName?.takeIf { name ->
                !archive.folders.isComplete || archive.folders.entries.any { it.name == name }
            }
        ),
        hasLoadedArchive = true,
        areFoldersComplete = archive.folders.isComplete,
        archiveLoadFailed = false
    ).let { state ->
        val folder = state.scanFolder
        // The folder of a returning scan does not know its colour yet.
        state.copy(chosenScanFolder = state.folders.find { it.name == folder?.name } ?: folder)
    }

    /** Closes the viewer: what it knows of the document can be outdated, and the page for reconnecting has to be seen. */
    private fun ArchiveUiState.withLoadFailure(error: Exception) = copy(
        archiveLoadFailed = true,
        openDocument = null,
        message = failureText(R.string.failed_open_archive, error)
    )

    private companion object {
        const val TAG = "ArchiveViewModel"
        const val OPEN_DOCUMENT = "open_document"
        const val SEARCH_FILTER = "search_filter"
        const val SELECTION = "selection"
        const val UNSAVED_SCAN = "unsaved_scan"
        const val MAX_RETRIES = 4
        const val FIRST_RETRY_MILLIS = 1_000L
    }

    class Factory(
        private val repository: ArchiveDataSource,
        private val documentRecognizer: DocumentRecognizer,
        private val learnedSenders: LearnedSenders,
        private val textSearch: TextSearch,
        private val importStore: ImportStore,
        private val pdfPageDrawer: PdfPageDrawer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(ArchiveViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return ArchiveViewModel(
                repository, documentRecognizer, learnedSenders, textSearch, importStore, pdfPageDrawer,
                extras.createSavedStateHandle()
            ) as T
        }
    }
}
