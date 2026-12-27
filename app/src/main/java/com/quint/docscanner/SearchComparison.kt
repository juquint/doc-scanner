package com.quint.docscanner

import java.text.Normalizer

/** Unlike `\s` alone, also spaces that forbid a line break. */
private val SPACES = Regex("""[\s\p{Z}]+""")

/** In a folded text, where a word is broken at the end of a line. Other line breaks become spaces there. */
private const val BREAK = '\n'

private const val HYPHENS = "-\u2010\u00AD"

/** One word that a search asks for. */
class SearchWord private constructor(
    internal val folded: String,
    /** What to look for in the text of a document, or null for a character that almost every text contains. */
    internal val inText: String?
) {
    companion object {
        /** The words of what the user typed. All of them have to occur, in any order. */
        fun wordsOf(query: String): List<SearchWord> {
            val typed = query.split(SPACES).filter { folded(it).isNotEmpty() }
            return typed.mapIndexed { index, word ->
                val folded = folded(word)
                val inText = if (word.length > 1 && folded.length > 1) folded else numberAround(typed, index)?.let(::folded)
                SearchWord(folded, inText)
            }
        }

        /** The whole number if [words] has a single digit at [index] that belongs to one typed with spaces. */
        private fun numberAround(words: List<String>, index: Int): String? {
            if (words[index].singleOrNull()?.isDigit() != true) return null
            var first = index
            while (first > 0 && words[first - 1].last().isDigit() && words[first].first().isDigit()) first--
            var last = index
            while (last < words.lastIndex && words[last].last().isDigit() && words[last + 1].first().isDigit()) last++
            return if (first == last) null else words.subList(first, last + 1).joinToString("")
        }
    }
}

/**
 * A text to search in. It decides what counts as the same: case, accents and spaces within numbers do
 * not matter, "ß" is "ss", and a word broken at the end of a line is whole, with and without the
 * hyphen. Creating it reads the whole [text], looking for a word in it is cheap.
 */
class SearchableText(text: String) {
    private val folded = folded(text)
    private val hasBreaks = BREAK in folded

    /** Whether [word] occurs, also as part of a longer one. */
    operator fun contains(word: SearchWord): Boolean = contains(word.folded)

    internal fun contains(foldedWord: String): Boolean {
        if (!hasBreaks) return foldedWord in folded
        val first = foldedWord.first()
        for (start in folded.indices) {
            val char = folded[start]
            if ((char == first || char == BREAK) && hasAt(start, foldedWord)) return true
        }
        return false
    }

    /** Whether [word] begins at [start]. A break in it may stand for a hyphen of the word or for nothing. */
    private fun hasAt(start: Int, word: String): Boolean {
        var position = start
        for (char in word) {
            if (position < folded.length && folded[position] == BREAK && char != '-') position++
            if (position == folded.length) return false
            val found = folded[position++]
            if (found != char && !(found == BREAK && char == '-')) return false
        }
        return true
    }
}

/** What the app has read from the [pages] of a document. */
class DocumentText(private val pages: List<SearchableText>) {
    /** Whether [word] occurs on any page. A single character never does. */
    operator fun contains(word: SearchWord): Boolean {
        val wanted = word.inText ?: return false
        return pages.any { it.contains(wanted) }
    }
}

/**
 * A number typed with spaces becomes several words. Each of them occurs in the number without spaces,
 * so only the searched text has to drop them. Numbers on two lines stay apart: they are mostly those of
 * a table, and joined they would contain others that nobody has written.
 */
private fun folded(text: String): String = buildString(text.length) {
    var index = 0
    while (index < text.length) {
        val char = text[index]
        val next = if (char.isWhitespace() || char in HYPHENS) text.indexAfterSpaces(index + 1) else index + 1
        val isLineEnd = next > index + 1 && text.hasLineBreak(index, next)
        when {
            char in HYPHENS && isLineEnd && lastOrNull()?.isLetterOrDigit() == true &&
                text.getOrNull(next)?.isLetterOrDigit() == true -> {
                append(BREAK)
                index = next
                continue
            }
            // Never visible within a line.
            char == '\u00AD' -> Unit
            char in '!'..'~' -> append(char.lowercaseChar())
            char.isWhitespace() -> {
                val isWithinNumber = lastOrNull()?.isDigit() == true && text.getOrNull(next)?.isDigit() == true
                if (!isWithinNumber || text.hasLineBreak(index, next)) append(' ')
                index = next
                continue
            }
            else -> Normalizer.normalize(char.toString(), Normalizer.Form.NFD).forEach(::appendFolded)
        }
        index++
    }
}

private fun StringBuilder.appendFolded(char: Char) {
    if (char.category == CharCategory.NON_SPACING_MARK) return
    // Upper case first makes the Turkish ı an "i".
    when (val lower = char.uppercaseChar().lowercaseChar()) {
        'ß' -> append("ss")
        else -> append(lower)
    }
}

private fun String.indexAfterSpaces(start: Int): Int {
    var index = start
    while (index < length && this[index].isWhitespace()) index++
    return index
}

private fun String.hasLineBreak(start: Int, end: Int): Boolean =
    (start until end).any { this[it] == '\n' || this[it] == '\r' }
