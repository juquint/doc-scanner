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

    @Test
    fun `documents that need their text are found apart from those that do not`() {
        val named = document("Rechnung Musterfunk.pdf", id = 1)
        val inText = document("Scan.pdf", id = 2)
        val neither = document("Letter.pdf", id = 3)
        val unread = document("Unread.pdf", id = 4)
        val documents = listOf(named, inText, neither, unread)
        val texts = texts(1L to "Rechnung", 2L to "Ihre Stromrechnung", 3L to "Hallo")

        assertEquals(listOf(named), find("rechnung", documents))
        assertEquals(listOf(inText), findInTexts("rechnung", documents, texts))
        assertEquals(emptyList<ArchiveDocument>(), findInTexts("  ", documents, texts))
    }

    @Test
    fun `a term finds what the term of the other language would, in every field`() {
        val inName = document("Stromrechnung Mai.pdf")
        val inFolder = document("A.pdf", folder = "Rechnungen")
        val asKind = document("B.pdf", kind = "Rechnung")
        val asSender = document("C.pdf", sender = "Rechnungsstelle Muster")
        val inEnglish = document("2026-12-03 Invoice Vodafone.pdf")
        val documents = listOf(inName, inFolder, asKind, asSender, inEnglish)

        listOf("Invoice", "invo", "Rechnung", "RECHN").forEach { assertEquals(it, documents, find(it, documents + document("D.pdf"))) }
        assertEquals(listOf(inEnglish), find("rechnung vodafone", documents))
    }

    @Test
    fun `a part of a term is translated from three letters on, whatever its accents`() {
        val rental = document("Rental agreement.pdf")
        val termination = document("B.pdf", kind = "Kündigung")
        val terminationInEnglish = document("Termination notice.pdf")
        val costs = document("C.pdf", kind = "Nebenkostenabrechnung")
        val documents = listOf(rental, termination, terminationInEnglish, costs)

        assertEquals(listOf(rental), find("Vertrag", documents))
        assertEquals(listOf(costs), find("Service", documents))
        assertEquals(listOf(termination, terminationInEnglish), find("kundigung", documents))
        assertEquals(listOf(termination, terminationInEnglish), find("Ku\u0308n", documents))
        assertEquals(listOf(termination, terminationInEnglish), find("termination notice", documents))
        assertEquals(listOf(termination), find("Kü", documents))
        assertEquals(listOf(termination), find("Ku\u0308", documents))
        // Only what is a part of a term is translated, not what contains one.
        assertEquals(emptyList<ArchiveDocument>(), find("Mietverträge", documents))
    }

    @Test
    fun `a term of several words is found however its words are separated`() {
        val underscores = document("2026-03_credit_note_Amazon.pdf")
        val hyphen = document("credit-note.pdf")
        val spread = document("Note 5.pdf", folder = "Credit")
        val german = document("A.pdf", kind = "Gutschrift")
        val half = document("Note 6.pdf")
        val documents = listOf(underscores, hyphen, spread, german, half)

        listOf("Gutschrift", "credit note").forEach { assertEquals(it, documents - half, find(it, documents)) }
        assertEquals(listOf(hyphen, german), find("credit-note", documents))
        assertEquals(listOf(underscores, german), find("credit_note", documents))
    }

    @Test
    fun `a kind that an earlier version stored in English is searched like the German one`() {
        val documents = listOf("Rechnung", "Invoice", "RECHNUNG").map { document("Scan.pdf", kind = it) }

        listOf("Re", "Rech", "Invoice").forEach { assertEquals(it, documents, find(it, documents)) }
    }

    @Test
    fun `Dokument and Document are searched like the terms of a kind`() {
        val documents = listOf(document("2026-12-03 Dokument.pdf"), document("2026-12-03 Document.pdf"))

        listOf("Dokument", "document", "Doku", "docu").forEach { assertEquals(it, documents, find(it, documents)) }
    }

    @Test
    fun `the text of a document is searched only for what was typed`() {
        val inText = document("Scan.pdf", id = 1)
        val named = document("Rechnung.pdf", id = 2)
        val documents = listOf(inText, named)
        val texts = texts(1L to "Ihre Rechnung vom Mai", 2L to "Router")

        assertEquals(emptyList<ArchiveDocument>(), findInTexts("Invoice", documents, texts))
        assertEquals(listOf(named), find("Invoice", documents))
        assertEquals(listOf(inText), findInTexts("Rechnung", documents, texts))
        // The name has the first word only as the other term, so the text has to have just the second one.
        assertEquals(listOf(named), findInTexts("Invoice router", documents, texts))
    }

    @Test
    fun `each word may stand in another field or on another page`() {
        val document = document("Vertrag.pdf", id = 1, sender = "Musterfunk")
        val texts = mapOf(1L to text("Seite eins Kabel", "Router"))

        listOf("vertrag router", "router MUSTERFUNK", "kabel insurance router")
            .forEach { assertEquals(it, listOf(document), findInTexts(it, listOf(document), texts)) }
        assertEquals(emptyList<ArchiveDocument>(), findInTexts("vertrag router telefon", listOf(document), texts))
    }

    @Test
    fun `a single character is found in the text only where it stands alone`() {
        val document = document("Scan.pdf", id = 1)
        fun assertFound(isFound: Boolean, query: String, vararg texts: String) = texts.forEach {
            assertEquals("$query in $it", if (isFound) 1 else 0, findInTexts(query, listOf(document), texts(1L to it)).size)
        }

        assertFound(
            true, "hauptstraße 5",
            "Hauptstraße 5", "5 Hauptstraße", "Hauptstraße 5, Musterstadt", "Hauptstraße 5.", "(5) Hauptstraße",
            "Hauptstraße\n5\nMusterstadt", "Hauptstraße 5-7", "Hauptstraße 5/7", "Hauptstraße 57 oder 5",
            // The spaces within a number do not matter, but it is printed on its own.
            "Hauptstraße 5 12345 Musterstadt", "Hauptstraße 12 345 5"
        )
        assertFound(
            false, "hauptstraße 5",
            "Hauptstraße 2025", "Hauptstraße 57", "Hauptstraße 5a", "Hauptstraße 5,00 €", "Hauptstraße 1.5.2026",
            "Hauptstraße 5'000", "Hauptstraße"
        )
        assertFound(true, "müller & söhne", "Müller & Söhne", "Müller&Söhne")
        assertFound(false, "müller & söhne", "Müller und Söhne")
        assertFound(true, "100 €", "100 €", "100€")
        assertFound(true, "vitamin k", "Vitamin K")
        assertFound(true, "straße ß", "Straße ß.")
        assertFound(true, "straße o\u0308", "Straße Ö.")
        assertFound(false, "vitamin k", "Vitamin C", "Vitamin K-Mail", "Vitamin d'k", "Vitamin Ok")
        assertFound(false, "straße ß", "Straße")
    }

    @Test
    fun `other fields may contain a single character as a part`() {
        val withFive = document("Scan 15a.pdf", id = 1)
        assertEquals(listOf(withFive), findInTexts("kabel 5", listOf(withFive), texts(1L to "Kabel")))
    }

    @Test
    fun `a search of nothing but single characters looks for them in the text too`() {
        val document = document("Scan.pdf", id = 1)
        fun count(query: String, text: String) = findInTexts(query, listOf(document), texts(1L to text)).size

        listOf("§ 5", "5 §", "5").forEach { assertEquals(it, 1, count(it, "nach § 5 EStG")) }
        listOf("5 €", "€").forEach { assertEquals(it, 1, count(it, "Betrag 5 €")) }
        listOf("x", "ß", "o\u0308", "&", "5 x", "x &", "1 2").forEach { assertEquals(it, 1, count(it, "Kabel 5 x ß ö & 1 2")) }
        assertEquals(0, count("§ 5", "nach § 15 EStG"))
        assertEquals(0, count("5 €", "Betrag 5,00 €"))
        assertEquals(0, count("x", "Fax"))
    }

    @Test
    fun `a number typed with spaces is found in the text although one group is a single digit`() {
        val document = document("Scan.pdf", id = 1)
        listOf("Kundennummer 12 345 6", "Kundennummer 123456").forEach { text ->
            listOf("12 345 6", "123456", "kundennummer 12 345 6").forEach {
                assertEquals("$it in $text", listOf(document), findInTexts(it, listOf(document), texts(1L to text)))
            }
        }
        val other = mapOf(
            "6 12 345" to "Kundennummer 12 345 76", "1 234 567" to "Betrag 234 567", "7 kabel 6" to "76 Kabel"
        )
        other.forEach { (query, text) ->
            assertEquals(query, 0, findInTexts(query, listOf(document), texts(1L to text)).size)
        }
        val swiss = texts(1L to "IBAN CH9300762011623852957")
        assertEquals(1, findInTexts("CH93 0076 2011 6238 5295 7", listOf(document), swiss).size)
        assertEquals(0, findInTexts("CH93 0076 2011 6238 5295 8", listOf(document), swiss).size)
    }

    @Test
    fun `words hyphenated at the end of a line are found, with and without a hyphen of their own`() {
        val document = document("Scan.pdf", id = 1)
        val texts = texts(
            1L to "Ihre Strom-\nrechnung per E- \r\n Mail von der Landesversicherungs-\nanstalt Baden-Württem-\nberg, " +
                "Kunden-\nnummer 47-\n11, Nord\u00ADsee"
        )

        listOf(
            "stromrechnung", "Strom-rechnung", "rechnung", "strom", "e-mail", "email", "landesversicherungsanstalt",
            "baden-württemberg", "kundennummer 47-11", "4711", "strom-", "nordsee"
        ).forEach { assertEquals(it, listOf(document), findInTexts(it, listOf(document), texts)) }
        listOf("strom--rechnung", "badenwürttemberg", "perE", "mail-von")
            .forEach { assertEquals(it, 0, findInTexts(it, listOf(document), texts).size) }
    }

    @Test
    fun `a hyphen within a line is part of the word, and a dash or a line without one joins nothing`() {
        val document = document("Scan.pdf", id = 1)
        val texts = texts(1L to "E-Mail Strom\nzähler Januar -\nMärz")

        assertEquals(1, findInTexts("e-mail", listOf(document), texts).size)
        listOf("email", "stromzähler", "januarmärz", "januar-märz")
            .forEach { assertEquals(it, 0, findInTexts(it, listOf(document), texts).size) }
    }

    @Test
    fun `numbers on two lines stay two numbers`() {
        val document = document("Scan.pdf", id = 1)
        val texts = texts(1L to "Menge 120\n240\nIBAN DE02 1203\n0000 1")

        listOf("2024", "120240").forEach { assertEquals(it, 0, findInTexts(it, listOf(document), texts).size) }
        // Typed in groups, a number is also found when it goes on in the next line.
        assertEquals(1, findInTexts("DE02 1203 0000", listOf(document), texts).size)
        // Also right before or after a single digit.
        assertEquals(1, findInTexts("DE02 1203 0000 1", listOf(document), texts).size)
        assertEquals(0, findInTexts("DE02 1203 0000 2", listOf(document), texts).size)
        assertEquals(1, findInTexts("1 234 567", listOf(document), texts(1L to "Nummer 1\r\n 234 567")).size)
        assertEquals("Nr. [1] 234 ab", passage("1 234", "Nr. 1\n234 ab").marked())
    }

    @Test
    fun `other numbers next to one typed with spaces do not matter, whatever the order`() {
        val document = document("2026-12-03 Rechnung.pdf", id = 1)
        val texts = texts(1L to "Kundennummer 12 345 8")

        listOf("2026 12 345 8", "12 345 8 2026", "12 345 8 rechnung 2026", "2026 kundennummer 12 345 8 12")
            .forEach { assertEquals(it, listOf(document), findInTexts(it, listOf(document), texts)) }
        listOf("2026 12 345 9", "12 345 7 2026").forEach { assertEquals(it, 0, findInTexts(it, listOf(document), texts).size) }
    }

    @Test
    fun `all filters and the order apply to matches in the text too`() {
        val june = LocalDate.of(2025, 6, 10)
        val b = document("B.pdf", id = 1, kind = "Rechnung", sender = "Muster", documentDate = june)
        val a = document("A.pdf", id = 2, kind = "Rechnung", sender = "Muster", documentDate = june)
        val others = listOf(
            document("C.pdf", id = 3, kind = "Rechnung", sender = "Muster", documentDate = june, folder = "Taxes"),
            document("D.pdf", id = 4, kind = "Brief", sender = "Muster", documentDate = june),
            document("E.pdf", id = 5, kind = "Rechnung", sender = "Other", documentDate = june),
            document("F.pdf", id = 6, kind = "Rechnung", sender = "Muster", documentDate = LocalDate.of(2025, 7, 1))
        )
        val texts = (1L..6L).associateWith { text("Kabel") }
        val filter = DocumentSearchFilter(
            query = "kabel",
            folderName = "Insurance",
            dateFilter = DocumentDateFilter(
                DocumentDateField.DOCUMENT_DATE, LocalDate.of(2025, 6, 1), LocalDate.of(2025, 7, 1)
            ),
            kinds = DetailFilter("Rechnung"),
            senders = DetailFilter("Muster")
        )

        val found = { order: DocumentSortOrder ->
            findInTexts(others + b + a, filter.copy(sortOrder = order), texts).map { it.document }
        }
        assertEquals(listOf(a, b), found(DocumentSortOrder.NAME_ASCENDING))
        assertEquals(listOf(b, a), found(DocumentSortOrder.NAME_DESCENDING))
    }

    @Test
    fun `the passage shows the text as it was read, with the match and its page`() {
        val passage = passage("router", "Seite eins", "Hallo,\nIhr neuer RÖUTER ist da.\nBis bald", "Router")

        assertEquals("Hallo, Ihr neuer [RÖUTER] ist da. Bis bald", passage.marked())
        assertEquals(2, passage.page)
    }

    @Test
    fun `the match is marked as it was read, however it was typed`() {
        val read = listOf(
            // Accents, also as characters of their own, before, in and right after the match.
            Triple("muller", "Für Herrn Müller, hier", "Für Herrn [Müller], hier"),
            Triple("müller", "Für Herrn Muller, hier", "Für Herrn [Muller], hier"),
            Triple("grun", "Fu\u0308r Gru\u0308n\u0301e", "Fu\u0308r [Gru\u0308n\u0301]e"),
            // Sharp s before, in and at the edges of the match.
            Triple("strasse", "Große Straße 5", "Große [Straße] 5"),
            Triple("straße", "Große Strasse 5", "Große [Strasse] 5"),
            Triple("mas", "Das Maß ist", "Das [Maß] ist"),
            Triple("sen", "Die Straßen hier", "Die Stra[ßen] hier"),
            // Spaces within a number, before and in the match.
            Triple("123456", "Nr. 98 76 Kunde 12 345  6 7 ab", "Nr. 98 76 Kunde [12 345 6] 7 ab"),
            Triple("12 345 6", "am 12 Mai, Kunde 123456 ab", "am 12 Mai, Kunde [123456] ab"),
            Triple("12 345 6", "am 12 Mai, Kunde 12 3456 ab", "am 12 Mai, Kunde [12 3456] ab"),
            Triple("DE02 1203", "IBAN DE02\u00A01203 00", "IBAN [DE02 1203] 00"),
            // A line end within a number that was typed in groups.
            Triple("DE02 1203", "IBAN DE02\n1203 00", "IBAN [DE02] 1203 00"),
            // Hyphens at the end of a line.
            Triple("stromrechnung", "E-\nMail zur Strom-\nrechnung vom", "E- Mail zur [Strom- rechnung] vom"),
            Triple("strom-rechnung", "Ihre Strom- \r\n rechnung vom", "Ihre [Strom- rechnung] vom"),
            Triple("rechnung", "Ihre Strom-\nrechnung vom", "Ihre Strom- [rechnung] vom"),
            Triple("strom", "Ihre Strom-\nrechnung vom", "Ihre [Strom]- rechnung vom"),
            Triple("strom-", "Ihre Strom-\nrechnung vom", "Ihre [Strom-] rechnung vom"),
            Triple("-rechnung", "Ihre Strom-\nrechnung vom", "Ihre Strom[- rechnung] vom"),
            Triple("nordsee", "Die Nord\u00ADsee ruft", "Die [Nord\u00ADsee] ruft")
        )

        read.forEach { (query, text, expected) -> assertEquals("$query in $text", expected, passage(query, text).marked()) }
    }

    @Test
    fun `the passage is the first place of the first word that no other field has`() {
        val document = document("Vertrag.pdf", id = 1, folder = "Kabel", kind = "Brief", sender = "Muster")
        val texts = mapOf(1L to text("Vertrag Kabel Brief Muster", "Telefon", "Router A", "Router B Telefon"))
        fun find(query: String) = findInTexts(listOf(document), DocumentSearchFilter(query), texts).single().passage

        assertEquals("[Router] A", find("vertrag kabel brief muster router telefon").marked())
        assertEquals(3, find("vertrag kabel brief muster router telefon").page)
        assertEquals("[Telefon]", find("telefon router vertrag").marked())
        assertEquals("Seite [5]", passage("5 router", "Seite 5", "Router").marked())
        assertEquals("Seite 57, Nr. [5] ab", passage("scan 5", "Seite 57, Nr. 5 ab").marked())
    }

    @Test
    fun `a long page is cut between words, close before the match`() {
        val words = "Lorem ipsum dolor sit amet ".repeat(20)

        assertEquals(
            "…dolor sit amet [Kabel]" + " Lorem ipsum dolor sit amet".repeat(3) + " Lorem ipsum dolor…",
            passage("kabel", "${words}Kabel $words").marked()
        )
        // No space to cut at. A character of two parts stays whole.
        assertEquals(
            "…" + "a".repeat(19) + "[kabel]x" + "\uD83D\uDE00".repeat(49) + "…",
            passage("kabel", "a".repeat(30) + "u\u0308" + "a".repeat(19) + "kabelx" + "\uD83D\uDE00".repeat(80)).marked()
        )
    }

    private fun passage(query: String, vararg pages: String): Passage = findInTexts(
        listOf(document("Scan.pdf", id = 1)), DocumentSearchFilter(query), mapOf(1L to text(*pages))
    ).single().passage

    private fun Passage.marked() =
        text.substring(0, match.first) + "[" + text.substring(match) + "]" + text.substring(match.last + 1)

    private fun text(vararg pages: String) =
        DocumentText(pages.mapIndexed { index, page -> TextPage(index + 1, SearchableText(page)) })

    private fun texts(vararg texts: Pair<Long, String>) = texts.associate { (id, page) -> id to text(page) }

    private fun findInTexts(query: String, documents: List<ArchiveDocument>, texts: Map<Long, DocumentText>) =
        findInTexts(documents, DocumentSearchFilter(query = query), texts).map { it.document }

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
        sender: String? = null,
        id: Long? = null
    ) = ArchiveDocument(
        name = name,
        uri = mock(Uri::class.java),
        lastModified = 1L,
        folderName = folder,
        metadataId = id,
        documentDate = documentDate,
        kind = kind,
        sender = sender,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}
