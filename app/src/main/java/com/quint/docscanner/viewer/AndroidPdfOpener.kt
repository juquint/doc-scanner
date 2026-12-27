package com.quint.docscanner.viewer

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.pdf.ExperimentalPdfApi
import androidx.pdf.PdfDocument
import androidx.pdf.SandboxedPdfLoader
import androidx.pdf.compose.PdfViewer
import androidx.pdf.compose.rememberPdfViewerState
import com.quint.docscanner.reading.UnreadablePdfException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Lets Google's viewer draw the pages, in a process of its own that can do nothing else. */
class AndroidPdfOpener(context: Context) : PdfOpener {
    private val loader = SandboxedPdfLoader(context)

    override suspend fun open(copy: ParcelFileDescriptor, id: String): OpenPdf {
        val document = try {
            // The viewer finds its place in the document again by this address.
            loader.openDocument(Uri.fromParts("pdf", id, null), copy)
        } catch (error: CancellationException) {
            copy.close()
            throw error
        } catch (error: Exception) {
            copy.close()
            throw UnreadablePdfException(error)
        }
        if (document.pageCount == 0) {
            document.close()
            throw UnreadablePdfException()
        }
        return ViewedPdf(document)
    }
}

internal class ViewedPdf(private val document: PdfDocument) : OpenPdf {
    @OptIn(ExperimentalPdfApi::class)
    @Composable
    override fun Pages(firstPage: Int, modifier: Modifier) {
        val state = rememberPdfViewerState()
        val scope = rememberCoroutineScope()
        // Only once, or turning the phone would lead back to that page.
        var hasBegun by rememberSaveable { mutableStateOf(false) }
        PdfViewer(
            pdfDocument = document,
            state = state,
            modifier = modifier,
            // Not earlier, because the viewer needs its size to scroll to a page.
            onFirstContentLoad = {
                // The document can have fewer pages than when it was read.
                val index = (firstPage - 1).coerceIn(0, document.pageCount - 1)
                if (!hasBegun && index > 0) scope.launch { state.scrollToPage(index) }
                hasBegun = true
            }
        )
    }

    override fun close() = document.close()
}
