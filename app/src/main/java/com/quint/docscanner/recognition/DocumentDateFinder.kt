package com.quint.docscanner.recognition

import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate

/** A line of recognised text and where it stands on the page, in pixels from the top left. */
data class TextLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

/**
 * Finds the day the sender issued the document. A date labelled as such wins, then the topmost date
 * without a label. Dates labelled as something else, such as a due date, never count.
 */
fun findDocumentDate(lines: List<TextLine>, today: LocalDate): LocalDate? {
    val page = lines.map { it.copy(text = Normalizer.normalize(it.text, Normalizer.Form.NFC)) }
    val candidates = page
        .sortedWith(compareBy(TextLine::top, TextLine::left))
        .flatMap { line -> datesIn(line, page) }
        .filter { it.date in EARLIEST..today }
    return (candidates.firstOrNull { it.meaning == Meaning.ISSUED }
        ?: candidates.firstOrNull { it.meaning == null })?.date
}

private enum class Meaning { ISSUED, OTHER }

/** [meaning] is null when nothing on the page says what the date stands for. */
private class Candidate(val date: LocalDate, val meaning: Meaning?)

private class DateMatch(val date: LocalDate, val range: IntRange)

private fun datesIn(line: TextLine, page: List<TextLine>): List<Candidate> {
    val text = line.text.simplified()
    val matches = matchDates(text)
    return matches.mapIndexed { index, match ->
        val previous = matches.getOrNull(index - 1)
        val next = matches.getOrNull(index + 1)
        val before = text.substring(previous?.let { it.range.last + 1 } ?: 0, match.range.first)
        val after = next?.let { text.substring(match.range.last + 1, it.range.first) }
        val meaning = when {
            previous != null && RANGE_CONNECTOR.matches(before) -> Meaning.OTHER
            after != null && RANGE_CONNECTOR.matches(after) -> Meaning.OTHER
            previous == null && isPlace(line.text.substring(0, match.range.first)) -> Meaning.ISSUED
            else -> meaningOf(before)
                ?: if (before.none(Char::isLetter)) meaningFromNeighbours(line, page) else null
        }
        Candidate(match.date, meaning)
    }
}

/** Tables put the label in its own line, to the left of the date or above it. */
private fun meaningFromNeighbours(line: TextLine, page: List<TextLine>): Meaning? {
    val height = line.bottom - line.top
    val left = page
        .filter { it.right <= line.left && (it.top + it.bottom) / 2 in line.top..line.bottom }
        .maxByOrNull(TextLine::right)
    left?.let { meaningOf(it.labelPart()) }?.let { return it }

    val above = page
        .filter { it !== line && it.left < line.right && it.right > line.left }
        .filter { it.bottom <= line.top + height / 2 && line.top - it.bottom <= 2 * height }
        .maxByOrNull(TextLine::bottom)
        ?: return null
    val text = above.labelPart()
    // A longer line is running text. There only a trailing "until" and the like says something.
    val isLabel = text.trim().split(WHITESPACE).size <= MAX_LABEL_WORDS
    return if (isLabel) meaningOf(text) else Meaning.OTHER.takeIf { TRAILING_OTHER.containsMatchIn(text) }
}

private fun TextLine.labelPart(): String {
    val simplified = text.simplified()
    return simplified.substring(matchDates(simplified).lastOrNull()?.let { it.range.last + 1 } ?: 0)
}

/** The label closest to the date decides. */
private fun meaningOf(before: String): Meaning? {
    if (TRAILING_OTHER.containsMatchIn(before)) return Meaning.OTHER
    val issued = ISSUED_LABEL.findAll(before).lastOrNull()?.range?.last ?: -1
    val other = OTHER_LABEL.findAll(before).lastOrNull()?.range?.last ?: -1
    return when {
        issued < 0 && other < 0 -> null
        other >= issued -> Meaning.OTHER
        else -> Meaning.ISSUED
    }
}

/** "Berlin, den" in front of a date, but not "Montag,". */
private fun isPlace(before: String): Boolean {
    val place = PLACE.matchEntire(before)?.groupValues?.get(1) ?: return false
    return place.split(WHITESPACE).size <= MAX_LABEL_WORDS &&
        !WEEKDAY.matches(place.simplified()) &&
        meaningOf(place.simplified()) != Meaning.OTHER
}

private fun matchDates(text: String): List<DateMatch> {
    val matches = buildList {
        ISO.findAll(text).forEach { m ->
            val (year, month, day) = m.destructured
            addDate(m, year, month, day)
        }
        NUMERIC.findAll(text).forEach { m ->
            val (first, separator, second, year) = m.destructured
            when {
                year.length == 2 && separator == "-" -> Unit
                // Day first, unless only the American order gives a date.
                second.toInt() > 12 && separator == "/" -> addDate(m, year, first, second)
                else -> addDate(m, year, second, first)
            }
        }
        DAY_MONTH_NAME.findAll(text).forEach { m ->
            val (day, month, year) = m.destructured
            addDate(m, year, monthNumber(month), day)
        }
        MONTH_NAME_DAY.findAll(text).forEach { m ->
            val (month, day, year) = m.destructured
            addDate(m, year, monthNumber(month), day)
        }
    }
    return matches.sortedBy { it.range.first }
}

private fun MutableList<DateMatch>.addDate(
    match: MatchResult,
    year: String,
    month: String,
    day: String
) {
    val fullYear = if (year.length == 2) 2000 + year.toInt() else year.toInt()
    try {
        add(DateMatch(LocalDate.of(fullYear, month.toInt(), day.toInt()), match.range))
    } catch (_: DateTimeException) {
        // Looks like a date but is none, such as 45.13.2026.
    }
}

/**
 * Lower case without accents, because recognition often drops the dots of an umlaut. Keeps the
 * length, so positions stay valid.
 */
private fun String.simplified(): String = buildString(length) {
    for (char in this@simplified) {
        append(Normalizer.normalize(char.toString(), Normalizer.Form.NFD).first().lowercaseChar())
    }
}

private fun monthNumber(name: String): String =
    (MONTHS.indexOfFirst { Regex(it).matches(name) } + 1).toString()

private val EARLIEST = LocalDate.of(1950, 1, 1)
private const val MAX_LABEL_WORDS = 4
private val WHITESPACE = Regex("""\s+""")

private val MONTHS = listOf(
    "jan(?:uary?|ner)?", "feb(?:ruary?)?", "marz|maerz|mar(?:ch)?|mrz", "apr(?:il)?", "mai|may",
    "jun[ie]?", "jul[iy]?", "aug(?:ust)?", "sep(?:t(?:ember)?)?", "o[kc]t(?:ober)?",
    "nov(?:ember)?", "de[zc](?:ember)?"
)
private val MONTH = MONTHS.joinToString("|")

private val ISO = Regex("""(?<![\d-])(\d{4})-(\d{1,2})-(\d{1,2})(?![\d-])""")
private val NUMERIC =
    Regex("""(?<!\d)(?<!\d[.,/-])(\d{1,2})\s?([./-])\s?(\d{1,2})\s?\2\s?(\d{4}|\d{2})(?!\d)(?![.,/-]\d)""")
private val DAY_MONTH_NAME =
    Regex("""(?<!\d)(\d{1,2})(?:\.|st|nd|rd|th)?\s*(?:of\s+)?\b($MONTH)\b\.?,?\s*(\d{4})(?!\d)""")
private val MONTH_NAME_DAY =
    Regex("""\b($MONTH)\b\.?\s*(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})(?!\d)""")

// The labels below are matched against simplified text, hence "fallig" for "fällig".
private val ISSUED_LABEL = Regex(
    """\b(?:(?:rechnungs|ausstellungs|erstellungs|brief|beleg|bescheid|vertrags|dokument|""" +
        """dokumenten|angebots|gutschrifts|quittungs|kauf)?datum|ausgestellt|erstellt|""" +
        """date|dated|issued|date of issue)\b"""
)
private val OTHER_LABEL = Regex(
    """\b(?:fallig|zahlbar|zahlung|uberweis|liefer|leistung|versand|geburt|geboren|geb\b|gultig|""" +
        """ablauf|termin|frist|zeitraum|abrechnungszeitraum|bestell|auftrag|eintritt|kundig|""" +
        """valuta|wertstellung|stand\b|fassung|buchung|""" +
        """due|payable|payment|deliver|shipp|service|period|birth|born|dob\b|valid|expir|""" +
        """order|appointment|deadline)\w*(?:[\s-]*(?:datum|date)\b)?"""
)
private val TRAILING_OTHER = Regex(
    """\b(?:bis|zum|ab|seit|until|till|by|from|to)(?:\s+de[mn])?\s*$|""" +
        // Refers to another document, unlike "Ihre Rechnung vom".
        """\b(?:ihr|unser|your|our)\w*\s(?:.*\s)?(?:schreiben|brief|antrag|nachricht|anfrage|""" +
        """e-?mail|letter|request|message)\w*\s+(?:vom|of|dated)\s*$|""" +
        // The start of a period without its year, as in "01.11. - 30.11.2026".
        """\d{1,2}\.\s?\d{1,2}\.?\s*(?:-|–|—|bis)\s*$"""
)
private val RANGE_CONNECTOR = Regex("""\s*(?:-|–|—|bis(?:\s+zum)?|to|until)\s*""")
private val PLACE = Regex("""\s*(\p{Lu}[\p{L}.()/ -]*),\s*(?:den\s*)?""")
private val WEEKDAY = Regex(
    "montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag|" +
        "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
)
