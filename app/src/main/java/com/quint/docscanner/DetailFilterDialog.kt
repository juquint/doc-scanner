package com.quint.docscanner

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Shows what is chosen: the value itself, or how many there are. */
@Composable
fun DetailFilterChip(
    filter: DetailFilter,
    spelling: DetailSelection,
    @StringRes label: Int,
    @StringRes without: Int,
    onClick: () -> Unit
) {
    val text = when (filter.values.size) {
        0 -> stringResource(label)
        1 -> filter.values.single()?.let(spelling::spellingOf) ?: stringResource(without)
        else -> stringResource(R.string.filter_label, stringResource(label), filter.values.size.toString())
    }
    FilterChip(
        selected = filter.isActive,
        onClick = onClick,
        label = {
            Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
        }
    )
}

/**
 * Lets the user choose kinds or senders. [without] names the entry for documents that have none, and
 * [searchLabel] the field that narrows the list, if there is to be one.
 */
@Composable
fun DetailFilterDialog(
    @StringRes title: Int,
    @StringRes without: Int,
    current: DetailFilter,
    optionsFor: (DetailFilter) -> List<DetailOption>,
    onApply: (DetailFilter) -> Unit,
    onDismiss: () -> Unit,
    @StringRes searchLabel: Int? = null
) {
    var chosen by rememberSaveable(stateSaver = DETAIL_FILTER_SAVER) { mutableStateOf(current) }
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    // With the current ones, so that an entry no document has does not vanish at the tap that removes it.
    val options = optionsFor(DetailFilter(current.values + chosen.values)).filter { option ->
        query.isBlank() || option.shown?.contains(query.trim(), ignoreCase = true) == true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (searchLabel != null) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            // Or the first matches could be out of view above.
                            listState.requestScrollToItem(0)
                        },
                        label = { Text(stringResource(searchLabel)) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (options.isEmpty()) {
                    Text(stringResource(if (query.isBlank()) R.string.no_documents else R.string.filter_nothing_found))
                }
                LazyColumn(state = listState, modifier = Modifier.weight(1f, fill = false)) {
                    items(options) { option ->
                        OptionRow(
                            name = option.shown ?: stringResource(without),
                            count = option.count,
                            isChosen = chosen.contains(option.value),
                            onToggle = { chosen = chosen.toggled(option.value) }
                        )
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onApply(chosen) }) { Text(stringResource(R.string.apply)) } },
        dismissButton = {
            if (current.isActive) ClearFilterButton { onApply(DetailFilter()) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

/** Removes the filter at once, without "Apply". */
@Composable
fun ClearFilterButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(R.string.filter_clear)) }
}

@Composable
private fun OptionRow(name: String, count: Int, isChosen: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = isChosen, role = Role.Checkbox, onValueChange = { onToggle() })
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Checkbox(checked = isChosen, onCheckedChange = null)
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        Text(count.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Not a listSaver, which saves nothing for an empty list, so that the removed values would be back. */
private val DETAIL_FILTER_SAVER =
    Saver<DetailFilter, ArrayList<String?>>(save = { ArrayList(it.values) }, restore = { DetailFilter(it.toList()) })
