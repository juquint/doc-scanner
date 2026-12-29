package com.quint.docscanner

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.quint.docscanner.data.ArchiveDocument

/** What the user can do with a document, in the list and in the viewer. */
class DocumentActions(
    /** Selects it in the list to do something with several documents, or deselects it. */
    val onToggleSelected: (ArchiveDocument) -> Unit,
    /** Opens it in the viewer, at the page with this number. */
    val onOpen: (document: ArchiveDocument, firstPage: Int) -> Unit,
    val onShare: (ArchiveDocument) -> Unit,
    val onOpenElsewhere: (ArchiveDocument) -> Unit,
    val onBeginRename: (ArchiveDocument) -> Unit,
    val onBeginMove: (ArchiveDocument) -> Unit,
    val onBeginEditDetails: (ArchiveDocument) -> Unit,
    val onRequestDelete: (ArchiveDocument) -> Unit
)

/** The button with the three dots and what it opens. */
@Composable
fun DocumentMenu(
    document: ArchiveDocument,
    actions: DocumentActions,
    /** Otherwise in the viewer, which has a button of its own for sharing. */
    isInList: Boolean = true,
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
            if (isInList) {
                Item(R.string.select, Icons.Default.CheckCircle, true, actions.onToggleSelected)
                Item(R.string.share, Icons.Default.Share, true, actions.onShare)
            }
            Item(R.string.rename, Icons.Default.Edit, canChange, actions.onBeginRename)
            Item(R.string.move, Icons.AutoMirrored.Filled.DriveFileMove, canChange, actions.onBeginMove)
            Item(R.string.edit_details, Icons.Default.CalendarMonth, canChange, actions.onBeginEditDetails)
            Item(R.string.open_elsewhere, Icons.AutoMirrored.Filled.OpenInNew, true, actions.onOpenElsewhere)
            Item(R.string.delete, Icons.Default.Delete, canChange, actions.onRequestDelete)
        }
    }
}
