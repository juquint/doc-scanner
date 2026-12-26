package com.quint.docscanner

import android.net.Uri
import com.quint.docscanner.data.ArchiveDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock

class DetailFilterTest {
    @Test
    fun `a filter offers what documents have, with their number`() {
        val state = ArchiveUiState(
            documents = listOf(
                document("A.pdf", kind = "Vertrag"),
                document("B.pdf", kind = "Übergabeprotokoll"),
                document("C.pdf", kind = "VERTRAG"),
                document("D.pdf")
            )
        )

        assertEquals(
            listOf(DetailOption(null, 1), DetailOption("Übergabeprotokoll", 1), DetailOption("Vertrag", 2)),
            state.kindOptions(chosen = DetailFilter())
        )
        assertEquals(listOf(DetailOption(null, 4)), state.senderOptions(chosen = DetailFilter()))
    }

    @Test
    fun `a chosen value stays on offer when no document has it any more`() {
        val state = ArchiveUiState(documents = listOf(document("A.pdf", sender = "Stadtwerke")))

        assertEquals(
            listOf(DetailOption(null, 0), DetailOption("Stadtwerke", 1), DetailOption("Vodafone", 0)),
            state.senderOptions(chosen = DetailFilter("Vodafone", null, "STADTWERKE"))
        )
    }

    @Test
    fun `choosing a value again removes it, whatever its case`() {
        assertEquals(DetailFilter("Rechnung", null), DetailFilter("Rechnung").toggled(null))
        assertEquals(DetailFilter(null), DetailFilter("Rechnung", null).toggled("RECHNUNG"))
    }

    @Test
    fun `only details that the name lacks are listed`() {
        fun missing(name: String, kind: String?, sender: String?) =
            document(name, kind = kind, sender = sender).detailsMissingInName()

        assertEquals(emptyList<String>(), missing("2026-12-03 Rechnung Vodafone.pdf", "Rechnung", "Vodafone"))
        assertEquals(listOf("Vodafone"), missing("rechnung 5.pdf", "Rechnung", "Vodafone"))
        assertEquals(listOf("Vertrag", "Vodafone"), missing("Handyvertrag alt.pdf", "Vertrag", "Vodafone"))
        // The suggested name replaces what a file name cannot contain.
        assertEquals(emptyList<String>(), missing("Brief-Info Muster.pdf", "Brief/Info", "Muster"))
        assertEquals(emptyList<String>(), missing("Scan.pdf", null, null))
        // The list shows names without the ending.
        assertEquals(listOf("PDF"), missing("Scan.pdf", "PDF", null))
        // Some computers store umlauts in two parts.
        assertEquals(emptyList<String>(), missing("Ku\u0308ndigung.pdf", "Kündigung", null))
    }

    @Test
    fun `without is offered only if there are such documents`() {
        val state = ArchiveUiState(documents = listOf(document("A.pdf", kind = "Rechnung")))

        assertEquals(listOf(DetailOption("Rechnung", 1)), state.kindOptions(chosen = DetailFilter()))
    }

    @Test
    fun `spellings that count as a change of case are one entry, also with a Turkish i`() {
        val state = ArchiveUiState(
            documents = listOf(document("A.pdf", sender = "Yıldız"), document("B.pdf", sender = "YILDIZ"))
        )

        assertEquals(listOf(DetailOption("Yıldız", 2)), state.senderOptions(chosen = DetailFilter("YILDIZ")))
        assertTrue(DetailFilter("YILDIZ").matches("Yıldız"))
    }

    private fun document(name: String, kind: String? = null, sender: String? = null) =
        ArchiveDocument(name, mock(Uri::class.java), lastModified = 1L, kind = kind, sender = sender)
}
