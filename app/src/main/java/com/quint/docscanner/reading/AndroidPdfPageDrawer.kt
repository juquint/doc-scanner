package com.quint.docscanner.reading

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Lets Android draw the pages. */
class AndroidPdfPageDrawer : PdfPageDrawer {
    override suspend fun open(pdf: File): DrawablePdf = withContext(Dispatchers.IO) {
        val file = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            RenderedPdf(PdfRenderer(file))
        } catch (error: IOException) {
            file.close()
            throw UnreadablePdfException(error)
        } catch (error: RuntimeException) {
            // With a password it is a SecurityException, and Android has others for unusual damage.
            file.close()
            throw UnreadablePdfException(error)
        }
    }

    private class RenderedPdf(private val renderer: PdfRenderer) : DrawablePdf {
        override val count: Int = renderer.pageCount

        override suspend fun draw(number: Int): Bitmap = withContext(Dispatchers.IO) {
            val page = try {
                renderer.openPage(number - 1)
            } catch (error: RuntimeException) {
                throw UnreadablePdfException(error)
            }
            page.use {
                val size = imageSize(page.width, page.height)
                val image = createBitmap(size.width, size.height)
                // A page has no background of its own, and black on transparent is not readable.
                image.eraseColor(Color.WHITE)
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                image
            }
        }

        override fun close() = renderer.close()
    }
}

internal data class ImageSize(val width: Int, val height: Int)

/** Enough for small print. The size of a page is in points, of which an inch has 72. */
private const val PIXELS_PER_POINT = 200f / 72f

/** A3 at that resolution, and 32 MB. A PDF can claim any size. */
internal const val MAX_PIXELS = 8_000_000

/** The recognition takes no smaller image. */
internal const val MIN_SIDE = 32

/** Keeps a very long and narrow page within [MAX_PIXELS], although its narrow side is at least [MIN_SIDE]. */
private const val MAX_SIDE = MAX_PIXELS / MIN_SIDE

/** How large the image of a page of [width] by [height] points is. */
internal fun imageSize(width: Int, height: Int): ImageSize {
    val area = width.coerceAtLeast(1).toFloat() * height.coerceAtLeast(1)
    val scale = min(PIXELS_PER_POINT, sqrt(MAX_PIXELS / area))
    fun side(points: Int) = (points * scale).roundToInt().coerceIn(MIN_SIDE, MAX_SIDE)
    return ImageSize(side(width), side(height))
}
