package com.quint.docscanner.recognition

import java.text.Normalizer

/** A line of recognised text and where it stands on the page, in pixels from the top left. */
data class TextLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val height get() = bottom - top
}

/** The lines from top to bottom, with every accented letter as one character. */
internal fun List<TextLine>.normalized(): List<TextLine> =
    map { it.copy(text = Normalizer.normalize(it.text, Normalizer.Form.NFC)) }
        .sortedWith(compareBy(TextLine::top, TextLine::left))

/**
 * Lower case without accents, because recognition often drops the dots of an umlaut. Keeps the
 * length, so positions stay valid.
 */
internal fun String.simplified(): String = buildString(length) {
    for (char in this@simplified) {
        append(Normalizer.normalize(char.toString(), Normalizer.Form.NFD).first().lowercaseChar())
    }
}

internal val WHITESPACE = Regex("""\s+""")
