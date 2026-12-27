package com.quint.docscanner

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The first page of the app, until the user has chosen an archive. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveSetupScreen(
    busy: Boolean,
    errorMessage: UiText?,
    onChooseRoot: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    notice: @Composable () -> Unit = {}
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(title = {}, actions = { SettingsButton(onClick = onOpenSettings) })
        }
    ) { innerPadding ->
        Column(Modifier.padding(innerPadding)) {
            notice()
            StartPage(
                title = R.string.setup_title,
                texts = listOf(R.string.setup_purpose, R.string.setup_storage),
                hint = R.string.setup_restore,
                button = R.string.setup_choose,
                onClick = onChooseRoot,
                enabled = !busy,
                modifier = Modifier.weight(1f)
            ) {
                errorMessage?.let { message ->
                    Text(
                        message.resolve(),
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 16.dp)
                    )
                }
                if (busy) CircularProgressIndicator(modifier = Modifier.padding(top = 24.dp))
            }
        }
    }
}

/** Shown in place of an archive that cannot be read. [bottomSpace] is what a button in front of the page needs. */
@Composable
fun ArchiveReconnectContent(onChooseRoot: () -> Unit, bottomSpace: Dp) {
    StartPage(
        title = R.string.reconnect_title,
        texts = listOf(R.string.reconnect_text),
        hint = R.string.reconnect_restore,
        button = R.string.reconnect_choose,
        onClick = onChooseRoot,
        bottomSpace = bottomSpace
    )
}

/** The motif of the app and what the user needs to know to go on with [button]. It scrolls if it does not fit. */
@Composable
private fun StartPage(
    @StringRes title: Int,
    @StringRes texts: List<Int>,
    @StringRes hint: Int,
    @StringRes button: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    bottomSpace: Dp = 0.dp,
    status: @Composable () -> Unit = {}
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Leaves room for the text in a low window.
        val motifSize = if (maxHeight < 480.dp) 88.dp else 144.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, top = 24.dp, end = 20.dp, bottom = 24.dp + bottomSpace),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AppMotif(motifSize)
            Text(
                stringResource(title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 24.dp)
                    .semantics { heading() }
            )
            texts.forEach { text ->
                Text(
                    stringResource(text),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .widthIn(max = 480.dp)
                )
            }
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 24.dp)
                    .widthIn(max = 480.dp)
            )
            Button(onClick = onClick, enabled = enabled) {
                Text(stringResource(button), textAlign = TextAlign.Center)
            }
            status()
        }
    }
}

/** The icon of the app as the home screen shows it. Its background is part of it, or the sheet would vanish on a light page. */
@Composable
private fun AppMotif(size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(percent = 24))
            .background(colorResource(R.color.ic_launcher_background)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            // An icon shows the inner 72 of the 108 units of its drawing.
            modifier = Modifier.requiredSize(size * 108 / 72)
        )
    }
}
