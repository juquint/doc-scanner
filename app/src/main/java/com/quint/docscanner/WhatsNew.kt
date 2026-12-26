package com.quint.docscanner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** What has changed in each version. The entries are German whatever the app's language. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewScreen(
    snackbarHostState: SnackbarHostState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    versions: List<ChangelogVersion> = LocalContext.current.let { remember { readChangelog(it) } }
) {
    BackHandler(onBack = onClose)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.whats_new)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)
        ) {
            item {
                if (stringResource(R.string.language_tag) != "de") {
                    Text(
                        stringResource(R.string.whats_new_only_in_german),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            versions.forEach { version ->
                item {
                    Text(
                        version.release?.let { "${it.version} · ${dateFormats().format(it.date)}" }
                            ?: stringResource(R.string.not_released_yet),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 20.dp).semantics { heading() }
                    )
                }
                version.groups.forEach { group ->
                    item {
                        Text(
                            group.title,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() }
                        )
                    }
                    items(group.entries) { entry ->
                        Row(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text("•", modifier = Modifier.padding(end = 12.dp).clearAndSetSemantics {})
                            Text(entry)
                        }
                    }
                }
            }
        }
    }
}

/** Points out once after an update that something has changed. */
@Composable
fun UpdateNotice(version: String, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row {
                Text(
                    stringResource(R.string.updated_to_version, version),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(start = 16.dp, top = 12.dp)
                )
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.dismiss)) }
            }
            TextButton(
                onClick = onOpen,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
                modifier = Modifier.align(Alignment.End).padding(end = 8.dp)
            ) {
                Text(stringResource(R.string.whats_new))
            }
        }
    }
}
