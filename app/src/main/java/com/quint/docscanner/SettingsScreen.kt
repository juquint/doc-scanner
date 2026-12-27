package com.quint.docscanner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.data.ReadingProgress

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    language: AppLanguage,
    onLanguageChange: (AppLanguage) -> Unit,
    appearance: Appearance,
    onAppearanceChange: (Appearance) -> Unit,
    learnedSenders: List<LearnedSender>,
    onDeleteLearnedSender: (Long) -> Unit,
    backup: BackupUiState,
    backupActions: BackupActions,
    /** Null without an archive, and until its state is known. */
    reading: ReadingProgress?,
    installedVersion: String,
    onWhatsNewOpened: () -> Unit,
    snackbarHostState: SnackbarHostState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Up here, so that the settings are still scrolled to the row when the user returns from the page.
    val scrollState = rememberScrollState()
    var whatsNewOpen by rememberSaveable { mutableStateOf(false) }
    if (whatsNewOpen) {
        WhatsNewScreen(snackbarHostState, onClose = { whatsNewOpen = false }, modifier = modifier)
        return
    }
    BackHandler(onBack = onClose)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
        ) {
            SettingsChoice(
                title = stringResource(R.string.language),
                options = AppLanguage.entries,
                selected = language,
                optionName = { it.displayName() },
                onSelect = onLanguageChange
            )
            SettingsChoice(
                title = stringResource(R.string.appearance),
                options = Appearance.entries,
                selected = appearance,
                optionName = { it.displayName() },
                onSelect = onAppearanceChange
            )
            SectionTitle(stringResource(R.string.backup))
            BackupSection(backup, backupActions)
            if (reading != null) ReadingSection(reading)
            LearnedSendersSection(learnedSenders, onDelete = onDeleteLearnedSender)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) {
                        whatsNewOpen = true
                        onWhatsNewOpened()
                    }
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Text(stringResource(R.string.whats_new))
                Text(
                    stringResource(R.string.version, installedVersion),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun <T> SettingsChoice(
    title: String,
    options: List<T>,
    selected: T,
    optionName: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    SectionTitle(title)
    // Named for screen readers, because several settings have an option "System".
    Column(modifier = Modifier.selectableGroup().semantics { contentDescription = title }) {
        options.forEach { option ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = option == selected,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) }
                    )
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = option == selected, onClick = null)
                Text(optionName(option), modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}

/** How much of the archive the search in the texts covers. */
@Composable
private fun ReadingSection(progress: ReadingProgress) {
    SectionTitle(stringResource(R.string.reading))
    Column(
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (progress.total == 0) {
            SecondaryText(stringResource(R.string.reading_empty))
            return@Column
        }
        Text(
            stringResource(
                if (progress.total == 1) R.string.reading_progress_one else R.string.reading_progress_other,
                progress.read.toString(),
                progress.total.toString()
            )
        )
        if (progress.unread > 0) SecondaryText(stringResource(R.string.reading_goes_on))
        if (progress.unreadable.isNotEmpty()) {
            SecondaryText(stringResource(R.string.reading_unreadable))
            progress.unreadable.forEach { document ->
                Column(modifier = Modifier.padding(top = 4.dp)) {
                    Text(document.name.removeSuffix(".pdf"))
                    SecondaryText(document.folderName)
                }
            }
        }
    }
}

/** What the app has learned. Entries can only be deleted, because the app learns by itself. */
@Composable
private fun LearnedSendersSection(senders: List<LearnedSender>, onDelete: (Long) -> Unit) {
    var idToDelete by rememberSaveable { mutableStateOf<Long?>(null) }
    val sorted = remember(senders) { senders.sortedWith(compareBy(ALPHABETICAL, LearnedSender::name)) }

    SectionTitle(stringResource(R.string.learned_senders))
    if (sorted.isEmpty()) {
        Text(
            stringResource(R.string.no_learned_senders),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        )
    }
    sorted.forEach { sender ->
        Row(modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp)) {
            Column(modifier = Modifier.weight(1f).padding(vertical = 12.dp)) {
                Text(sender.name)
                sender.marks.forEach { mark ->
                    Text(
                        mark.displayText(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = { idToDelete = sender.id }) {
                Icon(
                    Icons.Default.Delete,
                    stringResource(R.string.learned_sender_delete, sender.name),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    senders.firstOrNull { it.id == idToDelete }?.let { sender ->
        AlertDialog(
            onDismissRequest = { idToDelete = null },
            title = { Text(stringResource(R.string.learned_sender_delete_title)) },
            text = { Text(stringResource(R.string.learned_sender_delete_text, sender.name)) },
            confirmButton = {
                Button(onClick = {
                    idToDelete = null
                    onDelete(sender.id)
                }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { idToDelete = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 4.dp)
    )
}

/** Each language in its own words, so that it can be found whatever the app is set to. */
@Composable
private fun AppLanguage.displayName(): String = when (this) {
    AppLanguage.SYSTEM -> stringResource(R.string.follow_system)
    AppLanguage.GERMAN -> "Deutsch"
    AppLanguage.ENGLISH -> "English"
}

@Composable
private fun Appearance.displayName(): String = when (this) {
    Appearance.SYSTEM -> stringResource(R.string.follow_system)
    Appearance.LIGHT -> stringResource(R.string.appearance_light)
    Appearance.DARK -> stringResource(R.string.appearance_dark)
}

@Composable
fun SettingsButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Default.Settings, stringResource(R.string.settings))
    }
}
