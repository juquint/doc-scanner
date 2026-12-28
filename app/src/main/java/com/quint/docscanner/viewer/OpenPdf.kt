package com.quint.docscanner.viewer

import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.io.Closeable

/** A PDF that is ready to be shown, until it is closed. */
interface OpenPdf : Closeable {
    /**
     * Its pages to scroll through. They begin at [firstPage], counted from 1, but keep their place
     * when the screen is recreated.
     */
    @Composable
    fun Pages(firstPage: Int, modifier: Modifier)
}

/** Opens PDFs to show them. The real one needs a device. */
fun interface PdfOpener {
    /**
     * [copy] is a PDF on the phone, and closed together with the result, or at once if this fails. [id]
     * tells it from all others. Fails with
     * [UnreadablePdfException][com.quint.docscanner.reading.UnreadablePdfException] if it cannot be shown.
     */
    suspend fun open(copy: ParcelFileDescriptor, id: String): OpenPdf
}
