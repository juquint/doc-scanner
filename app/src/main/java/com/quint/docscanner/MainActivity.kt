package com.quint.docscanner

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFolderUpload
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Scanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CalendarLocale
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerFormatter
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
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
import com.quint.docscanner.data.RoomLearnedSenders
import com.quint.docscanner.reading.RoomTextSearch
import com.quint.docscanner.recognition.DocumentRecognizer
import com.quint.docscanner.recognition.MlKitPageTextReader
import com.quint.docscanner.recognition.kindShownIn
import com.quint.docscanner.ui.theme.DocScannerTheme
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var archiveViewModel: ArchiveViewModel
    private lateinit var backupViewModel: BackupViewModel
    private lateinit var installedVersion: InstalledVersion
    private var isScannerOpening by mutableStateOf(false)
    private var language by mutableStateOf(AppLanguage.SYSTEM)
    private var appearance by mutableStateOf(Appearance.SYSTEM)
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

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        isScannerOpening = false
        if (activityResult.resultCode != RESULT_OK) {
            archiveViewModel.showMessage(UiText(R.string.scan_cancelled))
            return@registerForActivityResult
        }

        val result = GmsDocumentScanningResult.fromActivityResultIntent(activityResult.data)
        val pdfUri = result?.pdf?.uri
        if (pdfUri == null) {
            archiveViewModel.showMessage(UiText(R.string.scanner_no_pdf))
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
        super.onCreate(savedInstanceState)
        archiveViewModel = ViewModelProvider(
            this,
            ArchiveViewModel.Factory(
                ArchiveRepository(applicationContext),
                DocumentRecognizer(MlKitPageTextReader(applicationContext)),
                RoomLearnedSenders(ArchiveDatabase.getInstance(applicationContext).learnedSenderDao()),
                RoomTextSearch(ArchiveDatabase.getInstance(applicationContext).documentTextDao())
            )
        )[ArchiveViewModel::class.java]
        backupViewModel = ViewModelProvider(
            this,
            BackupViewModel.Factory(ArchiveBackup(applicationContext), archiveViewModel::showMessage, archiveViewModel::reloadQuietly)
        )[BackupViewModel::class.java]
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

        setContent {
            DocScannerTheme {
                ArchiveScreen(
                    state = archiveViewModel.uiState,
                    isScannerOpening = isScannerOpening,
                    onChooseRoot = { archiveRootLauncher.launch(archiveViewModel.uiState.rootUri) },
                    onCreateFolder = archiveViewModel::createFolder,
                    onSelectFolder = archiveViewModel::selectFolder,
                    onUpdateFolderColor = archiveViewModel::updateFolderColor,
                    onScan = ::startScan,
                    onOpenDocument = ::openDocument,
                    onBeginRename = archiveViewModel::beginRename,
                    onBeginEditDetails = archiveViewModel::beginEditDetails,
                    onRequestDelete = archiveViewModel::requestDelete,
                    onSavePendingScan = archiveViewModel::savePendingScan,
                    onCancelPendingScan = archiveViewModel::cancelPendingScan,
                    onRenameDocument = archiveViewModel::renameDocument,
                    onCancelRename = archiveViewModel::cancelRename,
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
                    onDeleteLearnedSender = archiveViewModel::deleteLearnedSender,
                    backup = backupViewModel.uiState,
                    backupActions = backupActions,
                    installedVersion = installedVersion.name,
                    isUpdateUnseen = isUpdateUnseen,
                    onUpdateSeen = {
                        installedVersion.markSeen()
                        isUpdateUnseen = false
                    },
                    onMessageShown = archiveViewModel::messageShown
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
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

    private fun startScan() {
        if (archiveViewModel.uiState.selectedFolder == null) {
            archiveViewModel.showMessage(UiText(R.string.scan_needs_folder))
            return
        }
        isScannerOpening = true
        archiveViewModel.showMessage(UiText(R.string.scanner_opening))
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { intentSender ->
                // Recreated meanwhile, for example by a change of language. Launching would crash.
                if (isDestroyed) {
                    // Replaces "Opening scanner…", which the new screen would go on showing.
                    archiveViewModel.showMessage(UiText(R.string.scan_cancelled))
                    return@addOnSuccessListener
                }
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                isScannerOpening = false
                archiveViewModel.showMessage(
                    failureText(
                        R.string.failed_open_scanner,
                        error,
                        R.string.cause_unknown
                    )
                )
            }
    }

    private fun openDocument(document: ArchiveDocument) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(document.uri, "application/pdf")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            archiveViewModel.showMessage(UiText(R.string.no_pdf_viewer))
        }
    }
}

private enum class ArchiveDestination { DOCUMENTS, FOLDERS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    state: ArchiveUiState,
    isScannerOpening: Boolean,
    onChooseRoot: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onSelectFolder: (ArchiveFolder) -> Unit,
    onUpdateFolderColor: (ArchiveFolder, FolderColor) -> Unit,
    onScan: () -> Unit,
    onOpenDocument: (ArchiveDocument) -> Unit,
    onBeginRename: (ArchiveDocument) -> Unit,
    onBeginEditDetails: (ArchiveDocument) -> Unit,
    onRequestDelete: (ArchiveDocument) -> Unit,
    onSavePendingScan: (name: String, details: DocumentDetails, suggestionSeen: Boolean) -> Unit,
    onCancelPendingScan: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onCancelRename: () -> Unit,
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
    onDeleteLearnedSender: (Long) -> Unit,
    backup: BackupUiState,
    backupActions: BackupActions,
    installedVersion: String,
    isUpdateUnseen: Boolean,
    onUpdateSeen: () -> Unit,
    onMessageShown: () -> Unit,
    modifier: Modifier = Modifier
) {
    var destination by rememberSaveable { mutableStateOf(ArchiveDestination.DOCUMENTS) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    // Opened through the notice. The settings open the page themselves, because it leads back to them.
    var whatsNewOpen by rememberSaveable { mutableStateOf(false) }
    var newFolderName by rememberSaveable { mutableStateOf("") }
    val busy = state.isLoading || isScannerOpening
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(state.message) {
        state.message?.takeUnless { state.scanToName != null || state.documentBeingRenamed != null }
            ?.let {
                snackbarHostState.showSnackbar(it.resolve(resources))
                onMessageShown()
            }
    }

    // On any screen, because checking the folder can take a while.
    backup.otherBackup?.let { RestoreDialog(it, backupActions.onRestore, backupActions.onDeclineRestore) }
    if (settingsOpen) {
        SettingsScreen(
            language = language,
            onLanguageChange = onLanguageChange,
            appearance = appearance,
            onAppearanceChange = onAppearanceChange,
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
    } else if (state.rootUri == null) {
        ArchiveSetupScreen(
            busy = busy,
            errorMessage = state.message,
            onChooseRoot = onChooseRoot,
            onOpenSettings = { settingsOpen = true },
            modifier = modifier
        )
    } else {
        Scaffold(
            modifier = modifier,
            topBar = {
                TopAppBar(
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
                    actions = {
                        IconButton(onClick = onChooseRoot, enabled = !busy) {
                            Icon(
                                Icons.Default.DriveFolderUpload,
                                stringResource(R.string.change_archive_location)
                            )
                        }
                        SettingsButton(onClick = { settingsOpen = true })
                    }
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
                if (destination == ArchiveDestination.DOCUMENTS && state.selectedFolder != null) {
                    ExtendedFloatingActionButton(
                        onClick = onScan,
                        expanded = !busy,
                        icon = { Icon(Icons.Default.Scanner, null) },
                        text = { Text(stringResource(R.string.scan)) }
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
                if (state.archiveLoadFailed) {
                    ArchiveReconnectContent(onChooseRoot = onChooseRoot)
                } else when (destination) {
                    // An open filter and what is chosen in it belong to one archive.
                    ArchiveDestination.DOCUMENTS -> key(state.rootUri) {
                        DocumentsContent(
                            state = state,
                            filter = state.searchFilter,
                            onQueryChange = onSearchQueryChange,
                            onFolderFilterChange = onFolderFilterChange,
                            onSortOrderChange = onSortOrderChange,
                            onDateFilterChange = onDateFilterChange,
                            onKindFilterChange = onKindFilterChange,
                            onSenderFilterChange = onSenderFilterChange,
                            onResetFilters = onResetFilters,
                            onOpenDocument = onOpenDocument,
                            onBeginRename = onBeginRename,
                            onBeginEditDetails = onBeginEditDetails,
                            onRequestDelete = onRequestDelete,
                            stalledBackup = backup.status?.takeIf { backup.isStalled },
                            onOpenSettings = { settingsOpen = true },
                            updatedTo = installedVersion.takeIf { isUpdateUnseen },
                            onOpenWhatsNew = {
                                whatsNewOpen = true
                                onUpdateSeen()
                            },
                            onDismissUpdate = onUpdateSeen
                        )
                    }
                    ArchiveDestination.FOLDERS -> FolderContent(
                        state = state,
                        newFolderName = newFolderName,
                        onNewFolderNameChange = { newFolderName = it },
                        onCreateFolder = {
                            onCreateFolder(newFolderName)
                            newFolderName = ""
                        },
                        onSelectFolder = { folder ->
                            onSelectFolder(folder)
                            destination = ArchiveDestination.DOCUMENTS
                        },
                        onUpdateFolderColor = onUpdateFolderColor
                    )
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

    // What the user enters in a dialog belongs to one scan or document. With the key, rememberSaveable finds
    // it again only for that one. Inputs of rememberSaveable are not enough: after Android has ended the
    // process, it restores the values without comparing them.
    key(state.scanToName ?: state.documentBeingRenamed?.uri) {
        DocumentNameDialog(
            state = state,
            busy = busy,
            onSavePendingScan = onSavePendingScan,
            onCancelPendingScan = onCancelPendingScan,
            onRenameDocument = onRenameDocument,
            onCancelRename = onCancelRename
        )
    }
    key(state.documentBeingEdited?.uri) {
        DocumentDetailsDialog(
            state = state,
            busy = busy,
            onSave = onUpdateDocumentDetails,
            onCancel = onCancelEditDetails
        )
    }
    DeleteDocumentDialog(
        document = state.documentPendingDeletion,
        busy = busy,
        onConfirm = onConfirmDelete,
        onCancel = onCancelDelete
    )
}

@Composable
private fun ArchiveReconnectContent(onChooseRoot: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Default.FolderOpen,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Text(
            stringResource(R.string.reconnect_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 20.dp)
        )
        Text(
            stringResource(R.string.reconnect_text),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
        Text(
            stringResource(R.string.reconnect_restore),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
        )
        Button(onClick = onChooseRoot) {
            Text(stringResource(R.string.reconnect_choose))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveSetupScreen(
    busy: Boolean,
    errorMessage: UiText?,
    onChooseRoot: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(title = {}, actions = { SettingsButton(onClick = onOpenSettings) })
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                Icons.Default.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                stringResource(R.string.setup_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(top = 20.dp)
            )
            Text(
                stringResource(R.string.setup_text),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
            Text(
                stringResource(R.string.setup_restore),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
            )
            Button(onClick = onChooseRoot, enabled = !busy) {
                Text(stringResource(R.string.setup_choose))
            }
            errorMessage?.let { message ->
                Text(
                    message.resolve(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 16.dp)
                )
            }
            if (busy) CircularProgressIndicator(modifier = Modifier.padding(top = 24.dp))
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
    onOpenDocument: (ArchiveDocument) -> Unit,
    onBeginRename: (ArchiveDocument) -> Unit,
    onBeginEditDetails: (ArchiveDocument) -> Unit,
    onRequestDelete: (ArchiveDocument) -> Unit,
    stalledBackup: BackupStatus?,
    onOpenSettings: () -> Unit,
    updatedTo: String?,
    onOpenWhatsNew: () -> Unit,
    onDismissUpdate: () -> Unit
) {
    val language = textLanguage()
    val kinds = rememberKinds(state, language)
    val visibleDocuments = remember(state.documents, filter) { filterAndSortDocuments(state.documents, filter) }
    // From the same documents and filter, so that no document is in both.
    val foundInText = state.documentsFoundInText
    var openFilter by rememberSaveable { mutableStateOf<OpenFilter?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            top = 12.dp,
            end = 20.dp,
            bottom = 100.dp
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
                    if (filter.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, stringResource(R.string.search_clear))
                        }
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
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = filter.folderName == null,
                    onClick = { onFolderFilterChange(null) },
                    label = { Text(stringResource(R.string.filter_all)) }
                )
                state.folders.forEach { folder ->
                    val accent = folderAccentColor(folder.color)
                    FilterChip(
                        selected = filter.folderName == folder.name,
                        onClick = { onFolderFilterChange(folder.name) },
                        label = { Text(folder.name) },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Folder,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = accent.copy(alpha = 0.10f),
                            selectedContainerColor = accent.copy(alpha = 0.28f),
                            labelColor = MaterialTheme.colorScheme.onSurface,
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            }
        }
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = filter.dateFilter != null,
                    onClick = { openFilter = OpenFilter.DATE },
                    leadingIcon = { Icon(Icons.Default.CalendarMonth, null) },
                    label = { Text(filter.dateFilter?.displayLabel() ?: stringResource(R.string.filter_date)) }
                )
                DetailFilterChip(
                    filter.kinds, kinds, R.string.kind, R.string.without_kind,
                    onClick = { openFilter = OpenFilter.KIND }
                )
                DetailFilterChip(
                    filter.senders, state.senderSelection, R.string.sender, R.string.without_sender,
                    onClick = { openFilter = OpenFilter.SENDER }
                )
            }
            // Below the row, where it is in view however long the chips are.
            if (filter.hasActiveChip) ResetFiltersButton(onResetFilters)
        }
        item {
            var sortMenuExpanded by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    filter.folderName ?: stringResource(R.string.documents),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 4.dp)
                )
                Box {
                    TextButton(onClick = { sortMenuExpanded = true }) {
                        Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null)
                        Text(stringResource(filter.sortOrder.label), modifier = Modifier.padding(start = 6.dp))
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false }
                    ) {
                        DocumentSortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(order.label),
                                        fontWeight = if (order == filter.sortOrder) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        }
                                    )
                                },
                                onClick = {
                                    onSortOrderChange(order)
                                    sortMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        }
        val documentCards = { documents: List<Pair<ArchiveDocument, Passage?>> ->
            items(documents, key = { (document) -> document.uri.toString() }) { (document, passage) ->
                DocumentCard(
                    document,
                    passage,
                    onOpenDocument,
                    onBeginRename,
                    onBeginEditDetails,
                    onRequestDelete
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
                val isNarrowed = filter.query.isNotBlank() || filter.hasActiveChip
                Column(modifier = Modifier.padding(vertical = 32.dp)) {
                    Text(
                        stringResource(if (isNarrowed) R.string.no_matches else R.string.no_documents),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isNarrowed) ResetFiltersButton(onResetFilters)
                }
            }
        }
    }

    val close = { openFilter = null }
    when (openFilter) {
        OpenFilter.DATE -> DateFilterDialog(
            currentFilter = filter.dateFilter,
            onApply = {
                onDateFilterChange(it)
                close()
            },
            onDismiss = close
        )
        OpenFilter.KIND -> DetailFilterDialog(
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
        OpenFilter.SENDER -> DetailFilterDialog(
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

private enum class OpenFilter { DATE, KIND, SENDER }

@Composable
private fun ResetFiltersButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.filters_reset)) }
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
            Column(
                modifier = Modifier.heightIn(max = 560.dp),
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
private fun DocumentDateFilter.displayLabel(): String {
    val dates = dateFormats()
    val period = if (from.dayOfMonth == 1 && untilExclusive == from.plusMonths(1)) {
        dates.format(YearMonth.from(from))
    } else {
        stringResource(
            R.string.date_range,
            dates.format(from),
            dates.format(untilExclusive.minusDays(1))
        )
    }
    return stringResource(R.string.filter_label, stringResource(field.label), period)
}

@Composable
private fun DocumentCard(
    document: ArchiveDocument,
    /** Where the search found the document, if only its text shows why. */
    passage: Passage?,
    onOpenDocument: (ArchiveDocument) -> Unit,
    onBeginRename: (ArchiveDocument) -> Unit,
    onBeginEditDetails: (ArchiveDocument) -> Unit,
    onRequestDelete: (ArchiveDocument) -> Unit
) {
    val dates = dateFormats()
    var menuExpanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenDocument(document) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 14.dp)
            )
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
                        document.documentDate?.let {
                            stringResource(R.string.document_date_line, dates.format(it))
                        } ?: document.lastModified.takeIf { it > 0L }?.let {
                            stringResource(R.string.file_date_line, dates.format(it))
                        }
                    )
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (passage != null) PassageText(passage)
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.document_options, document.name))
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.open)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                        onClick = {
                            menuExpanded = false
                            onOpenDocument(document)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.rename)) },
                        leadingIcon = { Icon(Icons.Default.Edit, null) },
                        onClick = {
                            menuExpanded = false
                            onBeginRename(document)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.edit_details)) },
                        leadingIcon = { Icon(Icons.Default.CalendarMonth, null) },
                        onClick = {
                            menuExpanded = false
                            onBeginEditDetails(document)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete)) },
                        leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = {
                            menuExpanded = false
                            onRequestDelete(document)
                        }
                    )
                }
            }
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
    newFolderName: String,
    onNewFolderNameChange: (String) -> Unit,
    onCreateFolder: () -> Unit,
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newFolderName,
                onValueChange = onNewFolderNameChange,
                label = { Text(stringResource(R.string.new_folder)) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCreateFolder, enabled = newFolderName.isNotBlank()) {
                Icon(Icons.Default.Add, stringResource(R.string.create_folder))
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.folders, key = { it.name }) { folder ->
                val count = state.documents.count { it.folderName == folder.name }
                val accent = folderAccentColor(folder.color)
                Card(
                    modifier = Modifier.clickable { onSelectFolder(folder) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (folder == state.selectedFolder) {
                            accent.copy(alpha = 0.28f)
                        } else accent.copy(alpha = 0.14f)
                    )
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Folder, null, tint = accent)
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
                FolderColor.entries.chunked(4).forEach { colors ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        colors.forEach { color ->
                            val accent = folderAccentColor(color)
                            val label = stringResource(color.label)
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(accent)
                                    .then(
                                        if (selectedColor == color) {
                                            Modifier.border(
                                                3.dp,
                                                MaterialTheme.colorScheme.onSurface,
                                                CircleShape
                                            )
                                        } else Modifier
                                    )
                                    .semantics { contentDescription = label }
                                    .clickable { selectedColor = color }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(selectedColor) }) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun folderAccentColor(folderColor: FolderColor): Color {
    val dark = isSystemInDarkTheme()
    return when (folderColor) {
        FolderColor.BLUE -> if (dark) Color(0xFF90CAF9) else Color(0xFF1565C0)
        FolderColor.TEAL -> if (dark) Color(0xFF80CBC4) else Color(0xFF00796B)
        FolderColor.GREEN -> if (dark) Color(0xFFA5D6A7) else Color(0xFF2E7D32)
        FolderColor.YELLOW -> if (dark) Color(0xFFFFE082) else Color(0xFFF9A825)
        FolderColor.ORANGE -> if (dark) Color(0xFFFFCC80) else Color(0xFFEF6C00)
        FolderColor.RED -> if (dark) Color(0xFFEF9A9A) else Color(0xFFC62828)
        FolderColor.PURPLE -> if (dark) Color(0xFFCE93D8) else Color(0xFF7B1FA2)
        FolderColor.PINK -> if (dark) Color(0xFFF48FB1) else Color(0xFFC2185B)
    }
}

/** Call it inside a `key` for the scan or document it shows. */
@Composable
private fun DocumentNameDialog(
    state: ArchiveUiState,
    busy: Boolean,
    onSavePendingScan: (name: String, details: DocumentDetails, suggestionSeen: Boolean) -> Unit,
    onCancelPendingScan: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onCancelRename: () -> Unit
) {
    val dates = dateFormats()
    val isNamingScan = state.scanToName != null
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
    var datePickerOpen by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = {
            if (!busy) {
                if (isNamingScan) onCancelPendingScan() else onCancelRename()
            }
        },
        title = { Text(stringResource(if (isNamingScan) R.string.name_scan_title else R.string.rename_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // With the keyboard open, not everything fits. An error stays in view below.
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isNamingScan) {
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
            TextButton(
                onClick = { if (isNamingScan) onCancelPendingScan() else onCancelRename() },
                enabled = !busy
            ) { Text(stringResource(R.string.cancel)) }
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
        ExposedDropdownMenu(expanded = isOpen, onDismissRequest = { open = false }) {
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
        DatePicker(state = pickerState, dateFormatter = pickerFormatter)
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
