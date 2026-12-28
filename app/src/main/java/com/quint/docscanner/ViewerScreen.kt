package com.quint.docscanner

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quint.docscanner.viewer.PdfContent

/** Shows [openDocument], of which [content] is there so far. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    openDocument: OpenDocument,
    content: PdfContent,
    /** Whether the document can be changed. Until the archive has loaded, its details are not known. */
    canChange: Boolean,
    /** Whether the archive does not have the document any more. */
    isGone: Boolean,
    actions: DocumentActions,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val document = openDocument.document
    BackHandler(onBack = onClose)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        document.name.removeSuffix(".pdf"),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { actions.onShare(document) }) {
                        Icon(Icons.Default.Share, stringResource(R.string.share))
                    }
                    DocumentMenu(document, actions, offersShare = false, canChange = canChange)
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
            when (content) {
                PdfContent.Loading -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.pdf_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // The key keeps the place in one document from being restored for another.
                is PdfContent.Shown -> key(openDocument.id) {
                    content.pdf.Pages(
                        openDocument.firstPage,
                        // Darker than the other screens, so that white pages stand out.
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    )
                }
                is PdfContent.NotLoaded ->
                    if (isGone) Hint(R.string.pdf_gone, R.string.pdf_gone_text, R.string.back_to_documents, onClose)
                    else Hint(R.string.pdf_not_loaded, R.string.pdf_not_loaded_text, R.string.retry, onRetry)
                PdfContent.Unreadable -> Hint(
                    R.string.pdf_unreadable, R.string.pdf_unreadable_text, R.string.open_elsewhere
                ) { actions.onOpenElsewhere(document) }
            }
        }
    }
}

@Composable
private fun Hint(@StringRes title: Int, @StringRes text: Int, @StringRes button: Int, onClick: () -> Unit) {
    Column(
        modifier = Modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            stringResource(text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Button(onClick = onClick) { Text(stringResource(button)) }
    }
}
