package com.quint.docscanner.recognition

import android.net.Uri
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.Mockito.mock
import java.time.LocalDate

class DocumentRecognizerTest {
    private val pages = List(3) { mock(Uri::class.java) }
    private val texts = mutableMapOf<Uri, String>()
    private val read = mutableListOf<Uri>()
    private val recognizer = DocumentRecognizer(
        reader = { page ->
            read += page
            listOfNotNull(texts[page]?.let { TextLine(it, 0, 0, 100, 20) })
        },
        today = { LocalDate.of(2026, 12, 23) }
    )

    @Test
    fun `a date on the first page is enough`() = runTest {
        texts[pages[0]] = "01.12.2026"
        texts[pages[2]] = "Datum: 02.12.2026"

        assertEquals(LocalDate.of(2026, 12, 1), recognizer.recognize(pages).date)
        assertEquals(listOf(pages[0]), read)
    }

    @Test
    fun `without a date on the first page only the last page is read`() = runTest {
        texts[pages[0]] = "Fällig am 01.12.2026"
        texts[pages[1]] = "Datum: 02.12.2026"
        texts[pages[2]] = "Berlin, den 03.12.2026"

        assertEquals(LocalDate.of(2026, 12, 3), recognizer.recognize(pages).date)
        assertEquals(listOf(pages[0], pages[2]), read)
    }

    @Test
    fun `a single page is read once`() = runTest {
        assertNull(recognizer.recognize(pages.take(1)).date)
        assertEquals(pages.take(1), read)
    }

    @Test
    fun `nothing is recognised without page images`() = runTest {
        assertEquals(RecognizedDocument(), recognizer.recognize(emptyList()))
    }

    @Test
    fun `kind and sender come from the first page only`() = runTest {
        texts[pages[0]] = "Rechnung"
        texts[pages[2]] = "Muster GmbH"

        assertEquals(RecognizedDocument(kind = "Rechnung"), recognizer.recognize(pages))
    }

    @Test
    fun `sender marks come from the first page only`() = runTest {
        texts[pages[0]] = "Muster GmbH"
        texts[pages[2]] = "www.musterfunk.de"

        assertEquals(
            listOf(SenderMark(SenderMarkType.RECOGNIZED_SENDER, "Muster")),
            recognizer.recognize(pages).senderMarks
        )
    }
}
