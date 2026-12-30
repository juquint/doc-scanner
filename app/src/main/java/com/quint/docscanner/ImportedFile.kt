package com.quint.docscanner

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Which PDF is being imported: its [name] and, in a small image, its [firstPage], which a tap enlarges. While
 * [isDrawing] its place is kept free, so that the fields below do not move.
 */
@Composable
fun ImportedFile(name: String, firstPage: Bitmap?, isDrawing: Boolean, isUnreadable: Boolean) {
    var isEnlarged by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val place = Modifier.size(width = 64.dp, height = 90.dp)
            if (firstPage != null) {
                Image(
                    firstPage.asImageBitmap(),
                    contentDescription = stringResource(R.string.enlarge_first_page),
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.Medium,
                    modifier = place
                        .clickable { isEnlarged = true }
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                )
            } else if (isDrawing) {
                Box(place.background(MaterialTheme.colorScheme.surfaceContainerHighest))
            }
            Text(
                stringResource(R.string.imported_from, name),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (isUnreadable) {
            Text(stringResource(R.string.import_unreadable), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (isEnlarged && firstPage != null) EnlargedPage(firstPage, onClose = { isEnlarged = false })
}

/** The [page] as wide as the screen, above everything else. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnlargedPage(page: Bitmap, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.first_page), style = MaterialTheme.typography.titleMedium) },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                        }
                    }
                )
            }
        ) { innerPadding ->
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                // A page can have any size, so a very long one is made narrower to fit.
                val height = maxWidth * (page.height.toFloat() / page.width).coerceAtMost(MAX_HEIGHT_PER_WIDTH)
                Image(
                    page.asImageBitmap(),
                    contentDescription = stringResource(R.string.first_page),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().height(height)
                )
            }
        }
    }
}

private const val MAX_HEIGHT_PER_WIDTH = 4f
