package com.quint.docscanner.recognition

import java.math.BigInteger
import java.util.Locale

/** What a sender can be recognised by, the most telling first. The names are stored. */
enum class SenderMarkType { VAT_ID, IBAN, DOMAIN, RECOGNIZED_SENDER }

/** Something on a page that points to its sender. [value] is without spaces, except in a name. */
data class SenderMark(val type: SenderMarkType, val value: String) {
    /** Whether both are the same mark, whatever their case and spaces. */
    fun isSameAs(other: SenderMark) = type == other.type && key == other.key

    /** As the user reads it, which for an IBAN is in groups of four. */
    fun displayText(): String =
        if (type == SenderMarkType.IBAN) value.chunked(4).joinToString(" ") else value

    private val key get() = value.replace(WHITESPACE, "").lowercase(Locale.ROOT)
}

/**
 * The marks on a page, in the order of [SenderMarkType]. [recognizedSender] is the sender the app
 * found by itself, which is a mark even if it is wrong. The tax number ("Steuernummer") is none: on
 * tax assessments it belongs to the recipient.
 */
fun findSenderMarks(lines: List<TextLine>, recognizedSender: String?): List<SenderMark> {
    val texts = lines.normalized().map { it.text }
    fun marks(type: SenderMarkType, find: (String) -> List<String>) =
        texts.flatMap(find).distinct().map { SenderMark(type, it) }
    return marks(SenderMarkType.VAT_ID, ::vatIds) +
        marks(SenderMarkType.IBAN, ::ibans) +
        marks(SenderMarkType.DOMAIN, ::domains) +
        listOfNotNull(recognizedSender?.let { SenderMark(SenderMarkType.RECOGNIZED_SENDER, it) })
}

private fun vatIds(line: String): List<String> {
    val text = line.uppercase(Locale.ROOT)
    val german = GERMAN_VAT_ID.findAll(text).map { it.value.replace(WHITESPACE, "") }
    // Others vary too much to tell them from an order number without a word before them.
    val label = VAT_ID_LABEL.find(text)
    val foreign = if (label == null) emptySequence() else
        FOREIGN_VAT_ID.findAll(text, label.range.last + 1).map { it.groupValues[1] + it.groupValues[2] }
            .filter { it.count(Char::isDigit) >= MIN_VAT_ID_DIGITS }
    return (german + foreign).toList()
}

private fun ibans(line: String): List<String> {
    val text = line.uppercase(Locale.ROOT)
    return IBAN_START.findAll(text).mapNotNull { start ->
        val length = IBAN_LENGTHS[start.groupValues[1]] ?: return@mapNotNull null
        val iban = StringBuilder()
        var end = start.groups[1]!!.range.first
        while (iban.length < length && end < text.length) {
            val char = text[end++]
            if (char.isWhitespace()) continue
            if (char !in 'A'..'Z' && char !in '0'..'9') break
            iban.append(char)
        }
        iban.toString().takeIf {
            it.length == length && text.getOrNull(end)?.isLetterOrDigit() != true && hasValidChecksum(it)
        }
    }.toList()
}

/** ISO 13616: country and check digits go to the end, and letters count as 10 to 35. */
private fun hasValidChecksum(iban: String): Boolean {
    val digits = (iban.drop(4) + iban.take(4)).map { it.digitToInt(radix = 36) }.joinToString("")
    return BigInteger(digits).mod(BigInteger.valueOf(97)) == BigInteger.ONE
}

private fun domains(line: String): List<String> = ADDRESS.findAll(line).mapNotNull { address ->
    val read = address.groupValues[2].split('.')
    val isMarked = address.groupValues[1].isNotEmpty() || read.first().equals("www", ignoreCase = true)
    val labels = (if (isMarked) withoutGluedWord(read) else read).map { it.lowercase(Locale.ROOT) }
    // "Dr.med" and a missing space after a full stop look the same as a domain.
    if (!isMarked && labels.last() !in USUAL_ENDINGS) return@mapNotNull null
    // "co.uk" is where British companies register, so it says nothing by itself.
    val hasDoubleEnding = labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL_ENDINGS
    val own = labels.takeLast(if (hasDoubleEnding) 3 else 2)
    own.joinToString(".").takeIf {
        own.first().any(Char::isLetter) && own.first() != "www" &&
            it !in MAIL_PROVIDERS && own.first() !in MAIL_PROVIDERS_IN_MANY_COUNTRIES
    }
}.toList()

/** Drops a word that follows without a space, as in "muster.de.Bitte" or "muster.deBitte". */
private fun withoutGluedWord(labels: List<String>): List<String> {
    val word = labels.last()
    GLUED_TO_ENDING.matchEntire(word)?.let { return labels.dropLast(1) + it.groupValues[1] }
    val ownLabels = labels.dropWhile { it.equals("www", ignoreCase = true) }
    // Without this word there would be no domain left, so it is the ending: "www.shop.bayern".
    if (ownLabels.size < 3 || word.lowercase(Locale.ROOT) in COMMON_ENDINGS) return labels
    val previous = labels[labels.size - 2]
    // Ambiguous: "www.musterstadt.bayern.Info" ends in a word, "www.service.musterfunk.Info" probably
    // in its ending. Both look the same, and an ending with a capital of its own is the rarer case.
    val startsSentence = word.first().isUpperCase() && previous.none(Char::isUpperCase)
    // With two letters it can be a country, as in "com.tr".
    val followsEnding = word.length > 2 && previous.lowercase(Locale.ROOT) in COMMON_ENDINGS
    return if (startsSentence || followsEnding) labels.dropLast(1) else labels
}

private const val MIN_VAT_ID_DIGITS = 7

private val GERMAN_VAT_ID = Regex("""(?<![\p{L}\d])DE\s?\d{3}\s?\d{3}\s?\d{3}(?!\d)""")
private val VAT_ID_LABEL = Regex("""(?<!\p{L})(?:UST|UMSATZSTEUER|VAT|UID|MWST)""")
private val FOREIGN_VAT_ID = Regex(
    """(?<![\p{L}\d])(AT|BE|BG|CY|CZ|DK|EE|EL|ES|FI|FR|GB|HR|HU|IE|IT|LT|LU|LV|MT|NL|PL|PT|RO|SE|SI|SK|XI)""" +
        """\s?([A-Z\d]{8,12})(?![\p{L}\d])"""
)

private val IBAN_START = Regex("""(?<![\p{L}\d])(?:IBAN)?([A-Z]{2})\s?\d\d""")

/** The countries of the euro payment area, SEPA. */
private val IBAN_LENGTHS = mapOf(
    "AD" to 24, "AT" to 20, "BE" to 16, "BG" to 22, "CH" to 21, "CY" to 28, "CZ" to 24, "DE" to 22, "DK" to 18,
    "EE" to 20, "ES" to 24, "FI" to 18, "FR" to 27, "GB" to 22, "GI" to 23, "GR" to 27, "HR" to 21, "HU" to 28,
    "IE" to 22, "IS" to 26, "IT" to 27, "LI" to 21, "LT" to 20, "LU" to 20, "LV" to 21, "MC" to 27, "MT" to 31,
    "NL" to 18, "NO" to 15, "PL" to 28, "PT" to 25, "RO" to 24, "SE" to 24, "SI" to 19, "SK" to 24, "SM" to 27,
    "VA" to 22
)

/** Group 1 is what marks an address as one, group 2 the domain with its subdomains. */
private val ADDRESS = Regex(
    """(?<![\p{L}\d.@/_-])(https?://|[\p{L}\d._%+-]+@)?((?:[\p{L}\d][\p{L}\d-]*\.)+\p{L}{2,})(?![\p{L}\d@_-])""",
    RegexOption.IGNORE_CASE
)
private val GLUED_TO_ENDING = Regex("""(\p{Ll}{2,})\p{Lu}\p{L}*""")

/** So common that hardly anyone uses them as a name, unlike "shop" or "info". */
private val COMMON_ENDINGS = setOf("de", "com", "net", "org", "eu", "at", "ch")
private val USUAL_ENDINGS = COMMON_ENDINGS + setOf("info", "online", "shop", "app", "io", "biz")
private val SECOND_LEVEL_ENDINGS = setOf("co", "com", "org", "net", "gov", "gv", "or", "ac", "edu")

private val MAIL_PROVIDERS_IN_MANY_COUNTRIES = setOf(
    "gmx", "gmail", "googlemail", "yahoo", "ymail", "hotmail", "outlook", "live", "msn", "aol", "icloud",
    "posteo", "protonmail", "tutanota", "tuta"
)
private val MAIL_PROVIDERS = setOf(
    "web.de", "t-online.de", "freenet.de", "arcor.de", "online.de", "email.de", "mail.de", "mail.com", "mailbox.org",
    "magenta.de", "vodafonemail.de", "kabelmail.de", "unitybox.de", "netcologne.de", "me.com", "mac.com", "proton.me",
    "pm.me", "bluewin.ch", "a1.net", "chello.at", "aon.at",
    // Authorities have their mailbox at a subdomain of it.
    "de-mail.de"
)
