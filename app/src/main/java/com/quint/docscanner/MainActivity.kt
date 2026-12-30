package com.quint.docscanner

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.os.RemoteException
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Scanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CalendarLocale
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerFormatter
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_PDF
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.quint.docscanner.backup.ArchiveBackup
import com.quint.docscanner.backup.BackupStatus
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.ImportStore
import com.quint.docscanner.data.RoomLearnedSenders
import com.quint.docscanner.reading.RoomTextSearch
import com.quint.docscanner.reading.AndroidPdfPageDrawer
import com.quint.docscanner.recognition.DocumentRecognizer
import com.quint.docscanner.recognition.MlKitPageTextReader
import com.quint.docscanner.recognition.kindShownIn
import com.quint.docscanner.ui.theme.DocScannerTheme
import com.quint.docscanner.ui.theme.DocumentSymbol
import com.quint.docscanner.ui.theme.FolderSymbol
import com.quint.docscanner.ui.theme.floatingButtonColor
import com.quint.docscanner.ui.theme.folderAccentColor
import com.quint.docscanner.viewer.AndroidPdfOpener
import com.quint.docscanner.viewer.PdfContent
import com.quint.docscanner.viewer.PdfLoader
import com.quint.docscanner.viewer.ViewerViewModel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var archiveViewModel: ArchiveViewModel
    private lateinit var backupViewModel: BackupViewModel
    private lateinit var viewerViewModel: ViewerViewModel
    private lateinit var installedVersion: InstalledVersion
    private var language by mutableStateOf(AppLanguage.SYSTEM)
    private var appearance by mutableStateOf(Appearance.SYSTEM)
    private var colorTheme by mutableStateOf(ColorTheme.PAPER)
    private var isUpdateUnseen by mutableStateOf(false)

    private val archiveRootLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            archiveViewModel.selectArchiveRoot(uri)
        } catch (error: SecurityException) {
            archiveViewModel.showMessage(
                failureText(
                    R.string.failed_retain_access,
                    error,
                    R.string.cause_permission_denied
                )
            )
        }
    }

    private val backupLocationLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) backupViewModel.chooseLocation(uri) }

    /** Whether the file picker was opened and has not answered yet. */
    private var isPickerOpen = false

    private val pdfLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        isPickerOpen = false
        if (uris.isNotEmpty()) archiveViewModel.importPdfs(uris)
    }

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        if (activityResult.resultCode != RESULT_OK) {
            archiveViewModel.scannerClosed(UiText(R.string.scan_cancelled))
            return@registerForActivityResult
        }

        val result = GmsDocumentScanningResult.fromActivityResultIntent(activityResult.data)
        val pdfUri = result?.pdf?.uri
        if (pdfUri == null) {
            archiveViewModel.scannerClosed(UiText(R.string.scanner_no_pdf))
            return@registerForActivityResult
        }
        archiveViewModel.prepareScannedPdf(pdfUri, result.pages.orEmpty().map { it.imageUri })
    }

    private val scanner by lazy {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            // The PDF is what gets saved. The page images are for recognising the document date.
            .setResultFormats(RESULT_FORMAT_PDF, RESULT_FORMAT_JPEG)
            .setScannerMode(SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        colorTheme = ColorTheme.current(this)
        setTheme(colorTheme.windowTheme)
        super.onCreate(savedInstanceState)
        archiveViewModel = ViewModelProvider(
            this,
            ArchiveViewModel.Factory(
                ArchiveRepository(applicationContext),
                DocumentRecognizer(MlKitPageTextReader(applicationContext)),
                RoomLearnedSenders(ArchiveDatabase.getInstance(applicationContext).learnedSenderDao()),
                RoomTextSearch(ArchiveDatabase.getInstance(applicationContext).documentTextDao()),
                ImportStore(applicationContext),
                AndroidPdfPageDrawer()
            )
        )[ArchiveViewModel::class.java]
        backupViewModel = ViewModelProvider(
            this,
            BackupViewModel.Factory(ArchiveBackup(applicationContext), archiveViewModel::showMessage, archiveViewModel::reloadQuietly)
        )[BackupViewModel::class.java]
        viewerViewModel = ViewModelProvider(
            this,
            ViewerViewModel.Factory(PdfLoader(applicationContext, AndroidPdfOpener(applicationContext)))
        )[ViewerViewModel::class.java]
        lifecycleScope.launch {
            SharedPdfs.collect { files ->
                archiveViewModel.importPdfs(files.uris).invokeOnCompletion { files.isTaken.complete(Unit) }
            }
        }
        appearance = Appearance.current(this)
        // On a new phone the choice has been transferred, but Android does not know it yet.
        appearance.handToAndroid(this)
        installedVersion = InstalledVersion(applicationContext)
        enableEdgeToEdge()
        val backupActions = BackupActions(
            onChooseLocation = { backupLocationLauncher.launch(null) },
            onRemoveLocation = backupViewModel::removeLocation,
            onAllowMobileData = backupViewModel::allowMobileData,
            onBackUpNow = backupViewModel::backUpNow,
            onRestore = backupViewModel::restoreOtherBackup,
            onDeclineRestore = backupViewModel::declineRestore,
            onMissingDocumentsSeen = backupViewModel::forgetMissingDocuments,
            onSkipFailedDocuments = backupViewModel::skipFailedDocuments
        )

        val newFolderActions = NewFolderActions(
            onBegin = archiveViewModel::beginNewFolder,
            onChange = archiveViewModel::changeNewFolder,
            onCreate = archiveViewModel::createNewFolder,
            onCancel = archiveViewModel::cancelNewFolder
        )

        val documentActions = DocumentActions(
            onToggleSelected = archiveViewModel::toggleSelected,
            onOpen = archiveViewModel::openDocument,
            onShare = { shareDocuments(listOf(it)) },
            onOpenElsewhere = ::openElsewhere,
            onBeginRename = archiveViewModel::beginRename,
            onBeginMove = archiveViewModel::beginMove,
            onBeginEditDetails = archiveViewModel::beginEditDetails,
            onRequestDelete = archiveViewModel::requestDelete
        )

        val moveActions = MoveActions(
            onChooseFolder = archiveViewModel::chooseMoveTarget,
            onMove = archiveViewModel::moveDocuments,
            onCancel = archiveViewModel::cancelMove
        )

        val selectionActions = SelectionActions(
            onSelectAll = archiveViewModel::selectAllShown,
            onEnd = archiveViewModel::endSelection,
            onShare = { shareDocuments(archiveViewModel.uiState.selectedDocuments) },
            onBeginMove = archiveViewModel::beginMoveSelection,
            onRequestDelete = archiveViewModel::requestDeleteSelection,
            onConfirmDelete = archiveViewModel::confirmDeleteSelection,
            onCancelDelete = archiveViewModel::cancelDeleteSelection,
            onIncompleteChangeSeen = archiveViewModel::forgetIncompleteChange
        )

        setContent {
            val openDocument = archiveViewModel.uiState.openDocument
            val pdfContent = viewerViewModel.contentOf(openDocument)
            // After the pages have left the screen, so that nothing draws a closed PDF.
            LaunchedEffect(openDocument?.id, openDocument?.document?.uri, pdfContent) {
                viewerViewModel.show(openDocument)
                // The document may have been renamed or deleted on a PC.
                if (viewerViewModel.contentOf(openDocument) is PdfContent.NotLoaded) archiveViewModel.lookForOpenDocument()
            }
            DocScannerTheme(colorTheme) {
                WatchOwnDialogs(onChange = archiveViewModel::ownDialogsChanged) {
                    ArchiveScreen(
                        state = archiveViewModel.uiState,
                        onChooseRoot = { archiveRootLauncher.launch(archiveViewModel.uiState.rootUri) },
                        newFolderActions = newFolderActions,
                        onSelectFolder = archiveViewModel::selectFolder,
                        onUpdateFolderColor = archiveViewModel::updateFolderColor,
                        onScan = ::startScan,
                        onImport = ::startImport,
                        documentActions = documentActions,
                        selectionActions = selectionActions,
                        pdfContent = pdfContent,
                        onRetryOpening = viewerViewModel::retry,
                        onCloseDocument = archiveViewModel::closeDocument,
                        onChooseScanFolder = archiveViewModel::chooseScanFolder,
                        onSavePendingScan = archiveViewModel::savePendingScan,
                        onCancelPendingScan = archiveViewModel::cancelPendingScan,
                        onSkipImport = archiveViewModel::skipImport,
                        onCancelAllImports = archiveViewModel::cancelAllImports,
                        onRenameDocument = archiveViewModel::renameDocument,
                        onCancelRename = archiveViewModel::cancelRename,
                        moveActions = moveActions,
                        onUpdateDocumentDetails = archiveViewModel::updateDocumentDetails,
                        onCancelEditDetails = archiveViewModel::cancelEditDetails,
                        onConfirmDelete = archiveViewModel::confirmDelete,
                        onCancelDelete = archiveViewModel::cancelDelete,
                        onSearchQueryChange = archiveViewModel::updateSearchQuery,
                        onFolderFilterChange = archiveViewModel::updateFolderFilter,
                        onSortOrderChange = archiveViewModel::updateSortOrder,
                        onDateFilterChange = archiveViewModel::updateDateFilter,
                        onKindFilterChange = archiveViewModel::updateKindFilter,
                        onSenderFilterChange = archiveViewModel::updateSenderFilter,
                        onResetFilters = archiveViewModel::resetFilters,
                        language = language,
                        onLanguageChange = {
                            it.saveAsAppLanguage(this)
                            language = it
                        },
                        appearance = appearance,
                        onAppearanceChange = {
                            it.save(this)
                            appearance = it
                        },
                        colorTheme = colorTheme,
                        onColorThemeChange = {
                            it.save(this)
                            colorTheme = it
                        },
                        onDeleteLearnedSender = archiveViewModel::deleteLearnedSender,
                        backup = backupViewModel.uiState,
                        backupActions = backupActions,
                        installedVersion = installedVersion.name,
                        isUpdateUnseen = isUpdateUnseen,
                        onUpdateSeen = {
                            installedVersion.markSeen()
                            isUpdateUnseen = false
                        },
                        onMessageShown = archiveViewModel::messageShown,
                        onDismissLostScan = archiveViewModel::forgetLostScan
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        colorTheme.handToAndroid(this)
        backupViewModel.appOpened()
        archiveViewModel.appOpened()
    }

    override fun onResume() {
        super.onResume()
        // It may have been changed in the Android settings meanwhile.
        language = AppLanguage.current(this)
        // The notice may have been closed in another window of the app.
        isUpdateUnseen = installedVersion.isUnseenUpdate()
    }

    /** Whether a scan or an import can begin. It would replace one that has begun or is still to be saved. */
    private fun canStartPending(): Boolean = !isPickerOpen &&
        archiveViewModel.uiState.let { it.pendingScanUri == null && !it.isImporting }

    private fun startImport() {
        if (!canStartPending() || archiveViewModel.uiState.isScannerOpen) return
        isPickerOpen = true
        pdfLauncher.launch(arrayOf("application/pdf"))
    }

    private fun startScan() {
        if (!canStartPending()) return
        if (archiveViewModel.uiState.scanFolder == null) {
            archiveViewModel.showMessage(UiText(R.string.scan_needs_folder))
            return
        }
        archiveViewModel.scannerOpened()
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { intentSender ->
                // Recreated meanwhile, for example by a change of language. Launching would crash.
                if (isDestroyed) {
                    // Replaces "Opening scanner…", which the new screen would go on showing.
                    archiveViewModel.scannerClosed(UiText(R.string.scan_cancelled))
                    return@addOnSuccessListener
                }
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                archiveViewModel.scannerClosed(
                    failureText(
                        R.string.failed_open_scanner,
                        error,
                        R.string.cause_unknown
                    )
                )
            }
    }

    private fun shareDocuments(documents: List<ArchiveDocument>) {
        val uris = documents.map { it.uri }.ifEmpty { return }
        // More apps take a single document than several.
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = "application/pdf"
        // Android takes the documents that the other app may read from here.
        intent.clipData = ClipData.newRawUri(null, uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        handOver(Intent.createChooser(intent, null), isSeveral = uris.size > 1)
    }

    private fun openElsewhere(document: ArchiveDocument) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(document.uri, "application/pdf")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        handOver(intent)
    }

    /** Starts another app with an [intent] that lets it read a document, or several. */
    private fun handOver(intent: Intent, isSeveral: Boolean = false) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            archiveViewModel.showMessage(UiText(R.string.no_pdf_viewer))
        } catch (error: SecurityException) {
            // The app itself has lost access to the archive.
            Log.w("MainActivity", "Could not hand over a document: ${error.javaClass.simpleName}")
            archiveViewModel.showMessage(
                UiText(if (isSeveral) R.string.documents_not_handed_over else R.string.document_not_handed_over)
            )
        } catch (error: RuntimeException) {
            // Android limits how much one app can hand to another. Many hundreds of addresses are too much.
            if (error.cause !is RemoteException) throw error
            archiveViewModel.showMessage(UiText(R.string.too_many_to_share))
        }
    }
}

private enum class ArchiveDestination { DOCUMENTS, FOLDERS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    state: ArchiveUiState,
    onChooseRoot: () -> Unit,
    newFolderActions: NewFolderActions,
    onSelectFolder: (ArchiveFolder) -> Unit,
    onUpdateFolderColor: (ArchiveFolder, FolderColor) -> Unit,
    onScan: () -> Unit,
    onImport: () -> Unit,
    documentActions: DocumentActions,
    selectionActions: SelectionActions,
    /** What there is to show of the document in the viewer. */
    pdfContent: PdfContent,
    onRetryOpening: (OpenDocument) -> Unit,
    onCloseDocument: () -> Unit,
    onChooseScanFolder: (ArchiveFolder) -> Unit,
    onSavePendingScan: (name: String, details: DocumentDetails, suggestionSeen: Boolean) -> Unit,
    onCancelPendingScan: () -> Unit,
    onSkipImport: () -> Unit,
    onCancelAllImports: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onCancelRename: () -> Unit,
    moveActions: MoveActions,
    onUpdateDocumentDetails: (DocumentDetails) -> Unit,
    onCancelEditDetails: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onFolderFilterChange: (String?) -> Unit,
    onSortOrderChange: (DocumentSortOrder) -> Unit,
    onDateFilterChange: (DocumentDateFilter?) -> Unit,
    onKindFilterChange: (DetailFilter) -> Unit,
    onSenderFilterChange: (DetailFilter) -> Unit,
    onResetFilters: () -> Unit,
    language: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    appearance: Appearance,
    onAppearanceChange: (Appearance) -> Unit,
    colorTheme: ColorTheme,
    onColorThemeChange: (ColorTheme) -> Unit,
    onDeleteLearnedSender: (Long) -> Unit,
    backup: BackupUiState,
    backupActions: BackupActions,
    installedVersion: String,
    isUpdateUnseen: Boolean,
    onUpdateSeen: () -> Unit,
    onMessageShown: () -> Unit,
    onDismissLostScan: () -> Unit,
    modifier: Modifier = Modifier
) {
    var destination by rememberSaveable { mutableStateOf(ArchiveDestination.DOCUMENTS) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    // Opened through the notice. The settings open the page themselves, because it leads back to them.
    var whatsNewOpen by rememberSaveable { mutableStateOf(false) }
    // A file that arrives meanwhile does not keep the user from going on in a dialog.
    val dialogBusy = state.isLoading || state.isScannerOpen
    val busy = dialogBusy || state.isImporting
    // On the page for reconnecting and on that with the folders, the selection waits until its list is back.
    val isSelecting =
        state.selection != null && destination == ArchiveDestination.DOCUMENTS && !state.archiveLoadFailed
    val showsScanButton = destination == ArchiveDestination.DOCUMENTS && !isSelecting &&
        state.scanFolder != null && !state.isWaitingForArchive
    // Its dialog can create the first folder, but not before the archive is there.
    val showsImportButton = showsScanButton || destination == ArchiveDestination.DOCUMENTS && !isSelecting &&
        state.hasLoadedArchive && !state.archiveLoadFailed && !state.isWaitingForArchive
    val snackbarHostState = remember { SnackbarHostState() }
    val screenStates = rememberSaveableStateHolder()
    val resources = LocalResources.current

    LaunchedEffect(state.message, state.incompleteChange == null) {
        state.message
            ?.takeUnless { state.scanToName != null || state.documentBeingRenamed != null || state.move != null }
            // It would pass unseen behind that dialog.
            ?.takeIf { state.incompleteChange == null }
            ?.let {
                snackbarHostState.showSnackbar(it.resolve(resources))
                onMessageShown()
            }
    }

    // On any screen, because checking the folder can take a while.
    backup.otherBackup?.let { RestoreDialog(it, backupActions.onRestore, backupActions.onDeclineRestore) }
    if (settingsOpen) {
        SettingsScreen(
            archive = if (state.rootUri == null) null else ArchiveSetting(state.rootName, isBusy = busy),
            onChangeArchive = onChooseRoot,
            language = language,
            onLanguageChange = onLanguageChange,
            appearance = appearance,
            onAppearanceChange = onAppearanceChange,
            colorTheme = colorTheme,
            onColorThemeChange = onColorThemeChange,
            learnedSenders = state.learnedSenders,
            onDeleteLearnedSender = onDeleteLearnedSender,
            backup = backup.copy(canChoose = state.rootUri != null),
            backupActions = backupActions,
            reading = state.shownReadingProgress,
            installedVersion = installedVersion,
            onWhatsNewOpened = onUpdateSeen,
            snackbarHostState = snackbarHostState,
            onClose = { settingsOpen = false },
            modifier = modifier
        )
    } else if (whatsNewOpen) {
        WhatsNewScreen(snackbarHostState, onClose = { whatsNewOpen = false }, modifier = modifier)
    } else if (state.openDocument != null) {
        ViewerScreen(
            openDocument = state.openDocument,
            content = pdfContent,
            canChange = state.canChangeOpenDocument,
            isGone = state.isOpenDocumentGone,
            actions = documentActions,
            onRetry = { onRetryOpening(state.openDocument) },
            onClose = onCloseDocument,
            snackbarHostState = snackbarHostState,
            modifier = modifier
        )
    } else if (state.isFindingArchive) {
        // Takes only a moment. The page for setting up the archive would flash before the documents.
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
    } else if (state.rootUri == null) {
        ArchiveSetupScreen(
            busy = busy,
            errorMessage = state.message,
            onChooseRoot = onChooseRoot,
            onOpenSettings = { settingsOpen = true },
            modifier = modifier,
            notice = { UnsavedScanNotice(state, onDismissLostScan) }
        )
    } else {
        BackHandler(enabled = isSelecting, onBack = selectionActions.onEnd)
        // Keeps the place in the list while another screen is in front of it.
        screenStates.SaveableStateProvider("archive") {
            Scaffold(
                modifier = modifier,
                topBar = {
                    if (isSelecting) SelectionBar(state, selectionActions) else TopAppBar(
                        title = {
                            Column {
                                Text(stringResource(R.string.my_documents), fontWeight = FontWeight.SemiBold)
                                Text(
                                    state.rootName ?: stringResource(R.string.archive),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        actions = { SettingsButton(onClick = { settingsOpen = true }) }
                    )
                },
                bottomBar = {
                    NavigationBar {
                        NavigationBarItem(
                            selected = destination == ArchiveDestination.DOCUMENTS,
                            onClick = { destination = ArchiveDestination.DOCUMENTS },
                            icon = { Icon(Icons.Default.Description, null) },
                            label = { Text(stringResource(R.string.documents)) }
                        )
                        NavigationBarItem(
                            selected = destination == ArchiveDestination.FOLDERS,
                            onClick = { destination = ArchiveDestination.FOLDERS },
                            icon = { Icon(Icons.Default.Folder, null) },
                            label = { Text(stringResource(R.string.folders)) }
                        )
                    }
                },
                floatingActionButton = {
                    if (showsImportButton) {
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ImportButton(onImport)
                            if (showsScanButton) {
                                ExtendedFloatingActionButton(
                                    onClick = onScan,
                                    expanded = !busy,
                                    containerColor = floatingButtonColor(),
                                    // As below, the text is not there for a screen reader.
                                    icon = { Icon(Icons.Default.Scanner, stringResource(R.string.scan)) },
                                    text = { Text(stringResource(R.string.scan)) }
                                )
                            }
                        }
                    }
                    if (destination == ArchiveDestination.FOLDERS && !state.archiveLoadFailed) {
                        ExtendedFloatingActionButton(
                            onClick = newFolderActions.onBegin,
                            containerColor = floatingButtonColor(),
                            // The button hides its text from a screen reader and leaves it to the icon.
                            icon = { Icon(Icons.Default.Add, stringResource(R.string.new_folder)) },
                            text = { Text(stringResource(R.string.new_folder)) }
                        )
                    }
                },
                snackbarHost = { SnackbarHost(snackbarHostState) }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    Column {
                        UnsavedScanNotice(state, onDismissLostScan)
                        Box(Modifier.weight(1f)) {
                            if (state.archiveLoadFailed) {
                                ArchiveReconnectContent(
                                    onChooseRoot = onChooseRoot,
                                    // The buttons are in front of the page.
                                    bottomSpace = if (showsScanButton) 140.dp else 0.dp
                                )
                            } else key(state.rootUri) {
                                // The place, an open filter and what is chosen in it belong to one archive.
                                when (destination) {
                                    ArchiveDestination.DOCUMENTS -> DocumentsContent(
                                        state = state,
                                        filter = state.searchFilter,
                                        onQueryChange = onSearchQueryChange,
                                        onFolderFilterChange = onFolderFilterChange,
                                        onSortOrderChange = onSortOrderChange,
                                        onDateFilterChange = onDateFilterChange,
                                        onKindFilterChange = onKindFilterChange,
                                        onSenderFilterChange = onSenderFilterChange,
                                        onResetFilters = onResetFilters,
                                        documentActions = documentActions,
                                        onCreateFirstFolder = newFolderActions.onBegin,
                                        stalledBackup = backup.status?.takeIf { backup.isStalled },
                                        onOpenSettings = { settingsOpen = true },
                                        updatedTo = installedVersion.takeIf { isUpdateUnseen },
                                        onOpenWhatsNew = {
                                            whatsNewOpen = true
                                            onUpdateSeen()
                                        },
                                        onDismissUpdate = onUpdateSeen
                                    )
                                    ArchiveDestination.FOLDERS -> FolderContent(
                                        state = state,
                                        onSelectFolder = { folder ->
                                            onSelectFolder(folder)
                                            destination = ArchiveDestination.DOCUMENTS
                                        },
                                        onUpdateFolderColor = onUpdateFolderColor
                                    )
                                }
                            }
                        }
                    }
                    if (busy) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                        )
                    }
                }
            }
        }
    }

    // What the user enters in a dialog belongs to one scan or document. With the key, rememberSaveable finds
    // it again only for that one. Inputs of rememberSaveable are not enough: after Android has ended the
    // process, it restores the values without comparing them.
    key(state.scanToName ?: state.documentBeingRenamed?.uri) {
        DocumentNameDialog(
            state = state,
            busy = dialogBusy,
            onChooseScanFolder = onChooseScanFolder,
            onNewFolder = newFolderActions.onBegin,
            onSavePendingScan = onSavePendingScan,
            onCancelPendingScan = onCancelPendingScan,
            onSkipImport = onSkipImport,
            onCancelAllImports = onCancelAllImports,
            onRenameDocument = onRenameDocument,
            onCancelRename = onCancelRename
        )
    }
    MoveDocumentDialog(state, dialogBusy, moveActions, onNewFolder = newFolderActions.onBegin)
    key(state.documentBeingEdited?.uri) {
        DocumentDetailsDialog(
            state = state,
            busy = dialogBusy,
            onSave = onUpdateDocumentDetails,
            onCancel = onCancelEditDetails
        )
    }
    DeleteDocumentDialog(
        document = state.documentPendingDeletion,
        busy = dialogBusy,
        onConfirm = onConfirmDelete,
        onCancel = onCancelDelete
    )
    state.selectionPendingDeletion?.let { DeleteSelectionDialog(it, dialogBusy, selectionActions) }
    state.incompleteChange?.let { IncompleteChangeDialog(it, selectionActions.onIncompleteChangeSeen) }
    // Last, so that it is in front of a dialog that opens it. With the key, it opens again in front of the
    // dialog for a scan that returns while it is open.
    key(state.scanToName) {
        state.newFolder?.let { NewFolderDialog(it, newFolderActions) }
    }
}

/** Smaller than the button for scanning, which is what the app is for. */
@Composable
private fun ImportButton(onClick: () -> Unit) {
    FloatingActionButton(
        onClick = onClick,
        modifier = Modifier.height(40.dp),
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Icon(Icons.Default.FileOpen, null, Modifier.size(20.dp))
            Text(stringResource(R.string.import_pdf), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun DocumentsContent(
    state: ArchiveUiState,
    filter: DocumentSearchFilter,
    onQueryChange: (String) -> Unit,
    onFolderFilterChange: (String?) -> Unit,
    onSortOrderChange: (DocumentSortOrder) -> Unit,
    onDateFilterChange: (DocumentDateFilter?) -> Unit,
    onKindFilterChange: (DetailFilter) -> Unit,
    onSenderFilterChange: (DetailFilter) -> Unit,
    onResetFilters: () -> Unit,
    documentActions: DocumentActions,
    onCreateFirstFolder: () -> Unit,
    stalledBackup: BackupStatus?,
    onOpenSettings: () -> Unit,
    updatedTo: String?,
    onOpenWhatsNew: () -> Unit,
    onDismissUpdate: () -> Unit
) {
    val language = textLanguage()
    val kinds = rememberKinds(state, language)
    val visibleDocuments = remember(state.documents, filter) { state.documentsFoundInFields }
    // From the same documents and filter, so that no document is in both.
    val foundInText = state.documentsFoundInText
    val folderColors = remember(state.folders) { state.folders.associate { it.name to it.color } }
    val folderRow = rememberFolderRowState()
    var filterSheetOpen by rememberSaveable { mutableStateOf(false) }
    var openFilter by rememberSaveable { mutableStateOf<DocumentFilterField?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 12.dp,
            end = 20.dp,
            // For the buttons in front of the list.
            bottom = 152.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            // In one item with the search field, which would lose the focus if its position changed. The list
            // does not move either when the notice below it goes while the user has scrolled down.
            if (stalledBackup != null) {
                StalledBackupNotice(stalledBackup, onOpenSettings, Modifier.padding(bottom = 10.dp))
            }
            if (updatedTo != null) {
                UpdateNotice(updatedTo, onOpenWhatsNew, onDismissUpdate, Modifier.padding(bottom = 10.dp))
            }
            OutlinedTextField(
                value = filter.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    Row {
                        if (filter.query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Default.Clear, stringResource(R.string.search_clear))
                            }
                        }
                        FilterButton(filter.activeFilters, onClick = { filterSheetOpen = true })
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge
            )
            if (state.unreadInSearch > 0) {
                Text(
                    stringResource(
                        if (state.unreadInSearch == 1) R.string.unread_in_search_one else R.string.unread_in_search_other,
                        state.unreadInSearch.toString()
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp)
                )
            }
        }
        item {
            FolderFilterRow(state.folders, filter.folderName, onFolderFilterChange, folderRow)
        }
        if (filter.activeFilters > 0) {
            item {
                ActiveFilters(
                    filter,
                    kinds,
                    state.senderSelection,
                    onOpenFilter = { openFilter = it },
                    onRemoveFilter = {
                        when (it) {
                            DocumentFilterField.DATE -> onDateFilterChange(null)
                            DocumentFilterField.KIND -> onKindFilterChange(DetailFilter())
                            DocumentFilterField.SENDER -> onSenderFilterChange(DetailFilter())
                        }
                    },
                    onReset = onResetFilters
                )
            }
        }
        val documentCards = { documents: List<Pair<ArchiveDocument, Passage?>> ->
            items(documents, key = { (document) -> document.uri.toString() }) { (document, passage) ->
                DocumentCard(
                    document,
                    // Every document comes from a listed folder.
                    folderColors[document.folderName] ?: FolderColor.BLUE,
                    passage,
                    isSelected = state.selection?.contains(document.metadataId),
                    documentActions
                )
            }
        }
        documentCards(visibleDocuments.map { it to null })
        if (!foundInText.isNullOrEmpty()) {
            item {
                Text(
                    stringResource(R.string.found_in_text, foundInText.size.toString()),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .semantics { heading() }
                )
            }
            documentCards(foundInText.map { it.document to it.passage })
        }
        // Nothing yet while the texts are being searched.
        if (visibleDocuments.isEmpty() && foundInText?.isEmpty() == true) {
            item {
                val isNarrowed = filter.query.isNotBlank() || filter.activeFilters > 0
                Column(modifier = Modifier.padding(vertical = 32.dp)) {
                    Text(
                        stringResource(if (isNarrowed) R.string.no_matches else R.string.no_documents),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // With active filters, the button is next to their chips.
                    if (isNarrowed && filter.activeFilters == 0) ResetFiltersButton(onResetFilters)
                    if (state.hasNoFolders) {
                        Button(onClick = onCreateFirstFolder, modifier = Modifier.padding(top = 16.dp)) {
                            Text(stringResource(R.string.create_first_folder))
                        }
                    }
                }
            }
        }
    }

    // Before the choice of a filter, which is in front of it.
    if (filterSheetOpen) {
        FilterSheet(
            filter,
            kinds,
            state.senderSelection,
            onOpenFilter = { openFilter = it },
            onSortOrderChange = onSortOrderChange,
            onDismiss = { filterSheetOpen = false }
        )
    }
    val close = { openFilter = null }
    if (openFilter != null) KeepImportsWaiting()
    when (openFilter) {
        DocumentFilterField.DATE -> DateFilterDialog(
            currentFilter = filter.dateFilter,
            onApply = {
                onDateFilterChange(it)
                close()
            },
            onDismiss = close
        )
        DocumentFilterField.KIND -> DetailFilterDialog(
            title = R.string.kind_filter_title,
            without = R.string.without_kind,
            current = filter.kinds,
            optionsFor = { state.kindOptions(it, language) },
            onApply = {
                onKindFilterChange(it)
                close()
            },
            onDismiss = close
        )
        DocumentFilterField.SENDER -> DetailFilterDialog(
            title = R.string.sender_filter_title,
            without = R.string.without_sender,
            current = filter.senders,
            optionsFor = state::senderOptions,
            searchLabel = R.string.sender_filter_search,
            onApply = {
                onSenderFilterChange(it)
                close()
            },
            onDismiss = close
        )
        null -> Unit
    }
}

private enum class DateFilterMode { MONTH, CUSTOM_RANGE }

@Composable
private fun DateFilterDialog(
    currentFilter: DocumentDateFilter?,
    onApply: (DocumentDateFilter?) -> Unit,
    onDismiss: () -> Unit
) {
    val initialMonth = currentFilter?.from?.let(YearMonth::from) ?: YearMonth.now()
    var field by rememberSaveable {
        mutableStateOf(currentFilter?.field ?: DocumentDateField.DOCUMENT_DATE)
    }
    var mode by rememberSaveable {
        mutableStateOf(
            if (currentFilter != null &&
                currentFilter.from.dayOfMonth == 1 &&
                currentFilter.untilExclusive == currentFilter.from.plusMonths(1)
            ) DateFilterMode.MONTH else DateFilterMode.CUSTOM_RANGE
        )
    }
    var month by rememberSaveable { mutableStateOf(initialMonth) }
    var from by rememberSaveable { mutableStateOf(currentFilter?.from ?: LocalDate.now()) }
    var through by rememberSaveable {
        mutableStateOf(currentFilter?.untilExclusive?.minusDays(1) ?: LocalDate.now())
    }
    var pickingStart by rememberSaveable { mutableStateOf(false) }
    var pickingEnd by rememberSaveable { mutableStateOf(false) }
    val dates = dateFormats()
    val customRangeValid = through >= from

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.date_filter_title)) },
        text = {
            // In landscape or with a large font, not everything fits.
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.date_field), style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DocumentDateField.entries.forEach { option ->
                        FilterChip(
                            selected = field == option,
                            onClick = { field = option },
                            label = { Text(stringResource(option.label)) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == DateFilterMode.MONTH,
                        onClick = { mode = DateFilterMode.MONTH },
                        label = { Text(stringResource(R.string.date_filter_month)) }
                    )
                    FilterChip(
                        selected = mode == DateFilterMode.CUSTOM_RANGE,
                        onClick = { mode = DateFilterMode.CUSTOM_RANGE },
                        label = { Text(stringResource(R.string.date_filter_custom_range)) }
                    )
                }
                if (mode == DateFilterMode.MONTH) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { month = month.minusYears(1) }) {
                            Text(stringResource(R.string.previous))
                        }
                        Text(month.year.toString(), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { month = month.plusYears(1) }) {
                            Text(stringResource(R.string.next))
                        }
                    }
                    Month.entries.chunked(3).forEach { months ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            months.forEach { option ->
                                FilterChip(
                                    selected = month.month == option,
                                    onClick = { month = YearMonth.of(month.year, option) },
                                    label = { Text(dates.format(option)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                } else {
                    Text(stringResource(R.string.date_from), style = MaterialTheme.typography.labelLarge)
                    Button(onClick = { pickingStart = true }) {
                        Text(dates.format(from))
                    }
                    Text(stringResource(R.string.date_through), style = MaterialTheme.typography.labelLarge)
                    Button(onClick = { pickingEnd = true }) {
                        Text(dates.format(through))
                    }
                    if (!customRangeValid) {
                        Text(
                            stringResource(R.string.date_range_invalid),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApply(
                        if (mode == DateFilterMode.MONTH) {
                            DocumentDateFilter(
                                field,
                                month.atDay(1),
                                month.plusMonths(1).atDay(1)
                            )
                        } else {
                            DocumentDateFilter(field, from, through.plusDays(1))
                        }
                    )
                },
                enabled = mode == DateFilterMode.MONTH || customRangeValid
            ) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = {
            if (currentFilter != null) ClearFilterButton { onApply(null) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )

    if (pickingStart) {
        SingleDatePickerDialog(
            initialDate = from,
            onSelected = {
                from = it
                pickingStart = false
            },
            onDismiss = { pickingStart = false }
        )
    }
    if (pickingEnd) {
        SingleDatePickerDialog(
            initialDate = through,
            onSelected = {
                through = it
                pickingEnd = false
            },
            onDismiss = { pickingEnd = false }
        )
    }
}

@Composable
private fun DocumentCard(
    document: ArchiveDocument,
    folderColor: FolderColor,
    /** Where the search found the document, if only its text shows why. */
    passage: Passage?,
    /** Null if the user is not selecting documents. */
    isSelected: Boolean?,
    actions: DocumentActions
) {
    val dates = dateFormats()
    val select = { actions.onToggleSelected(document) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onLongClick = select,
                onClick = { if (isSelected == null) actions.onOpen(document, passage?.page ?: 1) else select() }
            )
            .semantics { if (isSelected != null) selected = isSelected },
        colors = CardDefaults.cardColors(
            containerColor = with(MaterialTheme.colorScheme) {
                if (isSelected == true) secondaryContainer else surfaceContainerLow
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DocumentSymbol(folderColor, Modifier.padding(end = 14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    document.name.removeSuffix(".pdf"),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val language = textLanguage()
                val details = remember(document, language) { document.detailsMissingInName(language) }
                if (details.isNotEmpty()) {
                    Text(
                        details.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    listOfNotNull(
                        document.folderName,
                        document.documentDate?.let { dates.format(it) }
                            ?: document.lastModified.takeIf { it > 0L }?.let {
                            stringResource(R.string.file_date_line, dates.format(it))
                        }
                    )
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (passage != null) PassageText(passage)
            }
            if (isSelected == null) DocumentMenu(document, actions)
            // As large as the button of the menu, so that the text does not wrap anew.
            else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Checkbox(isSelected, null) }
        }
    }
}

@Composable
private fun PassageText(passage: Passage) {
    val highlight = SpanStyle(
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        background = MaterialTheme.colorScheme.tertiaryContainer,
        fontWeight = FontWeight.Bold
    )
    // With a large font or a long word, two lines can be too short for the words before the match too.
    var startsWithMatch by remember(passage) { mutableStateOf(false) }
    val (text, match) = with(passage) {
        if (startsWithMatch) "…${text.substring(match.first)}" to 1..match.last - match.first + 1 else text to match
    }
    // A screen reader gets one sentence instead of a piece of text and a number.
    val description = stringResource(R.string.passage_description, passage.page.toString(), passage.text.trim('…'))
    Text(
        buildAnnotatedString {
            append(text)
            addStyle(highlight, match.first, match.last + 1)
        },
        onTextLayout = {
            val visibleEnd = it.getLineEnd(it.lineCount - 1, visibleEnd = true)
            if (passage.match.first > 0 && visibleEnd <= match.last) startsWithMatch = true
        },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(top = 6.dp)
            .semantics { contentDescription = description }
    )
    Text(
        stringResource(R.string.passage_page, passage.page.toString()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clearAndSetSemantics {}
    )
}

@Composable
private fun DeleteDocumentDialog(
    document: ArchiveDocument?,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    if (document == null) return

    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text(stringResource(R.string.delete_title)) },
        text = {
            Text(stringResource(R.string.delete_text, document.name))
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !busy) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

@Composable
private fun FolderContent(
    state: ArchiveUiState,
    onSelectFolder: (ArchiveFolder) -> Unit,
    onUpdateFolderColor: (ArchiveFolder, FolderColor) -> Unit
) {
    var folderForColor by remember { mutableStateOf<ArchiveFolder?>(null) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Text(
            stringResource(R.string.folders),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 16.dp, bottom = 12.dp)
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 4.dp, bottom = 100.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.folders, key = { it.name }) { folder ->
                val count = state.documents.count { it.folderName == folder.name }
                val accent = folderAccentColor(folder.color)
                Card(
                    modifier = Modifier.clickable { onSelectFolder(folder) },
                    colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.14f))
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FolderSymbol(folder.color)
                            Box {
                                var menuExpanded by remember { mutableStateOf(false) }
                                IconButton(onClick = { menuExpanded = true }) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        stringResource(R.string.folder_options, folder.name)
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.change_color)) },
                                        leadingIcon = { Icon(Icons.Default.Palette, null) },
                                        onClick = {
                                            menuExpanded = false
                                            folderForColor = folder
                                        }
                                    )
                                }
                            }
                        }
                        Text(
                            folder.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 14.dp)
                        )
                        Text(
                            // Not a plural resource: Android would pick its form by the phone's language,
                            // even where the texts fall back to English. It would write a number passed
                            // as such in that language's digits, too.
                            stringResource(
                                if (count == 1) R.string.document_count_one
                                else R.string.document_count_other,
                                count.toString()
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    folderForColor?.let { folder ->
        KeepImportsWaiting()
        FolderColorDialog(
            folder = folder,
            onApply = { color ->
                onUpdateFolderColor(folder, color)
                folderForColor = null
            },
            onDismiss = { folderForColor = null }
        )
    }
}

@Composable
private fun FolderColorDialog(
    folder: ArchiveFolder,
    onApply: (FolderColor) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedColor by remember(folder) { mutableStateOf(folder.color) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.folder_color)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.folder_color_text, folder.name))
                FolderColorChoice(selectedColor, onSelect = { selectedColor = it })
            }
        },
        confirmButton = {
            Button(onClick = { onApply(selectedColor) }) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

/** Call it inside a `key` for the scan or document it shows. */
@Composable
private fun DocumentNameDialog(
    state: ArchiveUiState,
    busy: Boolean,
    onChooseScanFolder: (ArchiveFolder) -> Unit,
    onNewFolder: () -> Unit,
    onSavePendingScan: (name: String, details: DocumentDetails, suggestionSeen: Boolean) -> Unit,
    onCancelPendingScan: () -> Unit,
    onSkipImport: () -> Unit,
    onCancelAllImports: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onCancelRename: () -> Unit
) {
    val dates = dateFormats()
    val isNamingScan = state.scanToName != null
    val importedName = state.importedName
    val row = state.importRow.takeIf { it.current != null && it.hasSeveral }
    val isRenaming = state.documentBeingRenamed != null
    if (!isNamingScan && !isRenaming) return

    // Date, kind and sender are recognised while the dialog is open. Once the user has changed or
    // cleared one of them, theirs counts. The same goes for the name, until it is reset.
    var chosenDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var hasChosenDate by rememberSaveable { mutableStateOf(false) }
    val documentDate = if (hasChosenDate) chosenDate else state.recognizedDocument.date
    val isRecognizingDate = state.isRecognizing && !hasChosenDate
    fun chooseDate(date: LocalDate?) {
        chosenDate = date
        hasChosenDate = true
    }
    var typedName by rememberSaveable { mutableStateOf<String?>(null) }
    val language = textLanguage()
    val kindInput = rememberKindInput(language)
    val senderInput = rememberSaveable(saver = DetailInput.Saver) { DetailInput() }
    val suggestionSeen = senderInput.typed == null || senderInput.shownBefore.isNotEmpty()
    val kinds = rememberKinds(state, language)
    val senders = state.senderSelection
    val kind = kindInput.typed ?: kinds.spellingOf(state.recognizedDocument.kind.orEmpty())
    val sender = senderInput.typed ?: state.senderSuggestion?.sender.orEmpty()
    val details = DocumentDetails.fromFields(
        documentDate,
        kinds.toStoreAfterChange(from = kindInput.shownBefore, to = kind),
        senders.toStoreAfterChange(from = senderInput.shownBefore, to = sender)
    )
    val documentName = typedName
        ?: if (isNamingScan) state.suggestedScanName(details, language) else state.suggestedDocumentName.orEmpty()
    val isRecognizingName = isNamingScan && state.isRecognizing && typedName == null
    var isAskingToDiscard by rememberSaveable { mutableStateOf(false) }
    var datePickerOpen by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = {
            if (!busy) {
                if (isNamingScan) isAskingToDiscard = true else onCancelRename()
            }
        },
        // A tap next to it happens too easily for what a scan costs. The back gesture asks first.
        properties = DialogProperties(dismissOnClickOutside = !isNamingScan),
        title = {
            Column {
                Text(
                    stringResource(
                        when {
                            !isNamingScan -> R.string.rename_title
                            importedName != null -> R.string.name_import_title
                            else -> R.string.name_scan_title
                        }
                    )
                )
                if (row != null) {
                    Text(
                        stringResource(R.string.import_position, row.position, row.total),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // With the keyboard open, not everything fits. An error stays in view below.
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isNamingScan) {
                        state.noticesInDialog.forEach { Text(it.resolve(), style = MaterialTheme.typography.bodyMedium) }
                        if (importedName != null) {
                            ImportedFile(importedName, state.firstPage, state.isRecognizing, state.isImportUnreadable)
                        }
                        FolderField(
                            folder = state.scanFolder,
                            folders = state.folders,
                            onChoose = onChooseScanFolder,
                            onNewFolder = onNewFolder,
                            enabled = !busy
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(onClick = { datePickerOpen = true }, enabled = !busy) {
                                Icon(Icons.Default.CalendarMonth, null)
                                Text(
                                    documentDate?.let(dates::format) ?: stringResource(
                                        if (isRecognizingDate) R.string.recognizing_date
                                        else R.string.set_document_date
                                    ),
                                    modifier = Modifier.padding(start = 6.dp)
                                )
                            }
                            if (documentDate != null) {
                                TextButton(
                                    onClick = { chooseDate(null) },
                                    enabled = !busy
                                ) { Text(stringResource(R.string.no_date)) }
                            }
                        }
                        DetailField(
                            value = kind,
                            onValueChange = { kindInput.change(from = kind, to = it) },
                            selection = kinds,
                            label = if (state.isRecognizing && kindInput.typed == null) R.string.recognizing_kind
                            else R.string.kind,
                            enabled = !busy
                        )
                        DetailField(
                            value = sender,
                            onValueChange = { senderInput.change(from = sender, to = it) },
                            selection = senders,
                            label = if (state.isRecognizing && senderInput.typed == null) R.string.recognizing_sender
                            else R.string.sender,
                            enabled = !busy,
                            hint = state.senderSuggestion?.takeIf { senderInput.typed == null }?.let { suggestion ->
                                suggestion.learnedBy
                                    ?.let { stringResource(R.string.sender_learned, it.displayText()) }
                                    ?: stringResource(R.string.sender_recognized)
                            }
                        )
                    }
                    OutlinedTextField(
                        value = documentName,
                        onValueChange = { typedName = it },
                        label = { Text(stringResource(R.string.pdf_name)) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        supportingText = {
                            Text(
                                stringResource(
                                    if (isRecognizingName) R.string.recognizing_name else R.string.pdf_name_hint
                                )
                            )
                        }
                    )
                    if (isNamingScan && typedName != null) {
                        TextButton(onClick = { typedName = null }, enabled = !busy) {
                            Text(stringResource(R.string.reset_name))
                        }
                    }
                }
                state.message?.let { message ->
                    Text(message.resolve(), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isNamingScan) onSavePendingScan(documentName, details, suggestionSeen)
                    else onRenameDocument(documentName)
                },
                enabled = documentName.isNotBlank() && !busy
            ) { Text(stringResource(if (isNamingScan) R.string.save else R.string.rename)) }
        },
        dismissButton = {
            if (row != null) {
                TextButton(
                    onClick = { if (row.left.size > 1) isAskingToDiscard = true else onCancelAllImports() },
                    enabled = !busy
                ) { Text(stringResource(R.string.cancel_all_imports)) }
                TextButton(onClick = onSkipImport, enabled = !busy) { Text(stringResource(R.string.skip_import)) }
            } else {
                TextButton(
                    onClick = { if (isNamingScan) onCancelPendingScan() else onCancelRename() },
                    enabled = !busy
                ) { Text(stringResource(R.string.cancel)) }
            }
        }
    )

    if (datePickerOpen) {
        SingleDatePickerDialog(
            initialDate = documentDate ?: LocalDate.now(),
            onSelected = {
                chooseDate(it)
                datePickerOpen = false
            },
            onDismiss = { datePickerOpen = false }
        )
    }
    if (isAskingToDiscard) {
        DiscardScanDialog(
            imports = if (importedName != null) state.importRow.left.size else 0,
            busy = busy,
            onDiscard = if (importedName != null) onCancelAllImports else onCancelPendingScan,
            onKeep = { isAskingToDiscard = false }
        )
    }
}

/**
 * Asks before a scan or this number of [imports] is discarded. Going back once more keeps them, so that one gesture
 * too many cannot cost them.
 */
@Composable
private fun DiscardScanDialog(imports: Int, busy: Boolean, onDiscard: () -> Unit, onKeep: () -> Unit) {
    @Composable
    fun textFor(@StringRes scan: Int, @StringRes import: Int, @StringRes several: Int) = when (imports) {
        0 -> stringResource(scan)
        1 -> stringResource(import)
        else -> stringResource(several, imports)
    }
    AlertDialog(
        onDismissRequest = onKeep,
        title = {
            Text(textFor(R.string.discard_scan_title, R.string.discard_import_title, R.string.discard_imports_title))
        },
        text = { Text(textFor(R.string.discard_scan_text, R.string.discard_import_text, R.string.discard_imports_text)) },
        confirmButton = {
            Button(onClick = onDiscard, enabled = !busy) { Text(stringResource(R.string.discard)) }
        },
        dismissButton = {
            TextButton(onClick = onKeep) {
                Text(textFor(R.string.keep_scan, R.string.keep_import, R.string.keep_imports))
            }
        }
    )
}

@Composable
private fun rememberKinds(state: ArchiveUiState, language: TextLanguage): DetailSelection =
    remember(state.documents, language) { state.kindSelection(language) }

/** What the user enters as the kind stays as typed, until a change of the language translates it. */
@Composable
private fun rememberKindInput(language: TextLanguage): DetailInput {
    val input = rememberSaveable(saver = DetailInput.Saver) { DetailInput() }
    var shownIn by rememberSaveable { mutableStateOf(language) }
    if (shownIn != language) {
        input.replaceTyped { kindShownIn(language, it) }
        shownIn = language
    }
    return input
}

/** What the user has entered in the field for a kind or a sender. */
private class DetailInput(typed: String? = null, shownBefore: String = "") {
    /** Null until the user changes the field. */
    var typed by mutableStateOf(typed)
        private set

    /** What the field showed when the user first changed it. A result that arrives later is never shown. */
    var shownBefore by mutableStateOf(shownBefore)
        private set

    fun change(from: String, to: String) {
        if (typed == null) shownBefore = from
        typed = to
    }

    /** Changes what the user has typed, if anything. It still counts as typed. */
    fun replaceTyped(replacement: (String) -> String) {
        typed = typed?.let(replacement)
    }

    companion object {
        val Saver = listSaver<DetailInput, String?>(
            save = { listOf(it.typed, it.shownBefore) },
            restore = { (typed, shownBefore) -> DetailInput(typed, shownBefore.orEmpty()) }
        )
    }
}

/** Takes any text and offers what is in the [selection]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailField(
    value: String,
    onValueChange: (String) -> Unit,
    selection: DetailSelection,
    @StringRes label: Int,
    enabled: Boolean,
    hint: String? = null
) {
    var open by remember { mutableStateOf(false) }
    // A field that is already filled still shows every entry when it is opened.
    var narrowed by remember { mutableStateOf(false) }
    // Typing replaces it, so that the matches start at the first one.
    var scrollState by remember { mutableStateOf(ScrollState(0)) }
    val entries = remember(selection, value, narrowed) {
        if (narrowed) selection.narrowedTo(value) else selection.entries
    }
    // With nothing else to choose, the list would only cover the fields below.
    val isOpen = open && enabled && entries.any { it != value }

    ExposedDropdownMenuBox(
        expanded = isOpen,
        onExpandedChange = {
            open = it
            narrowed = false
        }
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onValueChange(it)
                open = true
                narrowed = true
                scrollState = ScrollState(0)
            },
            label = { Text(stringResource(label)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isOpen) },
            supportingText = hint?.let { { Text(it) } },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, enabled)
                .onFocusChanged { if (!it.isFocused) open = false }
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = isOpen, onDismissRequest = { open = false }, scrollState = scrollState) {
            entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(entry) },
                    onClick = {
                        onValueChange(entry)
                        open = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                )
            }
        }
    }
}

/** Call it inside a `key` for the scan or document it shows. */
@Composable
private fun DocumentDetailsDialog(
    state: ArchiveUiState,
    busy: Boolean,
    onSave: (DocumentDetails) -> Unit,
    onCancel: () -> Unit
) {
    val document = state.documentBeingEdited ?: return
    val dates = dateFormats()
    var documentDate by rememberSaveable { mutableStateOf(document.documentDate) }
    val language = textLanguage()
    val kinds = rememberKinds(state, language)
    val kindInput = rememberKindInput(language)
    val kind = kindInput.typed ?: kindShownIn(language, document.kind.orEmpty())
    var sender by rememberSaveable { mutableStateOf(document.sender.orEmpty()) }
    var datePickerOpen by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text(stringResource(R.string.details_title)) },
        text = {
            // With the keyboard open, not everything fits.
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(document.name, fontWeight = FontWeight.Medium)
                document.createdAt?.let {
                    Text(
                        stringResource(R.string.added_on, dates.format(it)),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                document.updatedAt?.let {
                    Text(
                        stringResource(R.string.updated_on, dates.format(it)),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { datePickerOpen = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CalendarMonth, null)
                    Text(
                        documentDate?.let(dates::format)
                            ?: stringResource(R.string.set_document_date),
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
                if (documentDate != null) {
                    OutlinedButton(
                        onClick = { documentDate = null },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Clear, contentDescription = null)
                        Text(
                            stringResource(R.string.clear_document_date),
                            modifier = Modifier.padding(start = 6.dp)
                        )
                    }
                }
                DetailField(
                    value = kind,
                    onValueChange = { kindInput.change(from = kind, to = it) },
                    selection = kinds,
                    label = R.string.kind,
                    enabled = !busy
                )
                DetailField(sender, { sender = it }, state.senderSelection, label = R.string.sender, enabled = !busy)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        state.editedDetails(document, DocumentDetails.fromFields(documentDate, kind, sender), language)
                    )
                },
                enabled = !busy
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        }
    )

    if (datePickerOpen) {
        SingleDatePickerDialog(
            initialDate = documentDate ?: LocalDate.now(),
            onSelected = {
                documentDate = it
                datePickerOpen = false
            },
            onDismiss = { datePickerOpen = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SingleDatePickerDialog(
    initialDate: LocalDate,
    onSelected: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val dates = dateFormats()
    val pickerState = rememberDatePickerState(initialDate, dates.locale)
    // The chosen date is written as everywhere else in the app.
    val pickerFormatter = remember(dates) {
        val default = DatePickerDefaults.dateFormatter()
        object : DatePickerFormatter by default {
            override fun formatDate(
                dateMillis: Long?,
                locale: CalendarLocale,
                forContentDescription: Boolean
            ): String? = if (forContentDescription) {
                default.formatDate(dateMillis, locale, forContentDescription = true)
            } else {
                dateMillis?.let { dates.format(it.toUtcLocalDate()) }
            }
        }
    }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let { onSelected(it.toUtcLocalDate()) }
                },
                enabled = pickerState.selectedDateMillis != null
            ) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    ) {
        // In landscape, the calendar does not fit.
        DatePicker(
            state = pickerState,
            modifier = Modifier.verticalScroll(rememberScrollState()),
            dateFormatter = pickerFormatter
        )
    }
}

/** Material's own version always takes the phone's language, even where the texts fall back to English. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberDatePickerState(initialDate: LocalDate, locale: Locale): DatePickerState =
    rememberSaveable(
        saver = listSaver(
            save = {
                listOf(
                    it.selectedDateMillis,
                    it.displayedMonthMillis,
                    it.displayMode == DisplayMode.Input
                )
            },
            restore = { (selected, month, isInput) ->
                DatePickerState(
                    locale = locale,
                    initialSelectedDateMillis = selected as Long?,
                    initialDisplayedMonthMillis = month as Long?,
                    initialDisplayMode = if (isInput == true) DisplayMode.Input else DisplayMode.Picker
                )
            }
        )
    ) {
        DatePickerState(locale = locale, initialSelectedDateMillis = initialDate.toUtcMillis())
    }

private fun LocalDate.toUtcMillis(): Long =
    atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcLocalDate(): LocalDate =
    Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
