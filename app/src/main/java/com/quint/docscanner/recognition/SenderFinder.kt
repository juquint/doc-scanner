package com.quint.docscanner.recognition

/**
 * Finds the name of whoever issued the document, without a legal form at the end. Only a clear sign
 * counts, because a missing sender is easier to notice than a wrong one. The signs are, in this
 * order: the small sender line above the address field, a telling word or legal form in the
 * letterhead, a logo with the name in large print, and a legal form in the footer.
 */
fun findSender(lines: List<TextLine>): String? {
    val page = lines.normalized()
    if (page.isEmpty()) return null
    val top = page.first().top
    val extent = page.maxOf(TextLine::bottom) - top
    val recipient = recipientLines(page, top + extent / 2)
    // Without street and town: the sender may live in the same town.
    val recipientNames = recipient.map { it.text.simplified().trim() }
        .filter { it.isNotEmpty() && it.none(Char::isDigit) }
    val candidates = page.filter { it !in recipient }

    fun firstName(from: List<TextLine>, find: (String) -> String?) = from.firstNotNullOfOrNull { line ->
        val found = find(line.text)
        found?.withoutLegalForm()?.takeIf { name ->
            // Some companies write themselves in lower case. A single word with a legal form is one.
            isName(name, isBrand = name != found) && recipientNames.none { it == name.simplified() || it in line.text.simplified() }
        }
    }

    val letterhead = candidates.filter { it.top <= top + extent * LETTERHEAD_SHARE }
    val footer = candidates.filter { it.top >= top + extent * FOOTER_START }
    return firstName(candidates, ::nameInSenderLine)
        ?: firstName(letterhead) { nameWithSign(it, LEGAL_FORM, TELLING_WORD) }
        ?: logo(candidates.filter { it.top <= top + extent * LOGO_SHARE }, page)
        // Footers name the sender's bank and tax office as well.
        ?: firstName(footer) { text ->
            nameWithSign(text, LEGAL_FORM).takeUnless { BANK.containsMatchIn(text.simplified()) }
        }
}

/** "Stadtwerke Berlin GmbH · Musterweg 1 · 10115 Berlin" */
private fun nameInSenderLine(text: String): String? {
    if (!isOneLineAddress(text)) return null
    // Recognition often misreads the small dots, so the legal form is the safer end of the name.
    nameWithSign(text, LEGAL_FORM)?.let { return it }
    val parts = text.split(ADDRESS_SEPARATOR).map(String::trim).filter(String::isNotEmpty)
    if (parts.size < 2) return null
    val name = parts.first()
    val hasStreet = parts.drop(1).dropLast(1).any { it.any(Char::isDigit) }
    // With commas it could be anyone's address in running text, such as a tenant's in a contract.
    val isClear = BULLET.containsMatchIn(text) || TELLING_WORD.containsMatchIn(name.simplified())
    return name.takeIf { hasStreet && isClear && name.none(Char::isDigit) }
}

private fun isOneLineAddress(text: String) =
    POSTCODE_AND_TOWN.containsMatchIn(text) && !TOWN_LINE.containsMatchIn(text)

/** The largest print at the top of the page, unless it reads like a title or a greeting. */
private fun logo(top: List<TextLine>, page: List<TextLine>): String? {
    if (page.size < MIN_LINES_TO_COMPARE) return null
    val usualHeight = page.map(TextLine::height).sorted()[page.size / 2]
    return top
        .filter { it.height >= LOGO_PRINT * usualHeight && it.right - it.left > it.height }
        .filter { line -> line.text.trim().split(WHITESPACE).size <= MAX_LOGO_WORDS }
        .filter { line -> line.text.none(Char::isDigit) && !TITLE.containsMatchIn(line.text.simplified()) }
        .sortedByDescending(TextLine::height)
        .firstNotNullOfOrNull { line -> line.text.trim().takeIf { isName(it, isBrand = true) } }
}

/** The part of the line around one of the [signs]. */
private fun nameWithSign(text: String, vararg signs: Regex): String? =
    text.split(PART_SEPARATOR).map(String::trim).firstNotNullOfOrNull { part ->
        val legalForm = LEGAL_FORM.find(part)
        // What follows the legal form is no longer the name.
        val name = if (legalForm != null) part.substring(0, legalForm.range.last + 1) else part
        name.takeIf { signs.any { sign -> sign.containsMatchIn(if (sign === LEGAL_FORM) name else name.simplified()) } }
    }

/**
 * The address the document is sent to: a block that ends with postcode and town. The sender's own
 * address looks the same, but starts the page, or stands on the right or in the footer.
 */
private fun recipientLines(page: List<TextLine>, middle: Int): Set<TextLine> {
    val left = page.minOf(TextLine::left)
    val width = page.maxOf(TextLine::right) - left
    return page.filter { TOWN_LINE.containsMatchIn(it.text) }.flatMap { town ->
        val block = mutableListOf(town)
        while (block.size < MAX_ADDRESS_LINES) {
            val lowest = block.last()
            block += page.lastOrNull {
                it.bottom <= lowest.top + lowest.height / 2 && lowest.top - it.bottom <= lowest.height &&
                    it.left < lowest.right && it.right > lowest.left &&
                    !isOneLineAddress(it.text)
            } ?: break
        }
        val isRecipient = block.any { RECIPIENT_MARK.containsMatchIn(it.text.simplified()) } ||
            town.top < middle && town.left <= left + width / 4 && block.last() != page.first()
        if (isRecipient) block else emptyList()
    }.toSet()
}

private fun String.withoutLegalForm(): String {
    val name = replace(WHITESPACE, " ").trim()
    val end = LEGAL_FORM.findAll(name).lastOrNull { it.range.last == name.lastIndex } ?: return name
    // "Allianz Versicherungs-AG" makes no sense without its end.
    return if (name.getOrNull(end.range.first - 1) == '-') name
    else name.substring(0, end.range.first).trimEnd(' ', ',')
}

/** [isBrand] allows a single word in lower case. */
private fun isName(text: String, isBrand: Boolean): Boolean {
    val simplified = text.simplified()
    val words = text.split(WHITESPACE)
    val mayStartLowerCase = isBrand && words.size == 1 && text !in NAME_CONNECTORS
    return text.length in 2..MAX_NAME_LENGTH && text.any(Char::isLetter) && ':' !in text &&
        (mayStartLowerCase || !words.first().first().isLowerCase() &&
            words.all { word -> !word.first().isLowerCase() || word in NAME_CONNECTORS }) &&
        !NOT_A_NAME.containsMatchIn(simplified) &&
        !GENERIC.matches(simplified) &&
        !SERVICE_PROVIDER.containsMatchIn(simplified) &&
        !isKindHeading(text)
}

private const val LETTERHEAD_SHARE = 0.35
private const val LOGO_SHARE = 0.2
private const val LOGO_PRINT = 1.5
private const val MAX_LOGO_WORDS = 3
private const val MIN_LINES_TO_COMPARE = 5
private const val FOOTER_START = 0.8
private const val MAX_ADDRESS_LINES = 5
private const val MAX_NAME_LENGTH = 60

private val POSTCODE_AND_TOWN = Regex("""(?<!\d)(?:D-?\s?)?\d{5}\s*\p{L}""")
private val TOWN_LINE = Regex("""^\s*(?:D-?\s?)?\d{5}\s+\p{Lu}""")
private val PART_SEPARATOR = Regex("""\s*[·•|∙,]\s*|\s+[-–—*/]\s+""")
private val BULLET = Regex("[·•|∙]")
private val ADDRESS_SEPARATOR = Regex("""\s*[·•|∙,*]\s*|\s+[-–—/.]\s+""")

/** Matched against the original text, because "AG" and "kg" differ only in case. */
private val LEGAL_FORM = Regex(
    """(?<![\p{L}\d])(?:(?:(?:g?GmbH|GMBH|AG|UG|SE|Ltd\.?|B\.?V\.?)\s*)?&\s*Co\.?\s*(?:KGaA|KG|OHG)|""" +
        """g?GmbH|GMBH|mbH|AG|Aktiengesellschaft|KGaA|KG|OHG|SE|UG(?:\s*\(haftungsbeschränkt\))?|GbR|eG|""" +
        """PartG(?:\s?mbB)?|VVaG|V\.V\.a\.G\.|AöR|e\.\s?V\.?|e\.\s?K\.|Ltd\.?|Limited|LLC|Inc\.?|PLC|plc|""" +
        """B\.V\.|S\.A\.)(?![\p{L}\d])"""
)

// Below, everything is matched against simplified text, hence "burgeramt" for "Bürgeramt".
private val TELLING_WORD = Regex(
    """\b(?:finanzamt|hauptzollamt|bezirksamt|landratsamt|ordnungsamt|standesamt|burgeramt|jugendamt|""" +
        """sozialamt|versorgungsamt|\w*bundesamt|landesamt|bundeszentralamt|kreisverwaltung|landkreis|""" +
        """\w*stadt(?=\s)|\w*stadtverwaltung|stadtwerke|gemeinde(?:werke)?|jobcenter|agentur fur arbeit|""" +
        """\w*ministerium|\w*praxis|zahnarzt(?:in)?|dr\.?\s?med|\w*klinik|\w*klinikum|\w*krankenhaus|""" +
        """\w*apotheke|universitat|hochschule|\w*schule|\w*gymnasium|kita|kindergarten|""" +
        """\w*krankenkasse|aok|barmer|dak|ikk|\w*versicherung(?:en)?|\w*sparkasse|\w*bank|notar(?:in)?|""" +
        """rechtsanwalte?|rechtsanwaltin|steuerberater(?:in)?|\w*kanzlei|hausverwaltung|\w*verein|\w*verband|""" +
        """university|hospital|clinic|pharmacy|insurance|city of|council)\b"""
)
private val BANK = Regex("""bank|sparkasse|\b(?:iban|bic)\b""")

/** Words that say what the sender does, but not who it is. */
private val GENERIC = Regex(
    """\w*versicherung(?:en)?|krankenkasse|\w*praxis|zahnarzt(?:in)?|dr\.?\s?med\.?|klinik|klinikum|krankenhaus|""" +
        """apotheke|bank|sparkasse|finanzamt|jobcenter|stadtwerke|gemeinde|schule|kita|kindergarten|universitat|""" +
        """hochschule|notar(?:in)?|rechtsanwalte?|rechtsanwaltin|steuerberater(?:in)?|\w*kanzlei|hausverwaltung|""" +
        """verein|verband|insurance|hospital|clinic|pharmacy|university|council"""
)
private val NOT_A_NAME = Regex(
    """^(?:ihre?r?|unsere?r?|meine?|wir|sie|die|der|das|eine?|mitglied|kunde|bei|an|herrn?|frau|familie|firma|""" +
        """empfanger|your|our|mr|mrs|ms|to|registergericht|sitz|geschaftsfuhr\w*|vorstand|zahlung\w*)\b|\bhrb\b"""
)
/** Large print that says what the page is, not who sent it. */
private val TITLE = Regex(
    """\b(?:\w*(?:ung|ungen|ion|ionen|liste|plan|protokoll|zeugnis|urkunde|antrag|formular|ausweis|bericht|""" +
        """ubersicht|notizen?|hinweise?|schreiben|brief|programm|karte|vertrag|abrechnung|rechnung)|""" +
        """willkommen|gluckwunsch|danke|hallo|guten|liebe[rs]?|sehr|seite|page|menu|lebenslauf|kopie|original|""" +
        """welcome|notice|report|list|thank|dear)\b"""
)
private val RECIPIENT_MARK = Regex(
    """^(?:herrn?|frau|familie|eheleute|firma|an|mr|mrs|ms)\b|""" +
        """^(?:rechnung an|rechnungsadresse|rechnungsanschrift|lieferadresse|lieferanschrift|empfanger|kunde|""" +
        """bill to|ship to|deliver to)\b"""
)

/** They bill or mail for the sender and are never the sender themselves. */
private val SERVICE_PROVIDER =
    Regex("""verrechnungsstelle|abrechnungs(?:zentrum|stelle|service|gesellschaft)|\bpvs\b""")

private val NAME_CONNECTORS =
    setOf("und", "für", "fur", "der", "des", "die", "den", "von", "vom", "am", "an", "im", "in", "zu", "zur", "med.", "dent.",
        "and", "of", "for", "the")
