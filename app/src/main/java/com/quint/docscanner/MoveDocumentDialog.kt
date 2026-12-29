package com.quint.docscanner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder

/** The documents that the user wants to move, and the folder they have chosen for them, or null if none yet. */
data class DocumentMove(
    val documents: List<ArchiveDocument>,
    /** Whether they are the selected ones. Otherwise it is a single document. */
    val isSelection: Boolean,
    val target: ArchiveFolder? = null
) {
    init {
        require(isSelection || documents.size == 1) { "Without a selection, a single document is moved" }
    }

    /** Those that are not in [target] yet. */
    val documentsToMove: List<ArchiveDocument> get() = documents.filterNot { it.folderName == target?.name }
}

class MoveActions(
    val onChooseFolder: (ArchiveFolder) -> Unit,
    val onMove: () -> Unit,
    val onCancel: () -> Unit
)

@Composable
fun MoveDocumentDialog(state: ArchiveUiState, busy: Boolean, actions: MoveActions, onNewFolder: () -> Unit) {
    val move = state.move ?: return
    val single = move.documents.singleOrNull()
    val target = move.target
    AlertDialog(
        onDismissRequest = { if (!busy) actions.onCancel() },
        title = { Text(stringResource(if (single != null) R.string.move_title else R.string.move_title_several)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // On a small screen, not everything fits. An error stays in view below.
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        if (single != null) stringResource(R.string.move_text, single.name, single.folderName.orEmpty())
                        else stringResource(R.string.move_text_several, move.documents.size.toString())
                    )
                    FolderField(
                        folder = target,
                        // Without the one that all of them are in already.
                        folders = state.folders.filterNot { folder ->
                            move.documents.all { it.folderName == folder.name }
                        },
                        onChoose = actions.onChooseFolder,
                        onNewFolder = onNewFolder,
                        enabled = !busy
                    )
                }
                state.message?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = actions.onMove, enabled = target != null && !busy) {
                Text(stringResource(R.string.move))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onCancel, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        }
    )
}
