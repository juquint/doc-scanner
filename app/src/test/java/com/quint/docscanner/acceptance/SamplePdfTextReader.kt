package com.quint.docscanner.acceptance

import com.quint.docscanner.reading.PdfPages
import com.quint.docscanner.reading.PdfTextReader
import com.quint.docscanner.reading.UnreadablePdfException
import java.io.File

/**
 * Stands in for drawing and recognising pages, which needs a device. It knows a PDF by its title, which
 * stands in the file as with [samplePdf], so it also shows that the right file was opened. A PDF that
 * no test has [put] has one empty page, and is not noted. An empty file is unreadable, as for Android.
 */
class SamplePdfTextReader : PdfTextReader {
    private val texts = mutableMapOf<String, List<String>>()

    /** The title and number of each page that was read. */
    val read = mutableListOf<Pair<String, Int>>()

    /** Called with title and number before each page is read, or with 0 before the PDF is opened. */
    var beforeReading: suspend (title: String, number: Int) -> Unit = { _, _ -> }

    /** How many PDFs are open now. */
    var open = 0
        private set

    /** The files that were opened. */
    val files = mutableListOf<File>()

    /** From now on the PDF with this [title], of letters and digits, says this on its [pages]. */
    fun put(title: String, vararg pages: String) {
        texts[title] = pages.toList()
    }

    private object BlankPage : PdfPages {
        override val count = 1
        override suspend fun read(number: Int) = ""
        override fun close() = Unit
    }

    override suspend fun open(pdf: File): PdfPages {
        val content = pdf.readText()
        if (content.isEmpty()) throw UnreadablePdfException()
        val title = texts.keys.singleOrNull { "($it)" in content } ?: return BlankPage
        beforeReading(title, 0)
        val pages = texts.getValue(title)
        files += pdf
        open++
        return object : PdfPages {
            override val count = pages.size

            override suspend fun read(number: Int): String {
                beforeReading(title, number)
                read += title to number
                return pages[number - 1]
            }

            override fun close() {
                open--
            }
        }
    }
}
