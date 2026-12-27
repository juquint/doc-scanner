package com.quint.docscanner

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.ui.theme.FolderSymbol
import com.quint.docscanner.ui.theme.folderAccentColor

/** Where the row of folders is scrolled to, and where the selected chip is in it. */
class FolderRowState(val scroll: ScrollState) {
    var selectedChip by mutableStateOf<ChipPlace?>(null)
}

/** The chip for the folder called [folderName], or for all folders, from [start] to [end] in the whole row. */
data class ChipPlace(val folderName: String?, val start: Int, val end: Int)

/**
 * Scrolls the selected folder into view when the list opens, when another one is selected, and when the
 * folders around it change. In between, the row stays where the user scrolls it. So call this outside the
 * list, which forgets the row while that is out of view.
 */
@Composable
fun rememberFolderRowState(): FolderRowState {
    val scroll = rememberScrollState()
    val state = remember(scroll) { FolderRowState(scroll) }
    val margin = with(LocalDensity.current) { 24.dp.roundToPx() }
    LaunchedEffect(state.selectedChip) {
        val chip = state.selectedChip ?: return@LaunchedEffect
        if (chip.start < scroll.value) {
            scroll.animateScrollTo(chip.start - margin)
        } else if (chip.end > scroll.value + scroll.viewportSize) {
            // The start of a name that is wider than the row matters more than its end.
            scroll.animateScrollTo(minOf(chip.end + margin - scroll.viewportSize, chip.start))
        }
    }
    return state
}

/** Filters the list by a folder, or by none with the first chip. */
@Composable
fun FolderFilterRow(
    folders: List<ArchiveFolder>,
    selected: String?,
    onSelect: (String?) -> Unit,
    state: FolderRowState
) {
    val isRightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun Modifier.notePlace(folderName: String?) = if (folderName != selected) this else onPlaced { chip ->
        val left = chip.positionInParent().x.toInt()
        val row = chip.parentLayoutCoordinates!!.size.width
        val start = if (isRightToLeft) row - left - chip.size.width else left
        state.selectedChip = ChipPlace(folderName, start, start + chip.size.width)
    }
    Row(
        modifier = Modifier.horizontalScroll(state.scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.filter_all)) },
            modifier = Modifier.notePlace(null)
        )
        folders.forEach { folder ->
            val accent = folderAccentColor(folder.color)
            FilterChip(
                selected = selected == folder.name,
                onClick = { onSelect(folder.name) },
                label = { Text(folder.name) },
                leadingIcon = {
                    FolderSymbol(folder.color, size = 18.dp)
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = accent.copy(alpha = 0.10f),
                    selectedContainerColor = accent.copy(alpha = 0.28f),
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    selectedLabelColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier.notePlace(folder.name)
            )
        }
    }
}
