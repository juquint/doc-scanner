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

/** A document that the user wants to move, and the folder they have chosen for it, or null if none yet. */
data class DocumentMove(val document: ArchiveDocument, val target: ArchiveFolder? = null)

class MoveActions(
    val onChooseFolder: (ArchiveFolder) -> Unit,
    val onMove: () -> Unit,
    val onCancel: () -> Unit
)

@Composable
fun MoveDocumentDialog(state: ArchiveUiState, busy: Boolean, actions: MoveActions, onNewFolder: () -> Unit) {
    val (document, target) = state.move ?: return
    AlertDialog(
        onDismissRequest = { if (!busy) actions.onCancel() },
        title = { Text(stringResource(R.string.move_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // On a small screen, not everything fits. An error stays in view below.
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(stringResource(R.string.move_text, document.name, document.folderName.orEmpty()))
                    FolderField(
                        folder = target,
                        folders = state.folders.filterNot { it.name == document.folderName },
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
