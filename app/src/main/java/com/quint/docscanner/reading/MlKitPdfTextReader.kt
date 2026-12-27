package com.quint.docscanner.reading

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.quint.docscanner.recognition.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Lets Android draw each page and reads it on the device, with the model that ships with the app. */
class MlKitPdfTextReader : PdfTextReader {
    override suspend fun open(pdf: File): PdfPages = withContext(Dispatchers.IO) {
        val file = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            RenderedPages(PdfRenderer(file))
        } catch (error: IOException) {
            file.close()
            throw UnreadablePdfException(error)
        } catch (error: RuntimeException) {
            // With a password it is a SecurityException, and Android has others for unusual damage.
            file.close()
            throw UnreadablePdfException(error)
        }
    }

    private class RenderedPages(private val renderer: PdfRenderer) : PdfPages {
        override val count: Int = renderer.pageCount

        override suspend fun read(number: Int): String = withContext(Dispatchers.IO) {
            val image = draw(number - 1)
            recognizer.process(InputImage.fromBitmap(image, 0))
                // Not after waiting: the recognition goes on when this is cancelled, and needs the image.
                .addOnCompleteListener { image.recycle() }
                .await()
                .text
        }

        private fun draw(index: Int): Bitmap {
            val page = try {
                renderer.openPage(index)
            } catch (error: RuntimeException) {
                throw UnreadablePdfException(error)
            }
            return page.use {
                val scale = scaleFor(page.width, page.height)
                val image = createBitmap(
                    (page.width * scale).roundToInt().coerceAtLeast(MIN_SIDE),
                    (page.height * scale).roundToInt().coerceAtLeast(MIN_SIDE)
                )
                // A page has no background of its own, and black on transparent is not readable.
                image.eraseColor(Color.WHITE)
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                image
            }
        }

        override fun close() = renderer.close()
    }

    private companion object {
        /** Enough for small print. The size of a page is in points, of which an inch has 72. */
        const val PIXELS_PER_POINT = 200f / 72f

        /** A3 at that resolution, and 32 MB. A PDF can claim any size. */
        const val MAX_PIXELS = 8_000_000f

        /** The recognition takes no smaller image. */
        const val MIN_SIDE = 32

        /** One for all runs, because loading the model takes time and memory. */
        val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

        fun scaleFor(width: Int, height: Int): Float {
            val area = width.coerceAtLeast(1).toFloat() * height.coerceAtLeast(1)
            return min(PIXELS_PER_POINT, sqrt(MAX_PIXELS / area))
        }
    }
}
