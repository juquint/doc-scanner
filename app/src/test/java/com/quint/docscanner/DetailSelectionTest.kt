package com.quint.docscanner

import android.net.Uri
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.LearnedSender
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

    private fun edit(
        kind: String,
        sender: String,
        others: List<ArchiveDocument> = emptyList(),
        learned: String? = null
    ) = ArchiveUiState(
        documents = listOf(edited) + others,
        learnedSenders = listOfNotNull(learned?.let { LearnedSender(1, it, emptyList()) })
    ).editedDetails(edited, DocumentDetails.fromFields(date, kind, sender))

    private fun document(kind: String, sender: String) =
        ArchiveDocument("Letter.pdf", mock(Uri::class.java), 1L, kind = kind, sender = sender)
}
