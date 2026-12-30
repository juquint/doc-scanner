package com.quint.docscanner

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import java.time.YearMonth

/** The filters that share the button in the search field. The folders have their own row. */
enum class DocumentFilterField(@param:StringRes val label: Int) {
    DATE(R.string.filter_date),
    KIND(R.string.kind),
    SENDER(R.string.sender)
}

/** Opens "Filter and sort" and shows how many filters are active. */
@Composable
fun FilterButton(activeFilters: Int, onClick: () -> Unit) {
    Box {
        IconButton(onClick = onClick) {
            Icon(
                Icons.Default.Tune,
                if (activeFilters == 0) {
                    stringResource(R.string.filter_and_sort)
                } else {
                    stringResource(R.string.filter_and_sort_active, activeFilters.toString())
                }
            )
        }
        if (activeFilters > 0) {
            // Not inside the button, which would cut it off, and not much larger with a large font, or it
            // would cover the symbol.
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))
            ) {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    // The description of the button has the number too.
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 5.dp, end = 5.dp)
                        .clearAndSetSemantics {}
                ) { Text(activeFilters.toString()) }
            }
        }
    }
}

/** Every filter and the order with their current values. It stays open while the user changes several of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(
    filter: DocumentSearchFilter,
    kinds: DetailSelection,
    senders: DetailSelection,
    onOpenFilter: (DocumentFilterField) -> Unit,
    onSortOrderChange: (DocumentSortOrder) -> Unit,
    onDismiss: () -> Unit
) {
    KeepImportsWaiting()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Half open, it would hide rows in a small window or with a large font.
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.filter_and_sort),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() }
            )
            val all = stringResource(R.string.filter_all)
            DocumentFilterField.entries.forEach { field ->
                val value = when (field) {
                    DocumentFilterField.DATE -> filter.dateFilter?.displayLabel()
                    DocumentFilterField.KIND -> filter.kinds.valuesText(kinds, R.string.without_kind)
                    DocumentFilterField.SENDER -> filter.senders.valuesText(senders, R.string.without_sender)
                }
                SettingsRow(stringResource(field.label), value ?: all, onClick = { onOpenFilter(field) })
            }
            SortOrderRow(filter.sortOrder, onSortOrderChange)
        }
    }
}

@Composable
private fun SortOrderRow(selected: DocumentSortOrder, onSelect: (DocumentSortOrder) -> Unit) {
    var menuExpanded by remember { mutableStateOf(false) }
    Box {
        SettingsRow(
            stringResource(R.string.sort_order),
            stringResource(selected.label),
            onClick = { menuExpanded = true }
        )
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            // In line with the text of the row.
            offset = DpOffset(20.dp, 0.dp)
        ) {
            DocumentSortOrder.entries.forEach { order ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(order.label),
                            fontWeight = if (order == selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    onClick = {
                        onSelect(order)
                        menuExpanded = false
                    }
                )
            }
        }
    }
}

/** A chip for every active filter, and the button that resets them all. The rows wrap, so that nothing is out of view. */
@Composable
fun ActiveFilters(
    filter: DocumentSearchFilter,
    kinds: DetailSelection,
    senders: DetailSelection,
    onOpenFilter: (DocumentFilterField) -> Unit,
    onRemoveFilter: (DocumentFilterField) -> Unit,
    onReset: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        DocumentFilterField.entries.forEach { field ->
            val text = when (field) {
                DocumentFilterField.DATE -> filter.dateFilter?.displayLabel()
                DocumentFilterField.KIND -> filter.kinds.chipText(kinds, field.label, R.string.without_kind)
                DocumentFilterField.SENDER -> filter.senders.chipText(senders, field.label, R.string.without_sender)
            }
            if (text != null) ActiveFilterChip(text, { onOpenFilter(field) }, { onRemoveFilter(field) })
        }
        ResetFiltersButton(onReset)
    }
}

@Composable
private fun ActiveFilterChip(text: String, onClick: () -> Unit, onRemove: () -> Unit) {
    Box {
        FilterChip(
            selected = true,
            onClick = onClick,
            label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Spacer(Modifier.size(18.dp)) }
        )
        // On top of the chip, because its own icon could not be tapped on its own. It reaches into the gap
        // behind the chip, so that it has the full size for a finger.
        IconButton(onClick = onRemove, modifier = Modifier.align(Alignment.CenterEnd).offset(x = 7.dp)) {
            Icon(
                Icons.Default.Clear,
                stringResource(R.string.filter_remove, text),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun ResetFiltersButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.filters_reset)) }
}

/** The value itself, or how many there are. Null without any. */
@Composable
private fun DetailFilter.chipText(spelling: DetailSelection, @StringRes label: Int, @StringRes without: Int): String? =
    if (values.size > 1) {
        stringResource(R.string.filter_label, stringResource(label), values.size.toString())
    } else {
        valuesText(spelling, without)
    }

/** All values. Null without any. */
@Composable
private fun DetailFilter.valuesText(spelling: DetailSelection, @StringRes without: Int): String? {
    val nameWithout = stringResource(without)
    return values.takeIf { isActive }?.joinToString { it?.let(spelling::spellingOf) ?: nameWithout }
}

@Composable
private fun DocumentDateFilter.displayLabel(): String {
    val dates = dateFormats()
    val period = if (from.dayOfMonth == 1 && untilExclusive == from.plusMonths(1)) {
        dates.format(YearMonth.from(from))
    } else {
        stringResource(
            R.string.date_range,
            dates.format(from),
            dates.format(untilExclusive.minusDays(1))
        )
    }
    return stringResource(R.string.filter_label, stringResource(field.label), period)
}
