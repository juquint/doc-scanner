package com.quint.docscanner

import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.recognition.RECOGNIZED_KINDS
import java.text.Collator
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

    /**
     * The spelling to store when the user has changed a field [from] what it showed [to] their input.
     * If they changed only the case, they corrected it, and theirs counts. Otherwise as [spellingOf].
     */
    fun spellingAfterChange(from: String, to: String): String =
        if (to.trim().equals(from.trim(), ignoreCase = true)) to else spellingOf(to)

    companion object {
        /** The fixed list and every kind in use. */
        fun ofKinds(documents: List<ArchiveDocument>) =
            of(RECOGNIZED_KINDS + documents.mapNotNull { it.kind })

        /** Every sender in use and those in [learned]. */
        fun ofSenders(documents: List<ArchiveDocument>, learned: List<LearnedSender>) =
            of(documents.mapNotNull { it.sender } + learned.map { it.name })

        /** Of spellings that differ only in case, the first of [names] counts. */
        private fun of(names: List<String>) = DetailSelection(
            names.distinctBy { it.lowercase(Locale.ROOT) }.sortedWith(ALPHABETICAL)
        )
    }
}
