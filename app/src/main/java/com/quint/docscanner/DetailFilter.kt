package com.quint.docscanner

import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.withoutForbiddenCharacters
import com.quint.docscanner.recognition.Kind
import com.quint.docscanner.recognition.kindShownIn
import com.quint.docscanner.recognition.kindToStore

/**
 * The kinds or senders to show, kinds as [kindToStore] returns them, because earlier versions stored
 * other terms too. Null stands for documents without one. Without any [values], the filter lets every
 * document through. Case never matters. `assets/backup-page.html` has the same filters: change both.
 */
data class DetailFilter(val values: List<String?> = emptyList()) {
    constructor(vararg values: String?) : this(values.toList())

    private val keys = values.map(::keyOf).toSet()

    val isActive: Boolean get() = values.isNotEmpty()

    fun contains(value: String?): Boolean = keyOf(value) in keys

    fun matches(value: String?): Boolean = !isActive || contains(value)

    fun toggled(value: String?) = DetailFilter(
        if (contains(value)) values.filter { keyOf(it) != keyOf(value) } else values + value
    )
}

/** An entry of a filter: a kind or sender, how it is [shown], and the [count] of documents that have it. */
data class DetailOption(val value: String?, val count: Int, val shown: String? = value)

/**
 * What a filter offers: every one of the documents' [details] in alphabetical order, after the entry
 * for documents without one. What is [chosen] stays, even if no document has it any more.
 */
fun detailOptions(details: List<String?>, chosen: DetailFilter, spelling: DetailSelection): List<DetailOption> {
    val counts = details.groupingBy(::keyOf).eachCount()
    return (details + chosen.values).distinctBy(::keyOf)
        .map { DetailOption(it, counts[keyOf(it)] ?: 0, shown = it?.let(spelling::spellingOf)) }
        .sortedWith(compareBy<DetailOption> { it.value != null }.thenBy(ALPHABETICAL) { it.shown.orEmpty() })
}

/** The kind as shown in [language] and the sender, as far as the name does not already say them, in any language. */
fun ArchiveDocument.detailsMissingInName(language: TextLanguage): List<String> {
    val shownName = name.removeSuffix(".pdf").withWholeUmlauts().withSpacesBetweenWords()
    fun isInName(detail: String): Boolean {
        val term = detail.withWholeUmlauts()
        // The suggested name has them without the characters that file names cannot contain.
        return listOf(term, term.withoutForbiddenCharacters()).any { shownName.containsTerm(it.withSpacesBetweenWords()) }
    }
    return listOfNotNull(
        kind?.takeUnless { Kind.termsFor(it).any(::isInName) }?.let { kindShownIn(language, it) },
        sender?.takeUnless(::isInName)
    )
}

/** Names of downloaded files often have "_" or "-" between the words. */
internal fun String.withSpacesBetweenWords() = replace('_', ' ').replace('-', ' ')

/** Whether [term] occurs, but not as part of a longer word. */
private fun String.containsTerm(term: String): Boolean =
    term.isNotEmpty() && generateSequence(indexOf(term, ignoreCase = true)) { indexOf(term, it + 1, ignoreCase = true) }
        .takeWhile { it >= 0 }
        .any { start ->
            getOrNull(start - 1)?.isLetterOrDigit() != true &&
                getOrNull(start + term.length)?.isLetterOrDigit() != true
        }

private fun keyOf(value: String?): String? = value?.let(::withoutCase)
