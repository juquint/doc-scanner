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
    fun `kind and sender are combined with search, folder and date`() {
        val matching = document(
            "Phone.pdf", folder = "Bills", documentDate = LocalDate.of(2025, 6, 10), kind = "Rechnung", sender = "Vodafone"
        )
        val others = listOf(
            matching.copy(kind = "Mahnung"),
            matching.copy(sender = null),
            matching.copy(folderName = "Taxes"),
            matching.copy(name = "Internet.pdf"),
            matching.copy(documentDate = LocalDate.of(2025, 7, 1))
        )

        assertEquals(
            listOf(matching),
            search(
                others + matching,
                DocumentSearchFilter(
                    query = "phone",
                    folderName = "Bills",
                    dateFilter = DocumentDateFilter(
                        DocumentDateField.DOCUMENT_DATE, LocalDate.of(2025, 6, 1), LocalDate.of(2025, 7, 1)
                    ),
                    kinds = DetailFilter("Rechnung"),
                    senders = DetailFilter("Vodafone")
                )
            )
        )
    }

    @Test
    fun `the search finds umlauts that a file name stores in two parts`() {
        val fromAMac = document("Ku\u0308ndigung.pdf")

        assertEquals(listOf(fromAMac), search(listOf(fromAMac), DocumentSearchFilter(query = "kündigung")))
    }

    @Test
    fun `case and accents do not matter in any field, in both directions`() {
        val spellings = listOf("Müller", "Muller", "MÜLLER", "Mu\u0308ller")
        val documents = spellings.flatMap {
            listOf(
                document("$it.pdf"),
                document("A.pdf", folder = it),
                document("B.pdf", kind = it),
                document("C.pdf", sender = it)
            )
        }

        (spellings + "mull" + "ÜLL").forEach { assertEquals(it, documents, find(it, documents)) }
        assertEquals(emptyList<ArchiveDocument>(), find("Mueller", documents))
    }

    @Test
    fun `sharp s and double s are the same`() {
        val documents = listOf("Hauptstraße.pdf", "Hauptstrasse.pdf", "HAUPTSTRASSE.pdf", "HAUPTSTRAẞE.pdf").map { document(it) }

        listOf("strasse", "Straße", "STRASSE", "STRAẞE").forEach { assertEquals(it, documents, find(it, documents)) }
    }

    @Test
    fun `spaces within a number do not matter, neither in the search nor in the field`() {
        val documents = listOf(
            document("Konto DE02 1203 0000 0000 2020 51.pdf"),
            document("Konto DE02120300000000202051.pdf"),
            document("A.pdf", sender = "DE02\u00A01203  0000 0000\u202F2020 51")
        )

        listOf("DE02120300000000202051", "de02 1203 0000 0000 2020 51", "DE021 20300 000000 202051", "0000 2020", "00002020")
            .forEach { assertEquals(it, documents, find(it, documents)) }
        assertEquals(emptyList<ArchiveDocument>(), find("DE02120300000000202052", documents))
    }

    @Test
    fun `only spaces between digits are ignored`() {
        val document = document("Rechnung 12 Haus am See.pdf")

        listOf("Rechnung12", "12Haus", "HausamSee").forEach { assertEquals(it, 0, find(it, listOf(document)).size) }
    }

    @Test
    fun `numbers of a search are also found apart and in another order`() {
        val documents = listOf(
            document("Rechnung 12 2024.pdf"),
            document("2024-12-03 Rechnung.pdf"),
            document("Rechnung 12.pdf", folder = "2024")
        )

        assertEquals(documents, find("2024 12", documents))
    }

    @Test
    fun `characters that only look alike stay different`() {
        val documents = listOf(document("Zone O1.pdf"), document("Zone 0I.pdf"))

        assertEquals(documents.take(1), find("O1", documents))
        assertEquals(documents.takeLast(1), find("0I", documents))
        assertEquals(emptyList<ArchiveDocument>(), find("01", documents))
    }

    @Test
    fun `the filters for kind and sender forgive only case`() {
        val documents = listOf("Müller Straße 1 2", "MÜLLER STRAßE 1 2", "Muller Straße 1 2", "Müller Strasse 1 2", "Müller Straße 12")
            .map { document("A.pdf", kind = it, sender = it) }

        assertEquals(documents.take(2), search(documents, DocumentSearchFilter(kinds = DetailFilter("Müller Straße 1 2"))))
        assertEquals(documents.take(2), search(documents, DocumentSearchFilter(senders = DetailFilter("Müller Straße 1 2"))))
    }

    @Test
    fun `letters that count as a change of case are the same, also a Turkish i`() {
        val documents = listOf(document("Yıldız.pdf"), document("YILDIZ.pdf"), document("YİLDİZ.pdf"))

        assertEquals(documents, find("yıldız", documents))
        assertEquals(documents, find("yildiz", documents))
    }

    private fun find(query: String, documents: List<ArchiveDocument>) =
        search(documents, DocumentSearchFilter(query = query))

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
