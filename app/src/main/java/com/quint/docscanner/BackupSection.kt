package com.quint.docscanner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.quint.docscanner.backup.BackupActivity
import com.quint.docscanner.backup.BackupStatus

class BackupActions(
    val onChooseLocation: () -> Unit,
    val onRemoveLocation: () -> Unit,
    val onAllowMobileData: (Boolean) -> Unit,
    val onBackUpNow: () -> Unit
)

/** Tells the user where they will see it that the backup has not worked for days. */
@Composable
fun StalledBackupNotice(status: BackupStatus, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp)) {
            Text(stringResource(R.string.backup_stalled_title, BackupStatus.DAYS_UNTIL_STALLED), style = MaterialTheme.typography.titleMedium)
            Text(
                waitingText(status.waitingDocuments),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
            status.problem?.let {
                Text(stringResource(it.text), style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(
                onClick = onOpenSettings,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.backup_stalled_action))
            }
        }
    }
}

@Composable
private fun waitingText(count: Int): String = when (count) {
    0 -> stringResource(R.string.backup_waiting_none)
    1 -> stringResource(R.string.backup_waiting_one, count)
    else -> stringResource(R.string.backup_waiting_other, count)
}

/** Where the archive is backed up to and how far that is. */
@Composable
fun BackupSection(state: BackupUiState, actions: BackupActions) {
    val status = state.status
    if (status != null) {
        BackupState(status, state.activity)
        Button(
            onClick = actions.onBackUpNow,
            enabled = !state.isChecking && state.activity !is BackupActivity.Running,
            modifier = Modifier.padding(horizontal = 20.dp)
        ) {
            Text(stringResource(R.string.backup_now))
        }
        MobileDataSwitch(status.allowsMobileData, actions.onAllowMobileData)
    } else {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.backup_none))
            SecondaryText(stringResource(R.string.backup_not_encrypted))
        }
    }

    val canChoose = state.canChoose && !state.isChecking
    Row(
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (status == null) {
            Button(onClick = actions.onChooseLocation, enabled = canChoose) {
                Text(stringResource(R.string.backup_choose))
            }
        } else {
            OutlinedButton(onClick = actions.onChooseLocation, enabled = canChoose) {
                Text(stringResource(R.string.backup_change))
            }
            RemoveLocationButton(enabled = !state.isChecking, onRemove = actions.onRemoveLocation)
        }
    }
    if (state.isChecking) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SecondaryText(stringResource(R.string.backup_checking))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun BackupState(status: BackupStatus, activity: BackupActivity?) {
    Column(
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(status.locationName ?: stringResource(R.string.backup_unnamed))
        SecondaryText(
            stringResource(
                R.string.backup_last_success,
                status.lastSuccessAt?.let(dateFormats()::formatWithTime) ?: stringResource(R.string.backup_never)
            )
        )
        SecondaryText(waitingText(status.waitingDocuments))
        if (activity != null) ActivityState(activity, status.allowsMobileData)
        status.problem?.takeUnless { activity is BackupActivity.Running }?.let {
            Text(
                stringResource(it.text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
            if (status.problemDetail != null) {
                Text(
                    stringResource(R.string.backup_problem_detail, status.problemDetail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ActivityState(activity: BackupActivity, allowsMobileData: Boolean) {
    when (activity) {
        is BackupActivity.Running -> {
            Text(
                if (activity.total == 0) stringResource(R.string.backup_running)
                else stringResource(R.string.backup_running_document, activity.number, activity.total),
                style = MaterialTheme.typography.bodyMedium
            )
            // Without an amount: a single large PDF would leave the bar empty for a long time.
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }
        is BackupActivity.Waiting -> SecondaryText(
            when {
                activity.notBefore > System.currentTimeMillis() ->
                    stringResource(R.string.backup_next_try, dateFormats().formatWithTime(activity.notBefore))
                allowsMobileData -> stringResource(R.string.backup_waits_for_network)
                else -> stringResource(R.string.backup_waits_for_wifi)
            }
        )
    }
}

@Composable
private fun MobileDataSwitch(allowed: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = allowed, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.backup_mobile_data))
            SecondaryText(stringResource(R.string.backup_mobile_data_text))
        }
        Switch(checked = allowed, onCheckedChange = null)
    }
}

@Composable
private fun RemoveLocationButton(enabled: Boolean, onRemove: () -> Unit) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { isAsking = true }, enabled = enabled) { Text(stringResource(R.string.backup_remove)) }
    if (isAsking) {
        AlertDialog(
            onDismissRequest = { isAsking = false },
            title = { Text(stringResource(R.string.backup_remove_title)) },
            text = { Text(stringResource(R.string.backup_remove_text)) },
            confirmButton = {
                Button(onClick = {
                    isAsking = false
                    onRemove()
                }) {
                    Text(stringResource(R.string.backup_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { isAsking = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun SecondaryText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
