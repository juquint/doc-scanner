package com.quint.docscanner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.FolderAttempt
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderUnconfirmedException
import com.quint.docscanner.ui.theme.folderAccentColor
import com.quint.docscanner.ui.theme.folderEdgeColor

/** What the user has entered for a new folder, and how creating it is going. */
data class NewFolder(
    val name: String = "",
    val color: FolderColor = FolderColor.BLUE,
    val isCreating: Boolean = false,
    /** Why the last attempt failed. */
    val error: UiText? = null,
    /** The last attempt, if it may have created the folder although it failed. */
    val unconfirmedAttempt: FolderAttempt? = null
) {
    fun withFailure(failure: Exception) = copy(
        isCreating = false,
        error = (failure as? ArchiveException)?.text ?: failureText(R.string.failed_create_folder, failure),
        // An attempt that did not get as far as creating the folder says nothing about the one before.
        unconfirmedAttempt = (failure as? FolderUnconfirmedException)?.attempt ?: unconfirmedAttempt
    )
}

/** [onBegin] opens the dialog for a new folder from anywhere on the screen. */
class NewFolderActions(
    val onBegin: () -> Unit,
    val onChange: (name: String, color: FolderColor) -> Unit,
    val onCreate: () -> Unit,
    val onCancel: () -> Unit
)

@Composable
fun NewFolderDialog(newFolder: NewFolder, actions: NewFolderActions) {
    val enabled = !newFolder.isCreating
    AlertDialog(
        onDismissRequest = actions.onCancel,
        title = { Text(stringResource(R.string.new_folder)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // With the keyboard open, not everything fits. An error stays in view below.
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = newFolder.name,
                        onValueChange = { actions.onChange(it, newFolder.color) },
                        label = { Text(stringResource(R.string.folder_name)) },
                        singleLine = true,
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(stringResource(R.string.folder_color), style = MaterialTheme.typography.labelLarge)
                    FolderColorChoice(
                        selected = newFolder.color,
                        onSelect = { actions.onChange(newFolder.name, it) },
                        enabled = enabled
                    )
                }
                newFolder.error?.let { Text(it.resolve(), color = MaterialTheme.colorScheme.error) }
                if (newFolder.isCreating) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = actions.onCreate, enabled = enabled && newFolder.name.isNotBlank()) {
                Text(stringResource(R.string.create))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onCancel, enabled = enabled) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun FolderColorChoice(selected: FolderColor, onSelect: (FolderColor) -> Unit, enabled: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FolderColor.entries.chunked(4).forEach { colors ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                colors.forEach { color ->
                    val label = stringResource(color.label)
                    // The gap between ring and colour makes the ring stand out from every colour.
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .semantics { contentDescription = label }
                            .selectable(selected == color, enabled, Role.RadioButton) { onSelect(color) }
                            .then(
                                if (selected == color) {
                                    Modifier
                                        .border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                        .padding(7.dp)
                                } else Modifier
                            )
                            .background(folderAccentColor(color), CircleShape)
                            .border(1.dp, folderEdgeColor(color), CircleShape)
                    )
                }
            }
        }
    }
}
