package com.quint.docscanner

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    ArchiveScreen(
                        state = archiveViewModel.uiState,
                        isScannerOpening = isScannerOpening,
                        onChooseRoot = { archiveRootLauncher.launch(archiveViewModel.uiState.rootUri) },
                        onCreateFolder = archiveViewModel::createFolder,
                        onSelectFolder = archiveViewModel::selectFolder,
                        onScan = ::startScan,
                        onOpenDocument = ::openDocument,
                        onBeginRename = archiveViewModel::beginRename,
                        onSavePendingScan = archiveViewModel::savePendingScan,
                        onCancelPendingScan = archiveViewModel::cancelPendingScan,
                        onRenameDocument = archiveViewModel::renameDocument,
                        onCancelRename = archiveViewModel::cancelRename,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

    private fun startScan() {
        if (archiveViewModel.uiState.selectedFolder == null) {
            archiveViewModel.showMessage("Select a folder before scanning")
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
    onSavePendingScan: (String) -> Unit,
    onCancelPendingScan: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onCancelRename: () -> Unit,
    modifier: Modifier = Modifier
) {
    var newFolderName by rememberSaveable { mutableStateOf("") }
    val busy = state.isLoading || isScannerOpening

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Document archive", style = MaterialTheme.typography.headlineMedium)

        if (state.rootUri == null) {
            Text("Choose a directory that will contain all archive folders and PDFs.")
            Button(onClick = onChooseRoot, enabled = !busy) {
                Text("Choose archive directory")
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Archive location", style = MaterialTheme.typography.labelMedium)
                    Text(state.rootName ?: "Selected archive")
                }
                TextButton(onClick = onChooseRoot, enabled = !busy) {
                    Text("Change")
                }
            }

            HorizontalDivider()
            Text("Folders", style = MaterialTheme.typography.titleLarge)

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.folders.forEach { folder ->
                    if (folder == state.selectedFolder) {
                        Button(onClick = { onSelectFolder(folder) }, enabled = !busy) {
                            Text(folder.name)
                        }
                    } else {
                        OutlinedButton(onClick = { onSelectFolder(folder) }, enabled = !busy) {
                            Text(folder.name)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("New folder") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        onCreateFolder(newFolderName)
                        newFolderName = ""
                    },
                    enabled = newFolderName.isNotBlank() && !busy
                ) {
                    Text("Add")
                }
            }

            Button(
                onClick = onScan,
                enabled = state.selectedFolder != null && !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Scan into ${state.selectedFolder?.name ?: "selected folder"}")
            }

            HorizontalDivider()
            Text("Documents", style = MaterialTheme.typography.titleLarge)
            if (state.selectedFolder == null) {
                Text("Create or select a folder to begin.")
            } else if (state.documents.isEmpty() && !busy) {
                Text("No PDF documents in this folder yet.")
            } else {
                state.documents.forEach { document ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { onOpenDocument(document) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(document.name, modifier = Modifier.fillMaxWidth())
                        }
                        TextButton(
                            onClick = { onBeginRename(document) },
                            enabled = !busy
                        ) {
                            Text("Rename")
                        }
                    }
                }
            }
        }

        if (busy) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        state.message?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.primary)
        }
    }

    val isNamingScan = state.pendingScanUri != null
    val isRenaming = state.documentBeingRenamed != null
    if (isNamingScan || isRenaming) {
        var documentName by rememberSaveable(
            state.pendingScanUri,
            state.documentBeingRenamed?.uri
        ) {
            mutableStateOf(state.suggestedDocumentName.orEmpty())
        }

        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    if (isNamingScan) onCancelPendingScan() else onCancelRename()
                }
            },
            title = {
                Text(if (isNamingScan) "Name scanned document" else "Rename document")
            },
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
                        if (isNamingScan) {
                            onSavePendingScan(documentName)
                        } else {
                            onRenameDocument(documentName)
                        }
                    },
                    enabled = documentName.isNotBlank() && !busy
                ) {
                    Text(if (isNamingScan) "Save" else "Rename")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (isNamingScan) onCancelPendingScan() else onCancelRename()
                    },
                    enabled = !busy
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
