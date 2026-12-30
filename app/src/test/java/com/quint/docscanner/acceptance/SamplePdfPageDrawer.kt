package com.quint.docscanner.acceptance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import com.quint.docscanner.reading.DrawablePdf
import com.quint.docscanner.reading.PdfPageDrawer
import com.quint.docscanner.reading.UnreadablePdfException
import com.quint.docscanner.recognition.PageTextReader
import com.quint.docscanner.recognition.TextLine
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Stands in for drawing the pages of an imported PDF, which needs a device, and reads the images it has drawn.
 * It knows a PDF by its title as [SamplePdfTextReader] does. A PDF that no test has [put] has one page with
 * its title only, of which nothing is read. An empty file is unreadable, as for Android.
 */
class SamplePdfPageDrawer : PdfPageDrawer {
    private val texts = mutableMapOf<String, List<List<String>>>()
    private val drawn = CopyOnWriteArrayList<List<String>>()

    /** The titles of the PDFs that have a password or damage. */
    val unreadable = mutableSetOf<String>()

    /** Called with title and number before each page is drawn. */
    var beforeDrawing: suspend (title: String, number: Int) -> Unit = { _, _ -> }

    /** Called with the lines of a page before they are returned. */
    var beforeReading: suspend (lines: List<String>) -> Unit = {}

    /** The title and number of each page that was drawn. */
    val pages = CopyOnWriteArrayList<Pair<String, Int>>()

    /** How many PDFs are open now. */
    @Volatile
    var open = 0
        private set

    /** From now on the PDF with this [title], of letters and digits, says this on its pages. */
    fun put(title: String, vararg pages: List<String>) {
        texts[title] = pages.toList()
    }

    override suspend fun open(pdf: File): DrawablePdf {
        val content = pdf.readText()
        val title = content.substringAfter("Td (", "").substringBefore(")")
        if (content.isEmpty() || title in unreadable) throw UnreadablePdfException()
        val text = texts[title]
        open++
        return object : DrawablePdf {
            override val count = text?.size ?: 1

            override suspend fun draw(number: Int): Bitmap {
                beforeDrawing(title, number)
                pages += title to number
                val lines = text?.get(number - 1).orEmpty()
                drawn += lines
                return image(drawn.lastIndex, lines.ifEmpty { listOf(title) })
            }

            override fun close() {
                open--
            }
        }
    }

    /** The page [number] in large blocks of black and white at the bottom, which survive JPEG. */
    private fun image(number: Int, lines: List<String>): Bitmap {
        val image = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; color = Color.BLACK }
        lines.forEachIndexed { index, line -> canvas.drawText(line, 50f, 90f + index * 56, paint) }
        for (bit in 0 until BITS) {
            if (number and (1 shl bit) == 0) continue
            val left = (bit * BLOCK).toFloat()
            canvas.drawRect(left, (HEIGHT - BLOCK).toFloat(), left + BLOCK, HEIGHT.toFloat(), paint)
        }
        return image
    }

    val reader = PageTextReader { page: Uri ->
        val image = BitmapFactory.decodeFile(page.path)
        val number = (0 until BITS).sumOf { bit ->
            val isSet = Color.red(image.getPixel(bit * BLOCK + BLOCK / 2, HEIGHT - BLOCK / 2)) < 128
            if (isSet) 1 shl bit else 0
        }
        val lines = drawn[number]
        beforeReading(lines)
        lines.mapIndexed { i, line -> TextLine(line, 0, i * 60, 900, i * 60 + 40) }
    }

    private companion object {
        const val WIDTH = 600
        const val HEIGHT = 848
        const val BLOCK = 16
        const val BITS = 8
    }
}
