package com.quint.docscanner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private const val DISABLED_ALPHA = 0.38f

/** One setting, filter or order with its current value. A screen reader reads both together. */
@Composable
fun SettingsRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    /** What a tap does, for screen readers. */
    onClickLabel: String? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled, onClickLabel, Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text(title)
        SecondaryText(value)
    }
}

/** A setting whose row shows the [options] on a tap. A choice applies at once. */
@Composable
fun <T> SettingsChoice(
    title: String,
    options: List<T>,
    selected: T,
    optionName: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    SettingsRow(title, optionName(selected), onClick = { isOpen = true })
    if (!isOpen) return
    KeepImportsWaiting()
    AlertDialog(
        onDismissRequest = { isOpen = false },
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                options.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = option == selected,
                                role = Role.RadioButton,
                                onClick = {
                                    // First, because the choice can make Android recreate the activity.
                                    isOpen = false
                                    onSelect(option)
                                }
                            )
                            .heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = option == selected, onClick = null)
                        Text(
                            optionName(option),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(start = 16.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { isOpen = false }) { Text(stringResource(R.string.cancel)) }
        }
    )
}

/** What the settings show of the archive. */
class ArchiveSetting(
    /** Null until it is known, or if the storage does not tell it. */
    val name: String?,
    val isBusy: Boolean
)

/** Shows the name of the archive and leads to the choice of its location. */
@Composable
fun ArchiveRow(archive: ArchiveSetting, onChangeLocation: () -> Unit) {
    SettingsRow(
        title = stringResource(R.string.archive),
        value = archive.name
            ?: stringResource(if (archive.isBusy) R.string.archive_loading else R.string.archive_unnamed),
        onClick = onChangeLocation,
        enabled = !archive.isBusy,
        onClickLabel = stringResource(R.string.change_archive_location)
    )
    if (archive.isBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
}
