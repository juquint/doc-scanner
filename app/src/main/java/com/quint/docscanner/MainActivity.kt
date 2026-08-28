package com.quint.docscanner

import android.net.Uri
import android.os.Bundle
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.quint.docscanner.ui.theme.DocScannerTheme
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_PDF
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class
MainActivity : ComponentActivity() {
    private var status by mutableStateOf("Ready to scan")
    private var isLoading by mutableStateOf(false)
    private var pendingPdfUri: Uri? = null

    private val savePdfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { destinationUri ->
        val sourceUri = pendingPdfUri
        if (destinationUri == null || sourceUri == null) {
            status = "Save cancelled"
            pendingPdfUri = null
            return@registerForActivityResult
        }

        isLoading = true
        status = "Saving document…"
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(sourceUri).use { input ->
                        contentResolver.openOutputStream(destinationUri).use { output ->
                            requireNotNull(input) { "Could not open scanned PDF" }
                            requireNotNull(output) { "Could not open destination" }
                            input.copyTo(output)
                        }
                    }
                }
                status = "Document saved"
            } catch (error: Exception) {
                status = "Saving failed: ${error.message ?: "unknown error"}"
            } finally {
                isLoading = false
                pendingPdfUri = null
            }
        }
    }

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        isLoading = false
        if (activityResult.resultCode != RESULT_OK) {
            status = "Scan cancelled"
            return@registerForActivityResult
        }

        val result = GmsDocumentScanningResult.fromActivityResultIntent(activityResult.data)
        val pdfUri = result?.pdf?.uri
        if (pdfUri == null) {
            status = "The scanner did not return a PDF"
            return@registerForActivityResult
        }

        pendingPdfUri = pdfUri
        status = "Choose where to save the PDF"
        savePdfLauncher.launch("${LocalDate.now()}_document.pdf")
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
        enableEdgeToEdge()
        setContent {
            DocScannerTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.padding(bottom = 16.dp))
                        }
                        Button(onClick = ::startScan, enabled = !isLoading) {
                            Text("Scan document")
                        }
                        Text(text = status, modifier = Modifier.padding(top = 16.dp))
                    }
                }
            }
        }
    }

    private fun startScan() {
        isLoading = true
        status = "Opening scanner…"
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                isLoading = false
                status = "Could not open scanner: ${error.message ?: "unknown error"}"
            }
    }
}
