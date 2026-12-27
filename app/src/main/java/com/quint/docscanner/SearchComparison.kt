package com.quint.docscanner

import java.text.Normalizer

/** Unlike `\s` alone, also spaces that forbid a line break. */
internal val SPACES = Regex("""[\s\p{Z}]+""")

/** In a folded text, where a word is broken at the end of a line. Other line breaks become spaces there. */
private const val BREAK = '\n'

private const val HYPHENS = "-\u2010\u00AD"

/** One word that a search asks for. */
class SearchWord private constructor(
    internal val folded: String,
    /**
     * What to look for in the text of a document, of which one is enough. Almost every text contains a
     * single character, so a digit is only looked for together with a number typed next to it, and
     * nothing for any other one.
     */
    internal val inText: List<String>,
    /** The whole number if this is a part of one typed with spaces. The text need not contain it. */
    internal val number: String?
) {
    companion object {
        /** The words of what the user typed. All of them have to occur, in any order. */
        fun wordsOf(query: String): List<SearchWord> {
            val typed = query.split(SPACES).filter { folded(it).isNotEmpty() }
            return typed.mapIndexed { index, word ->
                val folded = folded(word)
                val inText = if (word.length > 1 && folded.length > 1) listOf(folded) else withNeighbours(typed, index)
                SearchWord(folded, inText, numberAround(typed, index)?.let(::folded))
            }
        }

        /** The word at [index] with the number before or after it, on one line or on two. */
        private fun withNeighbours(words: List<String>, index: Int): List<String> =
            listOf(index - 1, index).filter { words.isOneNumber(it) }.flatMap { first ->
                listOf("", " ").map { folded(words[first]) + it + folded(words[first + 1]) }
            }

        /** The whole number if the word at [index] is a part of one typed with spaces. */
        private fun numberAround(words: List<String>, index: Int): String? {
            var first = index
            while (words.isOneNumber(first - 1)) first--
            var last = index
            while (words.isOneNumber(last)) last++
            return if (first == last) null else words.subList(first, last + 1).joinToString("")
        }

        /** Whether the word at [index] and the next one may be parts of one number. */
        private fun List<String>.isOneNumber(index: Int): Boolean =
            index in 0 until lastIndex && this[index].last().isDigit() && this[index + 1].first().isDigit()
    }
}

/**
 * A text to search in. It decides what counts as the same: case, accents and spaces within numbers do
 * not matter, "ß" is "ss", and a word broken at the end of a line is whole, with and without the
 * hyphen. Creating it reads the whole [text], looking for a word in it is cheap.
 */
class SearchableText(val text: String) {
    private val folded = FoldedText(text)
    private val hasBreaks = BREAK in folded.chars

    /** Whether [word] occurs, also as part of a longer one. */
    operator fun contains(word: SearchWord): Boolean = find(word.folded) != null

    /** Where [foldedWord] occurs first in [text]. Null if it does not. */
    internal fun find(foldedWord: String): IntRange? {
        if (!hasBreaks) {
            val start = folded.chars.indexOf(foldedWord)
            return if (start < 0) null else originOf(start, start + foldedWord.length)
        }
        val first = foldedWord.first()
        for (start in folded.chars.indices) {
            val char = folded.chars[start]
            if (char == first || (char == BREAK && first == '-')) {
                val end = endOf(foldedWord, start)
                if (end != null) return originOf(start, end)
            }
        }
        return null
    }

    /** Where [word] ends if it begins at [start]. A break in it may stand for a hyphen of the word or for nothing. */
    private fun endOf(word: String, start: Int): Int? {
        val chars = folded.chars
        var position = start
        for (char in word) {
            if (position < chars.length && chars[position] == BREAK && char != '-') position++
            if (position == chars.length) return null
            val found = chars[position++]
            if (found != char && !(found == BREAK && char == '-')) return null
        }
        return position
    }

    private fun originOf(start: Int, end: Int): IntRange {
        var last = folded.originOf(end - 1)
        // Accents that are characters of their own belong to the letter before them.
        while (last < text.lastIndex && text[last + 1].category == CharCategory.NON_SPACING_MARK) last++
        return folded.originOf(start)..last
    }
}

/** A page of a document as the app has read it. [number] counts from 1. */
class TextPage(val number: Int, val text: SearchableText)

/** What the app has read from a document. [pages] are in the order of their numbers. */
class DocumentText(private val pages: List<TextPage>) {
    /** The first place of the first of [words]. Null if one of them is missing, or if there are none. */
    fun find(words: List<SearchWord>): Passage? {
        if (words.isEmpty() || words.any { placeOf(it.inText) == null }) return null
        // Who types a number with spaces looks for the whole of it.
        val (page, place) = with(words.first()) { placeOf(listOfNotNull(number)) ?: placeOf(inText) } ?: return null
        return passageAround(place, page)
    }

    /** The first page with one of [foldedWords], and where it is there. */
    private fun placeOf(foldedWords: List<String>): Pair<TextPage, IntRange>? = pages.firstNotNullOfOrNull { page ->
        foldedWords.firstNotNullOfOrNull { page.text.find(it) }?.let { page to it }
    }
}

private fun folded(text: String): String = FoldedText(text).chars

/**
 * A number typed with spaces becomes several words. Each of them occurs in the number without spaces,
 * so only the searched text has to drop them. Numbers on two lines stay apart, with a space between them:
 * they are mostly those of a table, and joined they would contain others that nobody has written.
 */
private class FoldedText(text: String) {
    val chars: String

    /**
     * Pairs of a position in [chars] and how much further the same character is in the text, from there
     * on. Most texts need few or none, so all of them can stay in memory.
     */
    private val shifts: IntArray

    init {
        val folding = Folding(text.length)
        folding.append(text)
        chars = folding.chars.toString()
        shifts = folding.shifts?.toIntArray() ?: NO_SHIFTS
    }

    /** Where in the text the character at [position] comes from. */
    fun originOf(position: Int): Int {
        var shift = 0
        for (index in shifts.indices step 2) {
            if (shifts[index] > position) break
            shift = shifts[index + 1]
        }
        return position + shift
    }

    private companion object {
        val NO_SHIFTS = IntArray(0)
    }
}

private class Folding(length: Int) {
    val chars = StringBuilder(length)
    var shifts: MutableList<Int>? = null
        private set
    private var shift = 0

    fun append(text: String) {
        var index = 0
        while (index < text.length) {
            val char = text[index]
            val next = if (char.isWhitespace() || char in HYPHENS) text.indexAfterSpaces(index + 1) else index + 1
            val isLineEnd = next > index + 1 && text.hasLineBreak(index, next)
            when {
                char in HYPHENS && isLineEnd && chars.lastOrNull()?.isLetterOrDigit() == true &&
                    text.getOrNull(next)?.isLetterOrDigit() == true -> {
                    append(BREAK, index)
                    index = next
                    continue
                }
                // Never visible within a line.
                char == '\u00AD' -> Unit
                char in '!'..'~' -> append(char.lowercaseChar(), index)
                char.isWhitespace() -> {
                    val isWithinNumber = chars.lastOrNull()?.isDigit() == true && text.getOrNull(next)?.isDigit() == true
                    if (!isWithinNumber || text.hasLineBreak(index, next)) append(' ', index)
                    index = next
                    continue
                }
                else -> Normalizer.normalize(char.toString(), Normalizer.Form.NFD).forEach { appendFolded(it, index) }
            }
            index++
        }
    }

    private fun appendFolded(char: Char, origin: Int) {
        if (char.category == CharCategory.NON_SPACING_MARK) return
        // Upper case first makes the Turkish ı an "i".
        when (val lower = char.uppercaseChar().lowercaseChar()) {
            'ß' -> repeat(2) { append('s', origin) }
            else -> append(lower, origin)
        }
    }

    private fun append(char: Char, origin: Int) {
        if (origin - chars.length != shift) {
            shift = origin - chars.length
            val shifts = shifts ?: mutableListOf<Int>().also { shifts = it }
            shifts += chars.length
            shifts += shift
        }
        chars.append(char)
    }
}

private fun String.indexAfterSpaces(start: Int): Int {
    var index = start
    while (index < length && this[index].isWhitespace()) index++
    return index
}

private fun String.hasLineBreak(start: Int, end: Int): Boolean =
    (start until end).any { this[it] == '\n' || this[it] == '\r' }
