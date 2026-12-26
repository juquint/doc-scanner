package com.quint.docscanner

import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.withoutForbiddenCharacters

/**
 * The kinds or senders to show. Null stands for documents without one. Without any [values], the
 * filter lets every document through. Case never matters.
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

/** An entry of a filter: a kind or sender and the [count] of documents that have it. */
data class DetailOption(val value: String?, val count: Int)

/**
 * What a filter offers: every one of the documents' [details] in alphabetical order, after the entry
 * for documents without one. What is [chosen] stays, even if no document has it any more.
 */
fun detailOptions(details: List<String?>, chosen: DetailFilter, spelling: DetailSelection): List<DetailOption> {
    val counts = details.groupingBy(::keyOf).eachCount()
    return (details + chosen.values).distinctBy(::keyOf)
        .map { DetailOption(it?.let(spelling::spellingOf), counts[keyOf(it)] ?: 0) }
        .sortedWith(compareBy<DetailOption> { it.value != null }.thenBy(ALPHABETICAL) { it.value.orEmpty() })
}

/** The kind and the sender, as far as the name does not already say them. */
fun ArchiveDocument.detailsMissingInName(): List<String> {
    val shownName = name.removeSuffix(".pdf").withWholeUmlauts()
    return listOfNotNull(kind, sender).filterNot { detail ->
        val term = detail.withWholeUmlauts()
        // The suggested name has them without the characters that file names cannot contain.
        shownName.containsTerm(term) || shownName.containsTerm(term.withoutForbiddenCharacters())
    }
}

/** Whether [term] occurs, but not as part of a longer word. */
private fun String.containsTerm(term: String): Boolean =
    term.isNotEmpty() && generateSequence(indexOf(term, ignoreCase = true)) { indexOf(term, it + 1, ignoreCase = true) }
        .takeWhile { it >= 0 }
        .any { start ->
            getOrNull(start - 1)?.isLetterOrDigit() != true &&
                getOrNull(start + term.length)?.isLetterOrDigit() != true
        }

private fun keyOf(value: String?): String? = value?.let(::withoutCase)
