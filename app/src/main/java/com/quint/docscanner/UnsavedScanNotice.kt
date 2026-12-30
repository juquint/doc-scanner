package com.quint.docscanner

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Says that a scan or an import waits for the archive, or that it is gone. Shows nothing if neither is the case. */
@Composable
fun UnsavedScanNotice(state: ArchiveUiState, onDismissLostScan: () -> Unit) {
    state.lostScan?.let { lost ->
        Notice(if (lost.importedName != null) R.string.unsaved_import_gone else R.string.unsaved_scan_gone, onDismissLostScan)
    }
    if (state.isWaitingForArchive) {
        val isScan = state.pendingScanUri != null && state.importedName == null
        Notice(
            when {
                isScan -> R.string.unsaved_scan_waiting
                state.rootUri == null -> R.string.unsaved_import_before_setup
                else -> R.string.unsaved_import_waiting
            }
        )
    }
}

@Composable
private fun Notice(@StringRes text: Int, onDismiss: (() -> Unit)? = null) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Row {
            Text(
                stringResource(text),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(16.dp)
            )
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.dismiss)) }
            }
        }
    }
}
