package com.quint.docscanner

import com.quint.docscanner.data.ArchiveDocument

/** A document that the search finds only with its text, and where. */
data class TextMatch(val document: ArchiveDocument, val passage: Passage)

/**
 * A short piece of a page around the [match], as the app has read it but without its line breaks.
 * [match] is the place in [text], [page] counts from 1.
 */
data class Passage(val text: String, val match: IntRange, val page: Int)

/** Little enough that the match begins on the first or second line of a narrow screen. */
private const val LENGTH_BEFORE = 20

/** Enough for two lines on a wide screen. */
private const val LENGTH_AFTER = 100

internal fun passageAround(place: IntRange, page: TextPage): Passage {
    val text = page.text.text
    val before = text.startOfPassage(place.first).let { start ->
        (if (start > 0) "…" else "") + text.substring(start, place.first).withoutLineBreaks().trimStart()
    }
    val match = text.substring(place).withoutLineBreaks()
    val after = text.endOfPassage(place.last + 1).let { end ->
        text.substring(place.last + 1, end).withoutLineBreaks().trimEnd() + (if (end < text.length) "…" else "")
    }
    return Passage(before + match + after, before.length until before.length + match.length, page.number)
}

private fun String.startOfPassage(matchStart: Int): Int {
    val earliest = matchStart - LENGTH_BEFORE
    if (earliest <= 0) return 0
    // From the character before, so that a word that begins right here stays whole.
    val space = (earliest - 1 until matchStart).firstOrNull { this[it].isWhitespace() }
    return space?.plus(1) ?: (earliest..matchStart).first { it == matchStart || !isWithinCharacter(it) }
}

private fun String.endOfPassage(matchEnd: Int): Int {
    val latest = matchEnd + LENGTH_AFTER
    if (latest >= length) return length
    val space = (latest downTo matchEnd).firstOrNull { this[it].isWhitespace() }
    return space ?: (latest downTo matchEnd).first { it == matchEnd || !isWithinCharacter(it) }
}

/** Whether a cut at [index] would take an accent from its letter or divide an emoji. */
private fun String.isWithinCharacter(index: Int): Boolean =
    this[index].isLowSurrogate() || this[index].category == CharCategory.NON_SPACING_MARK

private fun String.withoutLineBreaks(): String = replace(SPACES, " ")
