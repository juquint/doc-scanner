package com.quint.docscanner

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quint.docscanner.data.ArchiveDocument

/** What did not work when several documents were moved or deleted, until the user has taken note of it. */
data class IncompleteChange(
    @param:StringRes val title: Int,
    /** What was done, or null if nothing. */
    val done: UiText?,
    /** The name and folder of each document that failed, with the reason. */
    val failures: List<UiText>,
    /** How many documents were not tried any more, because the archive could not be reached. */
    val untried: Int
)

/** What the user can do with the selected documents. */
class SelectionActions(
    val onSelectAll: () -> Unit,
    val onEnd: () -> Unit,
    val onShare: () -> Unit,
    val onBeginMove: () -> Unit,
    val onRequestDelete: () -> Unit,
    val onConfirmDelete: () -> Unit,
    val onCancelDelete: () -> Unit,
    val onIncompleteChangeSeen: () -> Unit
)

/** Replaces the bar at the top while documents are being selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(state: ArchiveUiState, actions: SelectionActions) {
    val notListed = state.selectedButNotShown

    @Composable
    fun Action(@StringRes text: Int, icon: ImageVector, enabled: Boolean = state.selectedDocuments.isNotEmpty(), onClick: () -> Unit) {
        IconButton(onClick = onClick, enabled = enabled) { Icon(icon, stringResource(text)) }
    }

    TopAppBar(
        title = {
            Column {
                Text(
                    stringResource(R.string.selected_count, state.selectedCount.toString()),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1
                )
                if (notListed > 0) {
                    Text(
                        stringResource(R.string.selected_not_listed, notListed.toString()),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        navigationIcon = { Action(R.string.end_selection, Icons.Default.Close, enabled = true, actions.onEnd) },
        actions = {
            Action(R.string.select_all, Icons.Default.SelectAll, enabled = true, actions.onSelectAll)
            Action(R.string.share, Icons.Default.Share, onClick = actions.onShare)
            Action(R.string.move, Icons.AutoMirrored.Filled.DriveFileMove, onClick = actions.onBeginMove)
            Action(R.string.delete, Icons.Default.Delete, onClick = actions.onRequestDelete)
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    )
}

/** Names every document, because some may not be in the list right now. */
@Composable
fun DeleteSelectionDialog(documents: List<ArchiveDocument>, busy: Boolean, actions: SelectionActions) {
    val single = documents.singleOrNull()
    AlertDialog(
        onDismissRequest = { if (!busy) actions.onCancelDelete() },
        title = {
            Text(
                if (single != null) stringResource(R.string.delete_title)
                else stringResource(R.string.delete_title_several, documents.size.toString())
            )
        },
        text = {
            if (single != null) Text(stringResource(R.string.delete_text, single.name))
            else Column(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.delete_text_several))
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(documents) { document ->
                        Column {
                            Text(document.name, color = MaterialTheme.colorScheme.onSurface)
                            // Documents in different folders can have the same name.
                            Text(document.folderName.orEmpty(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = actions.onConfirmDelete, enabled = !busy) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onCancelDelete, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun IncompleteChangeDialog(change: IncompleteChange, onSeen: () -> Unit) {
    AlertDialog(
        onDismissRequest = onSeen,
        title = { Text(stringResource(change.title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                change.done?.let { item { Text(it.resolve()) } }
                if (change.untried > 0) {
                    item { Text(stringResource(R.string.change_stopped, change.untried.toString())) }
                }
                items(change.failures) { Text(it.resolve(), color = MaterialTheme.colorScheme.onSurface) }
            }
        },
        confirmButton = { Button(onClick = onSeen) { Text(stringResource(R.string.ok)) } }
    )
}
