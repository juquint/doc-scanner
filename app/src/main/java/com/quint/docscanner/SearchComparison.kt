package com.quint.docscanner

import java.text.Normalizer

/** Unlike `\s` alone, also spaces that forbid a line break. */
private val SPACES = Regex("""[\s\p{Z}]+""")

/** One word that a search asks for. */
class SearchWord private constructor(internal val folded: String) {
    companion object {
        /** The words of what the user typed. All of them have to occur, in any order. */
        fun wordsOf(query: String): List<SearchWord> =
            query.split(SPACES).map(::folded).filter(String::isNotEmpty).map(::SearchWord)
    }
}

/**
 * A text to search in. It decides what counts as the same: case, accents and spaces within numbers do
 * not matter, and "ß" is "ss". Creating it reads the whole [text], looking for a word in it is cheap.
 */
class SearchableText(text: String) {
    private val folded = folded(text)

    /** Whether [word] occurs, also as part of a longer one. */
    operator fun contains(word: SearchWord): Boolean = word.folded in folded
}

/**
 * A number typed with spaces becomes several words. Each of them occurs in the number without spaces,
 * so only the searched text has to drop them.
 */
private fun folded(text: String): String = buildString(text.length) {
    text.forEachIndexed { index, char ->
        when {
            char in '!'..'~' -> append(char.lowercaseChar())
            char.isWhitespace() -> if (lastOrNull()?.isDigit() != true || !text.hasDigitAfterSpaces(index)) append(char)
            else -> Normalizer.normalize(char.toString(), Normalizer.Form.NFD).forEach(::appendFolded)
        }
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

private fun String.hasDigitAfterSpaces(start: Int): Boolean {
    var index = start
    while (index < length && this[index].isWhitespace()) index++
    return index < length && this[index].isDigit()
}
