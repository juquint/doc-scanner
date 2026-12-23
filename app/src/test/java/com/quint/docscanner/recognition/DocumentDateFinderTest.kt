package com.quint.docscanner.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class DocumentDateFinderTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val issued = LocalDate.of(2026, 12, 3)

    @Test
    fun `German and English spellings are understood`() {
        listOf(
            "03.12.2026", "3.12.2026", "03.12.26", "03. 12. 2026", "03/12/2026", "03-12-2026",
            "2026-12-03", "3. Dezember 2026", "03. Dez. 2026", "3 December 2026",
            "3rd of December 2026", "December 3, 2026", "Dec 3rd, 2026", "DECEMBER 3, 2026"
        ).forEach { assertEquals(it, issued, find(it)) }

        assertEquals(LocalDate.of(2026, 3, 9), find("9. März 2026"))
        assertEquals(LocalDate.of(2026, 3, 9), find("9. Marz 2026"))
        assertEquals(LocalDate.of(2026, 1, 9), find("9. Jänner 2026"))
        assertEquals(LocalDate.of(2026, 5, 9), find("9. Mai 2026"))
    }

    @Test
    fun `ambiguous dates are read day first`() {
        assertEquals(LocalDate.of(2026, 4, 3), find("03/04/2026"))
        assertEquals(LocalDate.of(2026, 11, 23), find("11/23/2026"))
    }

    @Test
    fun `numbers that only look like dates are ignored`() {
        listOf(
            "45.13.2026", "31.02.2026", "192.12.10.26", "Tel. 030/12/2026", "1.234,56 EUR",
            "Nr. 12-10-26", "DE12 3456 7890", "12.2026"
        ).forEach { assertNull(it, find(it)) }
    }

    @Test
    fun `an issue date label wins over an earlier date without label`() {
        listOf(
            "Rechnungsdatum: 03.12.2026", "Datum 03.12.2026", "Ausgestellt am 03.12.2026",
            "Invoice date: 03/12/2026", "Date of issue: 3 December 2026", "Berlin, den 03.12.2026",
            "Bad Homburg, 3. Dezember 2026"
        ).forEach { assertEquals(it, issued, find("Notiz 01.10.2026", it)) }
    }

    @Test
    fun `without a label the topmost date wins`() {
        val lines = listOf(
            TextLine("Am 01.10.2026 haben wir telefoniert", 100, 900, 800, 940),
            TextLine("03.12.2026", 1000, 200, 1200, 240)
        )

        assertEquals(issued, findDocumentDate(lines, today))
    }

    @Test
    fun `dates that mean something else never count`() {
        listOf(
            "Fällig am 01.12.2026", "Fallig: 01.12.2026", "Fälligkeitsdatum: 01.12.2026",
            "Zahlbar bis 01.12.2026", "Lieferdatum: 01.12.2026", "Liefer-Datum: 01.12.2026",
            "Datum der Lieferung: 01.12.2026", "Leistungszeitraum 01.11.2026 - 30.11.2026",
            "01.11.2026 bis 30.11.2026", "01.11. - 30.11.2026", "Geburtsdatum: 04.05.1980",
            "geb. 04.05.1980", "geboren am 04.05.1980", "Gültig ab 01.12.2026",
            "Ihr Schreiben vom 01.12.2026", "Due date: 01/12/2026", "Date of birth: 04/05/1980",
            "Delivery date: 01/12/2026", "Please pay by 1 December 2026", "Stand: 01.12.2020"
        ).forEach { assertNull(it, find(it)) }
    }

    @Test
    fun `every date in a line has its own label`() {
        assertEquals(issued, find("Fällig am 10.12.2026 Rechnungsdatum 03.12.2026"))
        assertEquals(issued, find("Rechnungsdatum 03.12.2026 Lieferdatum 01.12.2026"))
    }

    @Test
    fun `a label can stand to the left of the date`() {
        val lines = listOf(
            TextLine("Lieferdatum", 100, 300, 300, 340), TextLine("01.12.2026", 600, 302, 800, 342),
            TextLine("Rechnungsdatum", 100, 360, 350, 400), TextLine("03.12.2026", 600, 362, 800, 402)
        )

        assertEquals(issued, findDocumentDate(lines, today))
    }

    @Test
    fun `a label can stand above the date`() {
        val lines = listOf(
            TextLine("Lieferdatum", 100, 300, 300, 340), TextLine("Datum", 600, 300, 700, 340),
            TextLine("01.12.2026", 100, 350, 300, 390), TextLine("03.12.2026", 600, 350, 800, 390)
        )

        assertEquals(issued, findDocumentDate(lines, today))
        assertNull(findDocumentDate(listOf(lines[0], lines[2]), today))
    }

    @Test
    fun `a deadline broken across two lines does not count`() {
        assertNull(find("Bitte überweisen Sie den offenen Betrag bis zum", "15.12.2026"))
    }

    @Test
    fun `dates in the future or before 1950 are ignored`() {
        assertNull(find("Datum: 24.12.2026"))
        assertNull(find("Datum: 31.12.1949"))
        assertEquals(today, find("Datum: 23.12.2026"))
        assertEquals(LocalDate.of(1950, 1, 1), find("Datum: 01.01.1950"))
    }

    @Test
    fun `a page without text has no date`() = assertNull(find())

    /** Lines below each other, as on a letter. */
    private fun find(vararg lines: String) = findDocumentDate(
        lines.mapIndexed { index, text -> TextLine(text, 100, index * 60, 900, index * 60 + 40) },
        today
    )
}
