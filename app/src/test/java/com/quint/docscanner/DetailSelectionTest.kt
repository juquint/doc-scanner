package com.quint.docscanner

import android.net.Uri
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.recognition.kindShownIn
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import java.time.LocalDate

class DetailSelectionTest {
    private val date = LocalDate.of(2026, 12, 3)
    private val edited = document(kind = "spendenbrief", sender = "vodafone")

    @Test
    fun `edited details take the spelling of other documents and learned senders`() {
        val others = listOf(document(kind = "Bauplan", sender = "Musterfunk"))

        assertEquals(DocumentDetails(date, "Bauplan", "Musterfunk"), edit("BAUPLAN", " musterFUNK ", others))
        assertEquals(DocumentDetails(date, "Rechnung", "Muster Shop"), edit("rechnung", "muster shop", learned = "Muster Shop"))
        assertEquals(DocumentDetails(date, "Ratenplan", "Stadtwerke"), edit(" Ratenplan ", "Stadtwerke", others))
    }

    @Test
    fun `a spelling that only the edited document has can be corrected`() {
        // The app has learned it from this very document.
        assertEquals(DocumentDetails(date, "Spendenbrief", "Vodafone"), edit("Spendenbrief", "Vodafone", learned = "vodafone"))
    }

    @Test
    fun `a wrong case that several documents share can be corrected`() {
        val others = listOf(document(kind = "spendenbrief", sender = "vodafone"))

        assertEquals(
            DocumentDetails(date, "Spendenbrief", "Vodafone"),
            edit(" Spendenbrief", "Vodafone ", others, learned = "vodafone")
        )
        assertEquals(DocumentDetails(date, "SPENDENBRIEF", "VODAFONE"), edit("SPENDENBRIEF", "VODAFONE", others))
    }

    @Test
    fun `a learned sender's spelling counts before that of a document`() {
        val others = listOf(document(kind = "Bauplan", sender = "musterfunk"))

        assertEquals(
            DocumentDetails(date, "Bauplan", "Musterfunk"),
            edit("Bauplan", "MUSTERFUNK", others, learned = "Musterfunk")
        )
        // Correcting only the case still counts for the edited document.
        assertEquals(
            DocumentDetails(date, "Bauplan", "VODAFONE"),
            edit("Bauplan", "VODAFONE", others, learned = "Vodafone")
        )
    }

    @Test
    fun `what was left alone stays as it is, however it is spelled elsewhere`() {
        val others = listOf(document(kind = "Spendenbrief", sender = "VODAFONE"))

        assertEquals(DocumentDetails(date, "spendenbrief", "vodafone"), edit("spendenbrief", "vodafone", others, "Vodafone"))
        assertEquals(DocumentDetails(date, "spendenbrief", null), edit("spendenbrief", "", others))
        assertEquals(DocumentDetails(date, null, null), edit("", "", others))
    }

    @Test
    fun `a kind entered in either language and any case is stored in German`() {
        listOf("Invoice", "invoice ", "Rechnung", "RECHNUNG").forEach {
            assertEquals(it, "Rechnung", edit(it, "vodafone").kind)
        }
        assertEquals("Invoice copy", edit("Invoice copy", "vodafone").kind)
        assertEquals("Gutschrift", edit("credit\u00A0note", "vodafone").kind)
    }

    @Test
    fun `changing only the case of a kind of the list corrects nothing`() {
        val kinds = DetailSelection.ofKinds(emptyList(), TextLanguage.ENGLISH)

        assertEquals("Rechnung", kinds.toStoreAfterChange(from = "Invoice", to = "INVOICE"))
        assertEquals("Rechnung", kinds.toStoreAfterChange(from = "Invoice", to = "Invoice"))
    }

    @Test
    fun `a stored kind of the list stays as it is while other details change`() {
        listOf("Rechnung", "RECHNUNG", "Invoice").forEach { stored ->
            TextLanguage.entries.forEach { language ->
                val document = document(kind = stored, sender = "Vodafone")
                val shown = kindShownIn(language, stored)
                val entered = DocumentDetails.fromFields(date, shown, "Musterfunk")

                assertEquals(
                    DocumentDetails(date, stored, "Musterfunk"),
                    ArchiveUiState(documents = listOf(document)).editedDetails(document, entered, language)
                )
            }
        }
    }

    @Test
    fun `the selection is in the language of the app and is narrowed by either term`() {
        val documents = listOf(document(kind = "Invoice", sender = "A"), document(kind = "Übergabeprotokoll", sender = "B"))
        val german = DetailSelection.ofKinds(documents, TextLanguage.GERMAN)
        val english = DetailSelection.ofKinds(documents, TextLanguage.ENGLISH)

        assertEquals(listOf("Abrechnung", "Angebot"), german.entries.take(2))
        assertEquals(listOf("Account statement", "Certificate"), english.entries.take(2))
        listOf(german, english).forEach {
            assertEquals(29, it.entries.size)
            assertEquals(listOf("Übergabeprotokoll"), it.narrowedTo("überg"))
        }
        assertEquals(listOf("Contract", "Employment contract", "Rental agreement"), english.narrowedTo("vertrag"))
        assertEquals(listOf("Contract", "Employment contract"), english.narrowedTo("Contract"))
        assertEquals(listOf("Beitragsrechnung", "Rechnung"), german.narrowedTo("Invoi"))
        assertEquals("Invoice", english.spellingOf("rechnung"))
    }

    private fun edit(
        kind: String,
        sender: String,
        others: List<ArchiveDocument> = emptyList(),
        learned: String? = null
    ) = ArchiveUiState(
        documents = listOf(edited) + others,
        learnedSenders = listOfNotNull(learned?.let { LearnedSender(1, it, emptyList()) })
    ).editedDetails(edited, DocumentDetails.fromFields(date, kind, sender), TextLanguage.GERMAN)

    private fun document(kind: String, sender: String) =
        ArchiveDocument("Letter.pdf", mock(Uri::class.java), 1L, kind = kind, sender = sender)
}
