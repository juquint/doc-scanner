package com.quint.docscanner.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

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

    @Test
    fun `an empty kind or sender is left out`() {
        assertEquals("2026-12-03 Stadtwerke Berlin", suggest(date, " ", "Stadtwerke Berlin"))
        assertEquals("2026-12-03 Dokument", suggest(date, "", "?"))
        assertEquals("scan.pdf", suggest(null, "/", ""))
    }

    private fun suggest(date: LocalDate?, kind: String?, sender: String?, vararg taken: String) =
        suggestName(DocumentDetails(date, kind, sender), "scan.pdf", taken.toList())
}
