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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.viewer.PdfContent

/** What the user can do with a document, in the list and in the viewer. */
class DocumentActions(
    /** Opens it in the viewer, at the page with this number. */
    val onOpen: (document: ArchiveDocument, firstPage: Int) -> Unit,
    val onShare: (ArchiveDocument) -> Unit,
    val onOpenElsewhere: (ArchiveDocument) -> Unit,
    val onBeginRename: (ArchiveDocument) -> Unit,
    val onBeginEditDetails: (ArchiveDocument) -> Unit,
    val onRequestDelete: (ArchiveDocument) -> Unit
)

/** Shows [document], of which [content] is there so far. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    document: OpenDocument,
    content: PdfContent,
    /** Whether the document can be changed. Until the archive has loaded, its details are not known. */
    canChange: Boolean,
    actions: DocumentActions,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        document.document.name.removeSuffix(".pdf"),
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
                    IconButton(onClick = { actions.onShare(document.document) }) {
                        Icon(Icons.Default.Share, stringResource(R.string.share))
                    }
                    DocumentMenu(document.document, actions, offersShare = false, canChange = canChange)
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
                is PdfContent.Shown -> content.pdf.Pages(
                    document.firstPage,
                    // Darker than the other screens, so that white pages stand out.
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest)
                )
                PdfContent.NotLoaded -> Hint(
                    R.string.pdf_not_loaded, R.string.pdf_not_loaded_text, R.string.retry, onRetry
                )
                PdfContent.Unreadable -> Hint(
                    R.string.pdf_unreadable, R.string.pdf_unreadable_text, R.string.open_elsewhere
                ) { actions.onOpenElsewhere(document.document) }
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

/** The button with the three dots and what it opens. */
@Composable
fun DocumentMenu(
    document: ArchiveDocument,
    actions: DocumentActions,
    offersShare: Boolean = true,
    canChange: Boolean = true
) {
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun Item(@StringRes text: Int, icon: ImageVector, enabled: Boolean, onClick: (ArchiveDocument) -> Unit) {
        DropdownMenuItem(
            text = { Text(stringResource(text)) },
            leadingIcon = { Icon(icon, null) },
            enabled = enabled,
            onClick = {
                expanded = false
                onClick(document)
            }
        )
    }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.document_options, document.name))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (offersShare) Item(R.string.share, Icons.Default.Share, true, actions.onShare)
            Item(R.string.rename, Icons.Default.Edit, canChange, actions.onBeginRename)
            Item(R.string.edit_details, Icons.Default.CalendarMonth, canChange, actions.onBeginEditDetails)
            Item(R.string.open_elsewhere, Icons.AutoMirrored.Filled.OpenInNew, true, actions.onOpenElsewhere)
            Item(R.string.delete, Icons.Default.Delete, canChange, actions.onRequestDelete)
        }
    }
}
