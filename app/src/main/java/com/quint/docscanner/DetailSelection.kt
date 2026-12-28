package com.quint.docscanner

import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.recognition.Kind
import com.quint.docscanner.recognition.RECOGNIZED_KINDS
import java.text.Collator
import java.util.Locale

/** The order of kinds and senders in every list, also in `assets/backup-page.html`. English sorts umlauts the same way as German. */
val ALPHABETICAL: Comparator<Any> = Collator.getInstance(Locale.GERMAN)

/**
 * The same for spellings that differ only in case. Unlike `lowercase`, it agrees with
 * `equals(ignoreCase = true)` on every letter, also on the Turkish ı and İ. `keyOf` in
 * `assets/backup-page.html` does the same.
 */
fun withoutCase(text: String): String =
    String(CharArray(text.length) { text[it].uppercaseChar().lowercaseChar() })

/** What the field for a kind or a sender offers: [entries] in alphabetical order, each only once. */
class DetailSelection private constructor(private val options: List<Option>) {
    /** [stored] is what a document gets, [shown] what the user sees. Only a kind of the fixed list has a [kind]. */
    private class Option(val stored: String, val shown: String = stored, val kind: Kind? = null) {
        val terms: List<String> get() = kind?.terms ?: listOf(stored)
    }

    val entries: List<String> = options.map { it.shown }

    fun narrowedTo(input: String): List<String> =
        options.filter { option -> option.terms.any { it.contains(input.trim(), ignoreCase = true) } }.map { it.shown }

    /** The entry that [input] names apart from case and spaces around it, or as in [Kind.of]. Otherwise [input] as it is. */
    fun spellingOf(input: String): String = optionFor(input)?.shown ?: input

    /**
     * What to store when the user has changed a field [from] what it showed [to] their input. If they
     * changed only the case, they corrected it, and theirs counts. Otherwise, the entry that [to] names
     * counts. A kind of the fixed list always gets its German term, whatever is shown or entered.
     */
    fun toStoreAfterChange(from: String, to: String): String {
        val option = optionFor(to)
        val isCorrection = withoutCase(to.trim()) == withoutCase(from.trim())
        return if (option == null || isCorrection && option.kind == null) to else option.stored
    }

    private fun optionFor(input: String): Option? {
        val kind = Kind.of(input)
        val term = withoutCase(input.trim())
        return options.firstOrNull { if (it.kind != null) it.kind == kind else withoutCase(it.stored) == term }
    }

    companion object {
        /** The fixed list and every kind in use, as shown in [language]. */
        fun ofKinds(documents: List<ArchiveDocument>, language: TextLanguage): DetailSelection {
            val ownKinds = documents.mapNotNull { it.kind }.filter { Kind.of(it) == null }
            return of(
                RECOGNIZED_KINDS.map { Option(it.german, it.termIn(language), it) } +
                    ownKinds.map { Option(it) }
            )
        }

        /**
         * Every sender in use and those in [learned]. The learned ones come first, or an older document
         * could undo a spelling that the user has corrected since.
         */
        fun ofSenders(documents: List<ArchiveDocument>, learned: List<LearnedSender>) =
            of((learned.map { it.name } + documents.mapNotNull { it.sender }).map { Option(it) })

        /** Of spellings that differ only in case, the first of [options] counts. */
        private fun of(options: List<Option>) = DetailSelection(
            options.distinctBy { withoutCase(it.stored) }.sortedWith(compareBy(ALPHABETICAL) { it.shown })
        )
    }
}
