package com.quint.docscanner

import android.net.Uri
import com.quint.docscanner.data.ArchiveDocument
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import java.time.LocalDate
import java.time.ZoneOffset

class DocumentSearchTest {
    @Test
    fun `june document-date filter includes entire month and excludes missing dates`() {
        val first = document("First.pdf", documentDate = LocalDate.of(2025, 6, 1))
        val last = document("Last.pdf", documentDate = LocalDate.of(2025, 6, 30))
        val july = document("July.pdf", documentDate = LocalDate.of(2025, 7, 1))
        val missing = document("Missing.pdf")

        val result = filterAndSortDocuments(
            listOf(first, last, july, missing),
            DocumentSearchFilter(
                dateFilter = DocumentDateFilter(
                    DocumentDateField.DOCUMENT_DATE,
                    LocalDate.of(2025, 6, 1),
                    LocalDate.of(2025, 7, 1)
                )
            ),
            ZoneOffset.UTC
        )

        assertEquals(setOf(first, last), result.toSet())
    }

    @Test
    fun `created and updated filters use their respective timestamps`() {
        val june15 = LocalDate.of(2025, 6, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val july15 = LocalDate.of(2025, 7, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val createdInJune = document("Created.pdf", createdAt = june15, updatedAt = july15)
        val updatedInJune = document("Updated.pdf", createdAt = july15, updatedAt = june15)
        val juneRange = LocalDate.of(2025, 6, 1) to LocalDate.of(2025, 7, 1)

        val createdResult = filterAndSortDocuments(
            listOf(createdInJune, updatedInJune),
            DocumentSearchFilter(
                dateFilter = DocumentDateFilter(
                    DocumentDateField.CREATED_AT,
                    juneRange.first,
                    juneRange.second
                )
            ),
            ZoneOffset.UTC
        )
        val updatedResult = filterAndSortDocuments(
            listOf(createdInJune, updatedInJune),
            DocumentSearchFilter(
                dateFilter = DocumentDateFilter(
                    DocumentDateField.UPDATED_AT,
                    juneRange.first,
                    juneRange.second
                )
            ),
            ZoneOffset.UTC
        )

        assertEquals(listOf(createdInJune), createdResult)
        assertEquals(listOf(updatedInJune), updatedResult)
    }

    @Test
    fun `text folder and date filters are combined`() {
        val matching = document(
            "Car policy.pdf",
            folder = "Insurance",
            documentDate = LocalDate.of(2025, 6, 10)
        )
        val wrongFolder = matching.copy(folderName = "Taxes")
        val wrongTitle = matching.copy(name = "Home policy.pdf")
        val filter = DocumentSearchFilter(
            query = "Car",
            folderName = "Insurance",
            dateFilter = DocumentDateFilter(
                DocumentDateField.DOCUMENT_DATE,
                LocalDate.of(2025, 6, 1),
                LocalDate.of(2025, 7, 1)
            )
        )

        assertEquals(
            listOf(matching),
            filterAndSortDocuments(listOf(matching, wrongFolder, wrongTitle), filter)
        )
    }

    @Test
    fun `documents without selected sort date are placed last`() {
        val older = document("Older.pdf", documentDate = LocalDate.of(2025, 1, 1))
        val newer = document("Newer.pdf", documentDate = LocalDate.of(2025, 2, 1))
        val missing = document("Missing.pdf")

        assertEquals(
            listOf(newer, older, missing),
            filterAndSortDocuments(
                listOf(missing, older, newer),
                DocumentSearchFilter(sortOrder = DocumentSortOrder.DOCUMENT_DATE_NEWEST)
            )
        )
        assertEquals(
            listOf(older, newer, missing),
            filterAndSortDocuments(
                listOf(missing, newer, older),
                DocumentSearchFilter(sortOrder = DocumentSortOrder.DOCUMENT_DATE_OLDEST)
            )
        )
    }

    @Test
    fun `every word of the search has to occur, in any field and order`() {
        val named = document("2026-12-03 Rechnung Vodafone.pdf")
        val ownName = document("Old phone.pdf", kind = "Rechnung", sender = "Vodafone")
        val otherSender = document("Heating.pdf", kind = "Rechnung", sender = "Stadtwerke")
        val inFolder = document("Vodafone.pdf", folder = "Rechnungen")

        assertEquals(
            listOf(named, ownName, inFolder),
            search(listOf(named, ownName, otherSender, inFolder), DocumentSearchFilter(query = " vodafone  rechnung "))
        )
    }

    @Test
    fun `a kind matches the whole term in any case`() {
        val invoice = document("A.pdf", kind = "Rechnung")
        val capitals = document("B.pdf", kind = "RECHNUNG")
        val premium = document("C.pdf", kind = "Beitragsrechnung")
        val none = document("D.pdf")

        assertEquals(
            listOf(invoice, capitals),
            search(listOf(invoice, capitals, premium, none), DocumentSearchFilter(kinds = DetailFilter("Rechnung")))
        )
    }

    @Test
    fun `several values of one filter mean or, two filters mean and`() {
        val invoice = document("A.pdf", kind = "Rechnung", sender = "Vodafone")
        val premium = document("B.pdf", kind = "Beitragsrechnung", sender = "Vodafone")
        val contract = document("C.pdf", kind = "Vertrag", sender = "Vodafone")
        val otherSender = document("D.pdf", kind = "Rechnung", sender = "Stadtwerke")

        assertEquals(
            listOf(invoice, premium),
            search(
                listOf(invoice, premium, contract, otherSender),
                DocumentSearchFilter(
                    kinds = DetailFilter("Rechnung", "Beitragsrechnung"),
                    senders = DetailFilter("Vodafone")
                )
            )
        )
    }

    @Test
    fun `documents without a sender can be chosen alone or with others`() {
        val none = document("A.pdf")
        val vodafone = document("B.pdf", sender = "Vodafone")
        val other = document("C.pdf", sender = "Stadtwerke")
        val all = listOf(none, vodafone, other)

        assertEquals(listOf(none), search(all, DocumentSearchFilter(senders = DetailFilter(null))))
        assertEquals(
            listOf(none, vodafone),
            search(all, DocumentSearchFilter(senders = DetailFilter(null, "Vodafone")))
        )
    }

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
    }

    private fun search(documents: List<ArchiveDocument>, filter: DocumentSearchFilter) =
        filterAndSortDocuments(documents, filter)

    private fun document(
        name: String,
        folder: String = "Insurance",
        documentDate: LocalDate? = null,
        createdAt: Long? = null,
        updatedAt: Long? = null,
        kind: String? = null,
        sender: String? = null
    ) = ArchiveDocument(
        name = name,
        uri = mock(Uri::class.java),
        lastModified = 1L,
        folderName = folder,
        documentDate = documentDate,
        kind = kind,
        sender = sender,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}
