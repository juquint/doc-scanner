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
            state.kindOptions(chosen = DetailFilter(), TextLanguage.GERMAN)
        )
        assertEquals(listOf(DetailOption(null, 4)), state.senderOptions(chosen = DetailFilter()))
    }

    @Test
    fun `a kind stored in either language and any case is one entry, shown and sorted in the language of the app`() {
        val state = ArchiveUiState(
            documents = listOf("RECHNUNG", "Invoice", "Rechnung", "Vertrag", "Kündigung").map { document("A.pdf", kind = it) }
        )

        assertEquals(
            listOf(
                DetailOption("Kündigung", 1, shown = "Kündigung"),
                DetailOption("Rechnung", 3, shown = "Rechnung"),
                DetailOption("Vertrag", 1, shown = "Vertrag")
            ),
            state.kindOptions(DetailFilter(), TextLanguage.GERMAN)
        )
        assertEquals(
            listOf(
                DetailOption("Vertrag", 1, shown = "Contract"),
                DetailOption("Rechnung", 3, shown = "Invoice"),
                DetailOption("Kündigung", 1, shown = "Termination notice")
            ),
            state.kindOptions(DetailFilter("Rechnung"), TextLanguage.ENGLISH)
        )
        val filter = DocumentSearchFilter(kinds = DetailFilter("Rechnung"))
        assertEquals(state.documents.take(3), filterAndSortDocuments(state.documents, filter))
    }

    @Test
    fun `a sender called like a kind stays a sender`() {
        val state = ArchiveUiState(documents = listOf("Invoice", "Rechnung").map { document("A.pdf", sender = it) })

        assertEquals(listOf(DetailOption("Invoice", 1), DetailOption("Rechnung", 1)), state.senderOptions(DetailFilter()))
    }

    @Test
    fun `the kind is listed in the language of the app unless the name has either term`() {
        fun missing(name: String, kind: String) = TextLanguage.entries.map { document(name, kind = kind).detailsMissingInName(it) }

        assertEquals(listOf(listOf("Rechnung"), listOf("Invoice")), missing("Scan.pdf", "Rechnung"))
        assertEquals(listOf(listOf("Rechnung"), listOf("Invoice")), missing("Stromrechnung.pdf", "INVOICE"))
        assertEquals(listOf(emptyList<String>(), emptyList()), missing("2026-12-03 Rechnung Vodafone.pdf", "Rechnung"))
        assertEquals(listOf(emptyList<String>(), emptyList()), missing("2026-12-03 invoice Vodafone.pdf", "Rechnung"))
        assertEquals(listOf(emptyList<String>(), emptyList()), missing("2026-03_credit_note.pdf", "Gutschrift"))
        assertEquals(listOf(emptyList<String>(), emptyList()), missing("Payment-reminder May.pdf", "Mahnung"))
        assertEquals(listOf(listOf("Dokument"), listOf("Dokument")), missing("Document.pdf", "Dokument"))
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
            document(name, kind = kind, sender = sender).detailsMissingInName(TextLanguage.GERMAN)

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

        assertEquals(listOf(DetailOption("Rechnung", 1)), state.kindOptions(chosen = DetailFilter(), TextLanguage.GERMAN))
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
