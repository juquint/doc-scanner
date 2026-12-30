package com.quint.docscanner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

/** The open dialogs that are not in [ArchiveUiState], because only one part of the screen knows of them. */
private class OwnDialogs {
    var count by mutableIntStateOf(0)
}

private val LocalOwnDialogs = staticCompositionLocalOf { OwnDialogs() }

/**
 * Call it wherever such a dialog is shown, beside it. Until it closes, no import that waits opens in front of it.
 */
@Composable
fun KeepImportsWaiting() {
    val dialogs = LocalOwnDialogs.current
    DisposableEffect(dialogs) {
        dialogs.count++
        onDispose { dialogs.count-- }
    }
}

/** Tells [onChange] whether any dialog in the [content] calls [KeepImportsWaiting]. */
@Composable
fun WatchOwnDialogs(onChange: (isOpen: Boolean) -> Unit, content: @Composable () -> Unit) {
    val dialogs = remember { OwnDialogs() }
    val currentOnChange by rememberUpdatedState(onChange)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(dialogs, lifecycle) {
        // When the phone is turned, an open dialog goes and is back after the first frame. It counts as open meanwhile.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            withFrameNanos {}
            snapshotFlow { dialogs.count > 0 }.collect { currentOnChange(it) }
        }
    }
    CompositionLocalProvider(LocalOwnDialogs provides dialogs, content)
}
