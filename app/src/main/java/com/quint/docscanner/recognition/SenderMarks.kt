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
        FOREIGN_VAT_ID.findAll(text, label.range.last + 1).map { it.value.replace(WHITESPACE, "") }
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
    val labels = (if (isMarked) upToEnding(read) else read).map { it.lowercase(Locale.ROOT) }
    // "Dr.med" and a missing space after a full stop look the same as a domain.
    if (labels.size < 2 || !isMarked && labels.last() !in USUAL_ENDINGS) return@mapNotNull null
    // "co.uk" is where British companies register, so it says nothing by itself.
    val hasDoubleEnding = labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL_ENDINGS
    val own = labels.takeLast(if (hasDoubleEnding) 3 else 2)
    own.joinToString(".").takeIf {
        isOwnName(own.first()) && !hasTextInEnding(own.last()) &&
            it !in MAIL_PROVIDERS && own.first() !in MAIL_PROVIDERS_IN_MANY_COUNTRIES
    }
}.toList()

/** "de" is none: in "www.muster.de.am 1. Mai" the text after the address was taken for its ending. */
private fun isOwnName(label: String) =
    label.any(Char::isLetter) && '_' !in label && !label.endsWith('-') && label != "www" && label !in COMMON_ENDINGS

/** Whether it is more likely a common ending with text after it, as in "muster.deoder", than one of its own. */
private fun hasTextInEnding(ending: String) =
    ending !in COMMON_ENDINGS && ending !in ENDINGS_LIKE_A_COMMON_ONE && COMMON_ENDINGS.any(ending::startsWith)

/**
 * Drops what follows the address without a space, as in "muster.de.Bitte", "muster.deBitte" or
 * "muster.de0221". Empty if it is not clear where the address ends.
 */
private fun upToEnding(read: List<String>): List<String> {
    val labels = read.dropLastWhile { it.all(Char::isDigit) }
    val last = labels.lastOrNull() ?: return emptyList()
    if (WORD.matches(last)) return if (isGluedWord(labels)) upToEnding(labels.dropLast(1)) else labels
    val before = labels.dropLast(1)
    val ending = ENDING_BEFORE_TEXT.find(last)?.value
    if (isCommonEnding(ending)) return before + ending.orEmpty()
    return before.dropLastWhile { !WORD.matches(it) }.takeIf { isCommonEnding(it.lastOrNull()) }.orEmpty()
}

private fun isGluedWord(labels: List<String>): Boolean {
    val word = labels.last()
    val ownLabels = labels.dropWhile { it.equals("www", ignoreCase = true) }
    // Without this word there would be no domain left, so it is the ending: "www.shop.bayern".
    if (ownLabels.size < 3 || isCommonEnding(word)) return false
    val previous = labels[labels.size - 2]
    // Ambiguous: "www.musterstadt.bayern.Info" ends in a word, "www.service.musterfunk.Info" probably
    // in its ending. Both look the same, and an ending with a capital of its own is the rarer case.
    val startsSentence = word.first().isUpperCase() && previous.none(Char::isUpperCase)
    // With two letters it can be a country, as in "com.tr".
    return startsSentence || word.length > 2 && isCommonEnding(previous)
}

private fun isCommonEnding(label: String?) = label?.lowercase(Locale.ROOT) in COMMON_ENDINGS

private val GERMAN_VAT_ID = Regex("""(?<![\p{L}\d])DE\s?\d{3}\s?\d{3}\s?\d{3}(?!\d)""")
private val VAT_ID_LABEL = Regex("""(?<!\p{L})(?:UST|UMSATZSTEUER|VAT|UID|MWST)""")

/**
 * How VAT IDs of the EU and the United Kingdom look. After the two letters of the country, "9" stands
 * for a digit, "X" for a letter, "*" for either. If there are several, the shorter one comes first, so that no number after it is included.
 */
private val VAT_ID_FORMATS = listOf(
    "ATU99999999", "BE9999999999", "BG999999999", "BG9999999999", "CY99999999X", "CZ99999999", "CZ999999999",
    "CZ9999999999", "DK99999999", "EE999999999", "EL999999999", "ES*9999999*", "FI99999999", "FR**999999999",
    "GB999999999", "GB999999999999", "HR99999999999", "HU99999999", "IE9999999X", "IE9999999XX", "IE9X99999X",
    "IT99999999999", "LT999999999", "LT999999999999", "LU99999999", "LV99999999999", "MT99999999",
    "NL999999999B99", "PL9999999999", "PT999999999", "RO99999999", "RO999999999", "RO9999999999",
    "SE999999999999", "SI99999999", "SK9999999999", "XI999999999", "XI999999999999"
)

/** There may be a space anywhere, because every company groups its ID in its own way. */
private val FOREIGN_VAT_ID = Regex(
    VAT_ID_FORMATS.joinToString("|", """(?<![\p{L}\d])(?:""", """)(?![\p{L}\d])""") { format ->
        val digits = format.drop(2).map {
            when (it) {
                '9' -> """\d"""
                'X' -> "[A-Z]"
                '*' -> """[A-Z\d]"""
                else -> it.toString()
            }
        }
        (listOf(format.take(2)) + digits).joinToString("""\s?""")
    }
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

/** So common that hardly anyone uses them as a name, unlike "shop" or "info". */
private val COMMON_ENDINGS = setOf("de", "com", "net", "org", "eu", "at", "ch")
/** Real endings that start with one of [COMMON_ENDINGS]. The names of single companies are left out. */
private val ENDINGS_LIKE_A_COMMON_ONE = setOf(
    "dealer", "deals", "degree", "delivery", "democrat", "dental", "dentist", "desi", "design", "dev", "community",
    "company", "compare", "computer", "network", "organic", "eus", "attorney", "channel", "charity", "chat", "cheap",
    "christmas", "church"
)
private val USUAL_ENDINGS = COMMON_ENDINGS + setOf("info", "online", "shop", "app", "io", "biz")
private val SECOND_LEVEL_ENDINGS = setOf("co", "com", "org", "net", "gov", "gv", "or", "ac", "edu")

/**
 * Group 1 is what marks an address as one, group 2 the domain with its subdomains and any text that
 * follows without a space. It takes all of that at once ("+"), so that it never steps back to a
 * shorter address that is wrong. A path is skipped, because it can name other domains.
 */
private val ADDRESS = Regex(
    """(?<![\p{L}\d.@/_-])(https?://|[\p{L}\d._%+-]+@)?([\p{L}\d][\p{L}\d_-]*+(?:\.[\p{L}\d][\p{L}\d_-]*+)++)""" +
        // Not in "muster. de" either, where a space was read before the ending.
        """(?!@|\s?\.[\s.]*(?:${COMMON_ENDINGS.joinToString("|")})(?!\p{L}))(?:[/?#]\S*)?""",
    RegexOption.IGNORE_CASE
)

/** Something that can be an ending or a word, unlike "deBitte", "de0221" or "T-Shirts". */
private val WORD = Regex("""\p{L}\p{Ll}+|\p{Lu}{2,}""")
private val ENDING_BEFORE_TEXT = Regex("""^(?:\p{Ll}+(?=-?\p{Lu})|\p{L}+(?=\d))""")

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
