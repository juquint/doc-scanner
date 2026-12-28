package com.quint.docscanner

import com.quint.docscanner.data.documentTermIn
import com.quint.docscanner.recognition.RECOGNIZED_KINDS
import java.text.Normalizer

/** Unlike `\s` alone, also spaces that forbid a line break. */
internal val SPACES = Regex("""[\s\p{Z}]+""")

/** In a folded text, where a word is broken at the end of a line. Other line breaks become spaces there. */
private const val BREAK = '\n'

private const val HYPHENS = "-\u2010\u00AD"

private const val APOSTROPHES = "'\u2019"

/** Fewer letters occur in too many terms. */
private const val MIN_LETTERS_TO_TRANSLATE = 3

/** The German and the English term of each kind in the list, and of "document". */
internal val TRANSLATED_TERMS: List<Pair<String, String>> by lazy {
    val documentTerms = documentTermIn(TextLanguage.GERMAN) to documentTermIn(TextLanguage.ENGLISH)
    RECOGNIZED_KINDS.map { it.german to it.english } + documentTerms
}

private val FOLDED_TERMS: List<Pair<String, String>> by lazy {
    TRANSLATED_TERMS.map { (german, english) -> folded(german) to folded(english) }
}

/** One word that a search asks for. `assets/backup-page.html` repeats the rules: change both, and `search-cases.json`. */
class SearchWord private constructor(
    internal val folded: String,
    /**
     * Whether it is a single character. Almost every text contains it, so there it has to stand alone, or
     * be a digit joined with a number typed next to it: one of [joined].
     */
    internal val isSingle: Boolean,
    internal val joined: List<String>,
    /** The whole number if this is a part of one typed with spaces. The text need not contain it. */
    internal val number: String?,
    /**
     * The terms of the other language for what this is a part of, each as its words. A name or detail may
     * contain all words of one of them instead. Not for the text of a document.
     */
    internal val translations: List<List<String>>
) {
    companion object {
        /** The words of what the user typed. All of them have to occur, in any order. */
        fun wordsOf(query: String): List<SearchWord> {
            val typed = query.split(SPACES).filter { folded(it).isNotEmpty() }
            return typed.mapIndexed { index, word ->
                val isSingle = isSingle(word)
                val joined = if (isSingle) withNeighbours(typed, index) else emptyList()
                SearchWord(folded(word), isSingle, joined, numberAround(typed, index)?.let(::folded), translationsOf(word))
            }
        }

        /** Also "ß", which is folded to two characters, and a letter with its accent as a character of its own. */
        private fun isSingle(word: String) = word.length == 1 || folded(word).length == 1

        private fun translationsOf(word: String): List<List<String>> {
            if (word.withWholeUmlauts().count(Char::isLetter) < MIN_LETTERS_TO_TRANSLATE) return emptyList()
            // Also "credit-note", as in the name of a file.
            val folded = folded(word).withSpacesBetweenWords()
            return FOLDED_TERMS.flatMap { (german, english) ->
                listOfNotNull(english.takeIf { folded in german }, german.takeIf { folded in english })
            }.distinct().map { it.split(' ') }
        }

        /** The word at [index] joined with the number before it, and with the one after it. */
        private fun withNeighbours(words: List<String>, index: Int): List<String> =
            listOf(index - 1, index).filter { words.isOneNumber(it) }.map { folded(words[it] + words[it + 1]) }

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

    /**
     * Where the single character [foldedCharacter] stands alone in [text] first, not as part of a word or number.
     * Null if it does not. Spaces around it are enough, also within a number.
     */
    internal fun findAlone(foldedCharacter: String): IntRange? {
        // An "&" is never part of a word.
        if (!foldedCharacter.first().isLetterOrDigit()) return find(foldedCharacter)
        val chars = folded.chars
        var start = chars.indexOf(foldedCharacter)
        while (start >= 0) {
            val end = start + foldedCharacter.length
            // Most places are within a word, and this is quick.
            if (chars.getOrNull(start - 1)?.isLetter() != true && chars.getOrNull(end)?.isLetter() != true) {
                val place = originOf(start, end)
                if (!isJoined(place.first, -1) && !isJoined(place.last, 1)) return place
            }
            start = chars.indexOf(foldedCharacter, start + 1)
        }
        return null
    }

    /** Whether the word or number at [index] goes on in the direction of [step], as in "E-Mail" and "5,00". */
    private fun isJoined(index: Int, step: Int): Boolean {
        val next = text.getOrNull(index + step) ?: return false
        if (next.isLetterOrDigit()) return true
        val beyond = text.getOrNull(index + 2 * step) ?: return false
        return when (next) {
            in APOSTROPHES -> beyond.isLetterOrDigit()
            in HYPHENS -> text[index].isLetter() && beyond.isLetter()
            '.', ',' -> text[index].isDigit() && beyond.isDigit()
            else -> false
        }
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
        if (words.isEmpty() || words.any { placeOf(it) == null }) return null
        // Who types a number with spaces looks for the whole of it.
        val (page, place) = words.first().number?.let(::placeOf) ?: placeOf(words.first()) ?: return null
        return passageAround(place, page)
    }

    private fun placeOf(word: SearchWord): Pair<TextPage, IntRange>? =
        if (!word.isSingle) placeOf(word.folded)
        else word.joined.firstNotNullOfOrNull(::placeOf) ?: firstPlace { it.findAlone(word.folded) }

    private fun placeOf(foldedWord: String): Pair<TextPage, IntRange>? = firstPlace { it.find(foldedWord) }

    private fun firstPlace(find: (SearchableText) -> IntRange?): Pair<TextPage, IntRange>? =
        pages.firstNotNullOfOrNull { page -> find(page.text)?.let { page to it } }
}

private fun folded(text: String): String = FoldedText(text).chars

/**
 * A number typed with spaces becomes several words. Each of them occurs in the number without spaces,
 * so only the searched text has to drop them. Numbers on two lines stay apart: they are mostly those of
 * a table, and joined they would contain others that nobody has written.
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
