package com.quint.docscanner.acceptance

import android.os.ParcelFileDescriptor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.quint.docscanner.reading.UnreadablePdfException
import com.quint.docscanner.viewer.OpenPdf
import com.quint.docscanner.viewer.PdfOpener
import java.util.concurrent.atomic.AtomicInteger

/**
 * Stands in for drawing the pages in the viewer, which needs a device. In place of the pages it shows
 * the title that [samplePdf] has written into the file, and the page to begin at. An empty file is
 * unreadable, as for Android.
 */
class SamplePdfOpener : PdfOpener {
    private val opened = AtomicInteger()
    private val closed = AtomicInteger()

    /** How often a PDF was opened. */
    val openings get() = opened.get()

    /** How many PDFs are open now. */
    val open get() = opened.get() - closed.get()

    override suspend fun open(copy: ParcelFileDescriptor, id: String): OpenPdf {
        val content = ParcelFileDescriptor.AutoCloseInputStream(copy).use { it.readBytes().decodeToString() }
        if (content.isEmpty()) throw UnreadablePdfException()
        val title = content.substringAfter("Td (").substringBefore(")")
        opened.incrementAndGet()
        return object : OpenPdf {
            @Composable
            override fun Pages(firstPage: Int, modifier: Modifier) {
                // As the place in the real one: once begun, it is restored.
                val page = rememberSaveable { firstPage }
                Text(shown(title, page), modifier)
            }

            override fun close() {
                closed.incrementAndGet()
            }
        }
    }

    companion object {
        /** What the screen says while the PDF with this [title], of letters, digits and spaces, is shown. */
        fun shown(title: String, firstPage: Int = 1) = "PDF $title from page $firstPage"
    }
}
