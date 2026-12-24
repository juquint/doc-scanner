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
    val text = withoutAddresses(line)
    val german = GERMAN_VAT_ID.findAll(text).map { it.value.replace(WHITESPACE, "") }
    val afterIdNumber = GERMAN_VAT_ID_AFTER_ID_NUMBER.findAll(text).map { it.groupValues[1].replace(WHITESPACE, "") }
    // Others vary too much to tell them from an order number, unless they follow their label directly.
    val labelled = LABELLED_VAT_ID.findAll(text).map { it.groupValues[1].replace(WHITESPACE, "") }
    val ibans = possibleIbans(text).map { it.value }
    return (german + afterIdNumber + labelled).filter { id -> ibans.none { it.startsWith(id) } }.toList()
}

/** The line in capitals without web and email addresses, so that ".DE" and the number after it are no mark. */
private fun withoutAddresses(line: String) = line.uppercase(Locale.ROOT).replace(MARKED_ADDRESS, " ; ")

/**
 * One from another country counts only right after the word "IBAN". Its code can be a word too, and it
 * can have letters, so "No 90 Baker Street" or an order number could pass for one.
 */
private fun ibans(line: String): List<String> =
    possibleIbans(withoutAddresses(line)).filter { it.isGerman || it.isLabelled }.map { it.value }

private class PossibleIban(val value: String, val isLabelled: Boolean) {
    val isGerman get() = value.startsWith("DE")
}

/** Everything in [text] with the length and checksum of an IBAN. */
private fun possibleIbans(text: String): List<PossibleIban> =
    IBAN_START.findAll(text).mapNotNull { start ->
        val length = IBAN_LENGTHS[start.groupValues[1]] ?: return@mapNotNull null
        val iban = StringBuilder()
        val first = start.groups[1]!!.range.first
        var end = first
        while (iban.length < length && end < text.length) {
            val char = text[end++]
            if (char.isWhitespace()) continue
            if (char !in 'A'..'Z' && char !in '0'..'9') break
            iban.append(char)
        }
        val next = text.getOrNull(end)
        iban.toString().takeIf {
            // A German one has no letters, else a VAT ID and the word after it could pass for one. So a
            // letter right after it belongs to the next word, as in "00BIC".
            val isGerman = it.startsWith("DE")
            it.length == length && (!isGerman || it.drop(2).all(Char::isDigit)) &&
                (next?.isLetterOrDigit() != true || isGerman && next.isLetter()) && hasValidChecksum(it)
        }?.let { PossibleIban(it, isLabelled = IBAN_LABEL.containsMatchIn(text.take(first))) }
    }.toList()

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
    if (labels.size < 2 || !isMarked && (labels.last() !in USUAL_ENDINGS || isSentenceStart(read))) return@mapNotNull null
    // "co.uk" is where British companies register, so it says nothing by itself.
    val hasDoubleEnding = labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL_ENDINGS
    val own = labels.takeLast(if (hasDoubleEnding) 3 else 2)
    own.joinToString(".").takeIf {
        isOwnName(own.first()) && !hasTextInEnding(own.last()) &&
            it !in MAIL_PROVIDERS && own.first() !in MAIL_PROVIDERS_IN_MANY_COUNTRIES
    }
}.toList()

/** Whether the last label starts a sentence after a missing space, as in "bequem.Online". */
private fun isSentenceStart(labels: List<String>) =
    CAPITALIZED_WORD.matches(labels.last()) && labels[labels.size - 2].none(Char::isUpperCase)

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

/** It never starts with 0, unlike a phone number, as in "Hotline DE 089 123456". */
private const val GERMAN_ID_IN_THREES = """DE\s?[1-9]\d{2}\s?\d{3}\s?\d{3}(?!\d)"""

/**
 * Not after a dot, which is where "musterfunk.de" ends. After its label, [LABELLED_VAT_ID] or
 * [GERMAN_VAT_ID_AFTER_ID_NUMBER] finds it.
 */
private val GERMAN_VAT_ID =
    Regex("""(?<![\p{L}\d])(?<!IBAN[\s:.]{0,3})(?<!\.\s{0,3})$GERMAN_ID_IN_THREES""")

/**
 * The ID as group 1 after "Id.-Nr.", "EG-Ident-Nr." or "Tax ID No.", which do not say that it is for
 * the VAT. With another word before it, as in "Kunden-ID Nr.", it is some other number. With two more
 * digits after a space, it is as long as a personal tax ID.
 */
private val GERMAN_VAT_ID_AFTER_ID_NUMBER = Regex(
    """(?:(?<!\p{L})(?:EG|EU|TAX|STEUER)[\s.-]{1,3}|(?<!\p{L}[\s.-]{0,3})(?<!\d))""" +
        """[IL1]D(?:ENT)?[\s.-]{0,3}N[RO]\.\s{0,3}($GERMAN_ID_IN_THREES)(?!\s\d\d(?!\d))"""
)

/**
 * How VAT IDs of the EU and the United Kingdom look: the country, then "9" for a digit, "X" for a
 * letter and "*" for either. The shorter ones of a country come first, see [LABELLED_VAT_ID].
 */
private val VAT_ID_FORMATS = listOf(
    "ATU 99999999", "BE 9999999999", "BG 999999999", "BG 9999999999", "CY 99999999X", "CZ 99999999", "CZ 999999999",
    "CZ 9999999999", "DE 999999999", "DK 99999999", "EE 999999999", "EL 999999999", "ES X9999999*", "ES 99999999X",
    "FI 99999999", "FR **999999999", "GB 999999999", "GB 999999999999", "HR 99999999999", "HU 99999999", "IE 9999999X",
    "IE 9999999XX", "IE 9X99999X", "IT 99999999999", "LT 999999999", "LT 999999999999", "LU 99999999",
    "LV 99999999999", "MT 99999999", "NL 999999999B99", "PL 9999999999", "PT 999999999", "RO 99999", "RO 999999",
    "RO 9999999", "RO 99999999", "RO 999999999", "RO 9999999999", "SE 999999999999", "SI 99999999", "SK 9999999999",
    "XI 999999999", "XI 999999999999"
)

private fun vatIdPattern(separator: String) = VAT_ID_FORMATS.joinToString("|", "(?:", ")") { format ->
    val (country, characters) = format.split(' ')
    country.chunked(2).joinToString("""\s?""") + """\s?""" + characters.map {
        when (it) {
            '9' -> """\d"""
            'X' -> "[A-Z]"
            '*' -> """[A-Z\d]"""
            else -> it.toString()
        }
    }.joinToString(separator)
}

/**
 * A word for the tax, then words like "Nr." or "gem. § 27a UStG", then the ID as group 1. With any
 * other word between them, it could be an order number. Every company groups its ID in its own way. If
 * it has spaces and another number follows, it is not clear where it ends, and it could also be the
 * start of an IBAN. So could an ID in groups of four like an IBAN.
 */
private val LABELLED_VAT_ID = run {
    val number = "(?:[IL1]D(?:ENT(?:IFI[KC]ATIONS?)?)?|N(?:R|O|UMMER|UMBER|\\s?[°º])|REG(?:ISTRATION)?)"
    val tax = "(?:UST|UMSATZSTEUER|MWST)"
    val law = """(?:(?:GEM(?:\.|ÄSS)|NACH)\s?)?§\s?27\s?A\s(?:USTG|UMSATZSTEUERGESETZ)"""
    val space = """[\s.:/()°-]"""
    val end = """(?![\p{L}\d])"""
    val groupsOfFour = """[A-Z]{2}\s?\d\d(?:\s\d{4}){2}$end"""
    val moreFollows = """\s+(?:[\p{L}\d]*\d|\p{L}$end)"""
    val inOnePiece = vatIdPattern(separator = "") + end
    val grouped = vatIdPattern(separator = """\s?""") + end
    // "(?>" keeps the shortest ID that fits, so that it never takes in a number that follows.
    Regex(
        // The tax alone is also printed next to amounts: "inkl. MwSt."
        """(?<!\p{L})(?:VAT|UID|$tax$space*$number)(?:$space|$law|$tax|$number|VAT|UID|EU|EG)*""" +
            """(?<![\p{L}\d])($GERMAN_ID_IN_THREES|$inOnePiece|(?!$groupsOfFour)(?>$grouped)(?!$moreFollows))"""
    )
}

/** Not right after a dot, as in "musterfunk.de", unless it belongs to "IBAN." or "IBAN-Nr.". */
private val IBAN_START = Regex("""(?<![\p{L}\d.])(?:IBAN(?:-?NR)?[\s:.]{0,3})?([A-Z]{2})\s?\d\d""")

/** The word "IBAN" at the end of a text, also as in "IBAN-Nr.:" or "(IBAN):". */
private val IBAN_LABEL =
    Regex("""(?<![\p{L}\d])IBAN[\s.:/()-]*(?:N(?:R|O|UMMER|UMBER|\s?[°º])[\s.:/()-]*)?$""")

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

/**
 * An address in capitals that is marked as one, also if a space was read in it or no dot before its
 * ending. Unlike [ADDRESS], it only has to cover the ending, not to tell what the domain is.
 */
private val MARKED_ADDRESS = run {
    val endings = COMMON_ENDINGS.map { it.uppercase(Locale.ROOT) } + IBAN_LENGTHS.keys
    val ending = endings.distinct().joinToString("|", "(?:", """)(?!\p{L})""")
    Regex(
        """(?:HTTPS?://|(?<![\p{L}\d])WWW\s?\.\s?|[\p{L}\d._%+-]+@\s?)""" +
            """(?:[\p{L}\d-]+(?:\s?[.,]\s?|\s)$ending|(?:[^\s.,:;|()]|\.(?=[^\s.]))*(?:\s?\.\s?$ending)?)"""
    )
}

/** Something that can be an ending or a word, unlike "deBitte", "de0221" or "T-Shirts". */
private val WORD = Regex("""\p{L}\p{Ll}+|\p{Lu}{2,}""")
private val CAPITALIZED_WORD = Regex("""\p{Lu}\p{Ll}+""")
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
