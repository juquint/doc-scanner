package com.quint.docscanner

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.quint.docscanner.data.ArchiveFolder

/** Shows the folder a scan goes to, null if there is none yet, and offers the others and a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanFolderField(
    folder: ArchiveFolder?,
    folders: List<ArchiveFolder>,
    onChoose: (ArchiveFolder) -> Unit,
    onNewFolder: () -> Unit,
    enabled: Boolean
) {
    var open by remember { mutableStateOf(false) }
    val isOpen = open && enabled

    ExposedDropdownMenuBox(expanded = isOpen, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = folder?.name.orEmpty(),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.folder)) },
            leadingIcon = folder?.let { { FolderIcon(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isOpen) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = isOpen, onDismissRequest = { open = false }) {
            // First, so that it is in view however many folders there are.
            DropdownMenuItem(
                text = { Text(stringResource(R.string.new_folder)) },
                leadingIcon = { Icon(Icons.Default.Add, null) },
                onClick = {
                    open = false
                    onNewFolder()
                },
                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
            )
            if (folders.isNotEmpty()) HorizontalDivider()
            folders.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(entry.name) },
                    leadingIcon = { FolderIcon(entry) },
                    onClick = {
                        open = false
                        onChoose(entry)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                )
            }
        }
    }
}

@Composable
private fun FolderIcon(folder: ArchiveFolder) =
    Icon(Icons.Default.Folder, contentDescription = null, tint = folderAccentColor(folder.color))
