package com.quint.docscanner

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFolderUpload
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Scanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_PDF
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.ui.theme.DocScannerTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    private lateinit var archiveViewModel: ArchiveViewModel
    private var isScannerOpening by mutableStateOf(false)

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
                "Could not retain access to that folder: ${error.message ?: "permission denied"}"
            )
        }
    }

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        isScannerOpening = false
        if (activityResult.resultCode != RESULT_OK) {
            archiveViewModel.showMessage("Scan cancelled")
            return@registerForActivityResult
        }

        val result = GmsDocumentScanningResult.fromActivityResultIntent(activityResult.data)
        val pdfUri = result?.pdf?.uri
        if (pdfUri == null) {
            archiveViewModel.showMessage("The scanner did not return a PDF")
            return@registerForActivityResult
        }
        archiveViewModel.prepareScannedPdf(pdfUri)
    }

    private val scanner by lazy {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            .setResultFormats(RESULT_FORMAT_PDF)
            .setScannerMode(SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        archiveViewModel = ViewModelProvider(
            this,
            ArchiveViewModel.Factory(ArchiveRepository(applicationContext))
        )[ArchiveViewModel::class.java]
        enableEdgeToEdge()

        setContent {
            DocScannerTheme {
                ArchiveScreen(
                    state = archiveViewModel.uiState,
                    isScannerOpening = isScannerOpening,
                    onChooseRoot = { archiveRootLauncher.launch(archiveViewModel.uiState.rootUri) },
                    onCreateFolder = archiveViewModel::createFolder,
                    onSelectFolder = archiveViewModel::selectFolder,
                    onScan = ::startScan,
                    onOpenDocument = ::openDocument,
                    onBeginRename = archiveViewModel::beginRename,
                    onRequestDelete = archiveViewModel::requestDelete,
                    onSavePendingScan = archiveViewModel::savePendingScan,
                    onCancelPendingScan = archiveViewModel::cancelPendingScan,
                    onRenameDocument = archiveViewModel::renameDocument,
                    onCancelRename = archiveViewModel::cancelRename,
                    onConfirmDelete = archiveViewModel::confirmDelete,
                    onCancelDelete = archiveViewModel::cancelDelete
                )
            }
        }
    }

    private fun startScan() {
        if (archiveViewModel.uiState.selectedFolder == null) {
            archiveViewModel.showMessage("Create or select a folder before scanning")
            return
        }
        isScannerOpening = true
        archiveViewModel.showMessage("Opening scanner…")
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                isScannerOpening = false
                archiveViewModel.showMessage(
                    "Could not open scanner: ${error.message ?: "unknown error"}"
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
            archiveViewModel.showMessage("No PDF viewer is installed")
        }
    }
}

private enum class ArchiveDestination { LIBRARY, FOLDERS }

internal enum class DocumentSortOrder(val label: String) {
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first"),
    NAME_ASCENDING("Name A–Z"),
    NAME_DESCENDING("Name Z–A")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    state: ArchiveUiState,
    isScannerOpening: Boolean,
    onChooseRoot: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onSelectFolder: (ArchiveFolder) -> Unit,
    onScan: () -> Unit,
    onOpenDocument: (ArchiveDocument) -> Unit,
    onBeginRename: (ArchiveDocument) -> Unit,
    onRequestDelete: (ArchiveDocument) -> Unit,
    onSavePendingScan: (String) -> Unit,
    onCancelPendingScan: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onCancelRename: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var destination by rememberSaveable { mutableStateOf(ArchiveDestination.LIBRARY) }
    var query by rememberSaveable { mutableStateOf("") }
    var folderFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var sortOrder by rememberSaveable { mutableStateOf(DocumentSortOrder.NEWEST_FIRST) }
    var newFolderName by rememberSaveable { mutableStateOf("") }
    val busy = state.isLoading || isScannerOpening
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.takeUnless { state.pendingScanUri != null || state.documentBeingRenamed != null }
            ?.let { snackbarHostState.showSnackbar(it) }
    }

    if (state.rootUri == null) {
        ArchiveSetupScreen(
            busy = busy,
            errorMessage = state.message,
            onChooseRoot = onChooseRoot,
            modifier = modifier
        )
    } else {
        Scaffold(
            modifier = modifier,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("My documents", fontWeight = FontWeight.SemiBold)
                            Text(
                                state.rootName ?: "Archive",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onChooseRoot, enabled = !busy) {
                            Icon(Icons.Default.DriveFolderUpload, "Change archive location")
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = destination == ArchiveDestination.LIBRARY,
                        onClick = { destination = ArchiveDestination.LIBRARY },
                        icon = { Icon(Icons.Default.Description, null) },
                        label = { Text("Library") }
                    )
                    NavigationBarItem(
                        selected = destination == ArchiveDestination.FOLDERS,
                        onClick = { destination = ArchiveDestination.FOLDERS },
                        icon = { Icon(Icons.Default.Folder, null) },
                        label = { Text("Folders") }
                    )
                }
            },
            floatingActionButton = {
                if (destination == ArchiveDestination.LIBRARY && state.selectedFolder != null) {
                    ExtendedFloatingActionButton(
                        onClick = onScan,
                        expanded = !busy,
                        icon = { Icon(Icons.Default.Scanner, null) },
                        text = { Text("Scan") }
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
                    ArchiveDestination.LIBRARY -> LibraryContent(
                        state = state,
                        query = query,
                        onQueryChange = { query = it },
                        folderFilter = folderFilter,
                        onFolderFilterChange = { folderFilter = it },
                        sortOrder = sortOrder,
                        onSortOrderChange = { sortOrder = it },
                        onOpenDocument = onOpenDocument,
                        onBeginRename = onBeginRename,
                        onRequestDelete = onRequestDelete
                    )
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
                            folderFilter = folder.name
                            destination = ArchiveDestination.LIBRARY
                        }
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

    DocumentNameDialog(
        state = state,
        busy = busy,
        onSavePendingScan = onSavePendingScan,
        onCancelPendingScan = onCancelPendingScan,
        onRenameDocument = onRenameDocument,
        onCancelRename = onCancelRename
    )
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
            "Reconnect your archive",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 20.dp)
        )
        Text(
            "Android no longer allows this app to read the selected directory. Select the same directory again. Your folders and PDFs have not been deleted.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
        )
        Button(onClick = onChooseRoot) {
            Text("Reconnect archive")
        }
    }
}

@Composable
private fun ArchiveSetupScreen(
    busy: Boolean,
    errorMessage: String?,
    onChooseRoot: () -> Unit,
    modifier: Modifier
) {
    Column(
        modifier = modifier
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
            "Create your document library",
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(top = 20.dp)
        )
        Text(
            "Choose a directory that will contain all archive folders and PDFs.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
        )
        Button(onClick = onChooseRoot, enabled = !busy) {
            Text("Choose archive directory")
        }
        errorMessage?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 16.dp)
            )
        }
        if (busy) CircularProgressIndicator(modifier = Modifier.padding(top = 24.dp))
    }
}

@Composable
private fun LibraryContent(
    state: ArchiveUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    folderFilter: String?,
    onFolderFilterChange: (String?) -> Unit,
    sortOrder: DocumentSortOrder,
    onSortOrderChange: (DocumentSortOrder) -> Unit,
    onOpenDocument: (ArchiveDocument) -> Unit,
    onBeginRename: (ArchiveDocument) -> Unit,
    onRequestDelete: (ArchiveDocument) -> Unit
) {
    val normalizedQuery = query.trim()
    val visibleDocuments = sortDocuments(
        documents = state.documents.filter { document ->
            (folderFilter == null || document.folderName == folderFilter) &&
                (normalizedQuery.isEmpty() ||
                    document.name.contains(normalizedQuery, ignoreCase = true) ||
                    document.folderName?.contains(normalizedQuery, ignoreCase = true) == true)
        },
        order = sortOrder
    )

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
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search titles and folders") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.extraLarge
            )
        }
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = folderFilter == null,
                    onClick = { onFolderFilterChange(null) },
                    label = { Text("All") }
                )
                state.folders.forEach { folder ->
                    FilterChip(
                        selected = folderFilter == folder.name,
                        onClick = { onFolderFilterChange(folder.name) },
                        label = { Text(folder.name) }
                    )
                }
            }
        }
        item {
            var sortMenuExpanded by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    folderFilter ?: "Documents",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 4.dp)
                )
                Box {
                    TextButton(onClick = { sortMenuExpanded = true }) {
                        Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null)
                        Text(sortOrder.label, modifier = Modifier.padding(start = 6.dp))
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false }
                    ) {
                        DocumentSortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        order.label,
                                        fontWeight = if (order == sortOrder) {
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
        if (visibleDocuments.isEmpty()) {
            item {
                Text(
                    if (query.isBlank()) "No documents here yet." else "No documents match your search.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 32.dp)
                )
            }
        } else {
            items(visibleDocuments, key = { it.uri.toString() }) { document ->
                DocumentCard(document, onOpenDocument, onBeginRename, onRequestDelete)
            }
        }
    }
}

internal fun sortDocuments(
    documents: List<ArchiveDocument>,
    order: DocumentSortOrder
): List<ArchiveDocument> = when (order) {
    DocumentSortOrder.NEWEST_FIRST -> documents.sortedByDescending(ArchiveDocument::lastModified)
    DocumentSortOrder.OLDEST_FIRST -> documents.sortedBy(ArchiveDocument::lastModified)
    DocumentSortOrder.NAME_ASCENDING -> documents.sortedBy { it.name.lowercase() }
    DocumentSortOrder.NAME_DESCENDING -> documents.sortedByDescending { it.name.lowercase() }
}

@Composable
private fun DocumentCard(
    document: ArchiveDocument,
    onOpenDocument: (ArchiveDocument) -> Unit,
    onBeginRename: (ArchiveDocument) -> Unit,
    onRequestDelete: (ArchiveDocument) -> Unit
) {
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
                Text(
                    listOfNotNull(document.folderName, formatDocumentDate(document.lastModified))
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, "More options for ${document.name}")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Open") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                        onClick = {
                            menuExpanded = false
                            onOpenDocument(document)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.Edit, null) },
                        onClick = {
                            menuExpanded = false
                            onBeginRename(document)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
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
private fun DeleteDocumentDialog(
    document: ArchiveDocument?,
    busy: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    if (document == null) return

    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text("Delete document?") },
        text = {
            Text("Delete '${document.name}' permanently? This cannot be undone.")
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !busy) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy) {
                Text("Cancel")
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
    onSelectFolder: (ArchiveFolder) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        Text(
            "Folders",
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
                label = { Text("New folder") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCreateFolder, enabled = newFolderName.isNotBlank()) {
                Icon(Icons.Default.Add, "Create folder")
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
                Card(
                    modifier = Modifier.clickable { onSelectFolder(folder) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (folder == state.selectedFolder) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            folder.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 14.dp)
                        )
                        Text(
                            "$count ${if (count == 1) "document" else "documents"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentNameDialog(
    state: ArchiveUiState,
    busy: Boolean,
    onSavePendingScan: (String) -> Unit,
    onCancelPendingScan: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onCancelRename: () -> Unit
) {
    val isNamingScan = state.pendingScanUri != null
    val isRenaming = state.documentBeingRenamed != null
    if (!isNamingScan && !isRenaming) return

    var documentName by rememberSaveable(
        state.pendingScanUri,
        state.documentBeingRenamed?.uri
    ) { mutableStateOf(state.suggestedDocumentName.orEmpty()) }

    AlertDialog(
        onDismissRequest = {
            if (!busy) {
                if (isNamingScan) onCancelPendingScan() else onCancelRename()
            }
        },
        title = { Text(if (isNamingScan) "Name scanned document" else "Rename document") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = documentName,
                    onValueChange = { documentName = it },
                    label = { Text("PDF name") },
                    singleLine = true,
                    enabled = !busy,
                    supportingText = { Text(".pdf is added automatically if omitted") }
                )
                state.message?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isNamingScan) onSavePendingScan(documentName)
                    else onRenameDocument(documentName)
                },
                enabled = documentName.isNotBlank() && !busy
            ) { Text(if (isNamingScan) "Save" else "Rename") }
        },
        dismissButton = {
            TextButton(
                onClick = { if (isNamingScan) onCancelPendingScan() else onCancelRename() },
                enabled = !busy
            ) { Text("Cancel") }
        }
    )
}

private fun formatDocumentDate(timestamp: Long): String? {
    if (timestamp <= 0L) return null
    return DOCUMENT_DATE_FORMAT.format(
        Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
    )
}

private val DOCUMENT_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy")
