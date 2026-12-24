package com.quint.docscanner

import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.recognition.RECOGNIZED_KINDS
import java.text.Collator
import java.time.LocalDate
import java.util.Locale

/** The order of kinds and senders in every list. Kinds are German, and English sorts umlauts the same way. */
val ALPHABETICAL: Comparator<Any> = Collator.getInstance(Locale.GERMAN)

/** What the field for a kind or a sender offers: [entries] in alphabetical order, each only once. */
class DetailSelection private constructor(val entries: List<String>) {
    fun narrowedTo(input: String): List<String> =
        entries.filter { it.contains(input.trim(), ignoreCase = true) }

    /** The entry that [input] matches apart from case and spaces around it, or [input] as it is. */
    fun spellingOf(input: String): String =
        entries.firstOrNull { it.equals(input.trim(), ignoreCase = true) } ?: input

    companion object {
        /** The fixed list and every kind in use. */
        fun ofKinds(documents: List<ArchiveDocument>) =
            of(RECOGNIZED_KINDS + documents.mapNotNull { it.kind })

        /** Every sender in use and those in [learned]. */
        fun ofSenders(documents: List<ArchiveDocument>, learned: List<LearnedSender>) =
            of(documents.mapNotNull { it.sender } + learned.map { it.name })

        /**
         * What to store when the user has edited [document] and its fields now say [kind] and [sender].
         * They take the spelling of an existing entry, but what the user left alone stays as it is.
         */
        fun editedDetails(
            document: ArchiveDocument,
            date: LocalDate?,
            kind: String,
            sender: String,
            documents: List<ArchiveDocument>,
            learned: List<LearnedSender>
        ): DocumentDetails {
            // Not the spelling of this document itself, or it could never be corrected. The app has
            // often learned that one from this very document.
            val others = documents.filter { it.uri != document.uri }
            val otherLearned = learned.filter { it.name != document.sender }
            return DocumentDetails.fromFields(
                date,
                if (kind == document.kind.orEmpty()) kind else ofKinds(others).spellingOf(kind),
                if (sender == document.sender.orEmpty()) sender
                else ofSenders(others, otherLearned).spellingOf(sender)
            )
        }

        /** Of spellings that differ only in case, the first of [names] counts. */
        private fun of(names: List<String>) = DetailSelection(
            names.distinctBy { it.lowercase(Locale.ROOT) }.sortedWith(ALPHABETICAL)
        )
    }
}
