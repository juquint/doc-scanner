package com.quint.docscanner.reading

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/** Turns the pages of a PDF into images. The real one needs a device. */
fun interface PdfPageDrawer {
    /**
     * [pdf] is a copy on the phone. Fails with [UnreadablePdfException] if the PDF itself is the reason, and
     * with any other exception if it may work later.
     */
    suspend fun open(pdf: File): DrawablePdf
}

interface DrawablePdf : Closeable {
    val count: Int

    /**
     * The page with this [number], counted from 1, on white and no larger than [imageSize] allows. It belongs
     * to the caller. Fails like [PdfPageDrawer.open].
     */
    suspend fun draw(number: Int): Bitmap
}

/**
 * The images of the first page and, if there are more, of the last one. The last one is left out if it cannot be
 * drawn. Fails like [PdfPageDrawer.open] for the PDF and its first page.
 */
suspend fun PdfPageDrawer.drawFirstAndLastPage(pdf: File): List<Bitmap> = withContext(Dispatchers.IO) {
    open(pdf).use { pages ->
        if (pages.count < 1) throw UnreadablePdfException()
        val first = pages.draw(1)
        val last = try {
            if (pages.count > 1) pages.draw(pages.count) else null
        } catch (error: UnreadablePdfException) {
            null
        }
        listOfNotNull(first, last)
    }
}
