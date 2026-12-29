package com.quint.docscanner.data

import com.quint.docscanner.TextLanguage
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SuggestedNameTest {
    private val date = LocalDate.of(2026, 12, 3)

    @Test
    fun `the name is made of the parts that are known`() {
        assertEquals("2026-12-03 Rechnung Stadtwerke Berlin", suggest(date, "Rechnung", "Stadtwerke Berlin"))
        assertEquals("Rechnung Stadtwerke Berlin", suggest(null, "Rechnung", "Stadtwerke Berlin"))
        assertEquals("2026-12-03 Stadtwerke Berlin", suggest(date, null, "Stadtwerke Berlin"))
        assertEquals("2026-12-03 Rechnung", suggest(date, "Rechnung", null))
        assertEquals("2026-12-03 Dokument", suggest(date, null, null))
        assertEquals("scan.pdf", suggest(null, null, null))
    }

    @Test
    fun `the name is in the language of the app`() {
        fun suggest(kind: String?, sender: String? = null, taken: List<String> = emptyList()) =
            suggestName(DocumentDetails(date, kind, sender), "scan.pdf", taken, TextLanguage.ENGLISH)

        assertEquals("2026-12-03 Invoice Stadtwerke Berlin", suggest("Rechnung", "Stadtwerke Berlin"))
        assertEquals("2026-12-03 Spendenbrief", suggest("Spendenbrief"))
        assertEquals("2026-12-03 Document", suggest(null))
        // A name taken in the other language is another name.
        assertEquals("2026-12-03 Invoice Vodafone", suggest("Rechnung", "Vodafone", listOf("2026-12-03 Rechnung Vodafone.pdf")))
        assertEquals("2026-12-03 Invoice Vodafone (2)", suggest("Rechnung", "Vodafone", listOf("2026-12-03 Invoice Vodafone.pdf")))
    }

    @Test
    fun `the name made of the time of the scan is in the language of the app too`() {
        val scannedAt = LocalDateTime.of(2026, 12, 3, 9, 5, 7)

        assertEquals("2026-12-03_090507_dokument.pdf", scanTimeName(scannedAt, TextLanguage.GERMAN))
        assertEquals("2026-12-03_090507_document.pdf", scanTimeName(scannedAt, TextLanguage.ENGLISH))
    }

    @Test
    fun `a taken name gets the next free number`() {
        assertEquals("Rechnung (2)", suggest(null, "Rechnung", null, "rechnung.PDF"))
        assertEquals("Rechnung (3)", suggest(null, "Rechnung", null, "Rechnung.pdf", "Rechnung (2).pdf"))
        assertEquals("Rechnung", suggest(null, "Rechnung", null, "Rechnung Stadtwerke.pdf"))
    }

    @Test
    fun `characters that file names cannot hold are replaced`() {
        assertEquals("Müller-Schmidt Partner", suggest(null, null, "Müller / Schmidt \"Partner\""))
        assertEquals("Ratenplan-Mahnung Strom", suggest(null, "Ratenplan / Mahnung \"Strom\"", null))
    }

    /** The dialog asks for a suggestion with every character typed. Only saving refuses the name. */
    @Test
    fun `a sender that looks like the extension does not break the suggestion`() {
        assertEquals(".pdf", suggest(null, null, ".pdf"))
        assertEquals("2026-12-03.pdf (2)", suggest(date, null, ".pdf", "2026-12-03.pdf"))
    }

    @Test
    fun `an empty kind or sender is left out`() {
        assertEquals("2026-12-03 Stadtwerke Berlin", suggest(date, " ", "Stadtwerke Berlin"))
        assertEquals("2026-12-03 Dokument", suggest(date, "", "?"))
        assertEquals("scan.pdf", suggest(null, "/", ""))
    }

    private fun suggest(date: LocalDate?, kind: String?, sender: String?, vararg taken: String) =
        suggestName(DocumentDetails(date, kind, sender), "scan.pdf", taken.toList(), TextLanguage.GERMAN)
}
