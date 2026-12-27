package com.quint.docscanner.recognition

/**
 * Finds the kind of a document in its headings and subject lines. Running text never counts,
 * because letters often mention other documents.
 */
fun findKind(lines: List<TextLine>): String? {
    val page = lines.normalized()
    val headings = page.mapNotNull { line -> kindHeading(line.text)?.let { line to it } }
    val usualHeight = page.map(TextLine::height).sorted().getOrElse(page.size / 2) { 0 }
    val (_, best) = headings.minWithOrNull(
        compareBy(
            { (line, _) -> line.height < LARGE_PRINT * usualHeight },
            { (_, heading) -> heading.mayMeanAnother },
            { (line, _) -> line.top }
        )
    ) ?: return KIND_MARKS.firstOrNull { (_, mark) ->
        page.any { mark.containsMatchIn(it.text.simplified()) }
    }?.first

    if (best.kind == "Bescheid" && page.any { isTaxSubject(it.text.simplified()) }) return "Steuerbescheid"
    return headings.map { it.second.kind }.firstOrNull { MORE_SPECIFIC[it] == best.kind } ?: best.kind
}

/** Whether [text] names the document itself, such as "Ihre Rechnung Nr. 5". */
internal fun isKindHeading(text: String): Boolean = kindHeading(text) != null

/** [mayMeanAnother] when it could just as well refer to another document, as in "Angebot Nr. 5". */
private class KindHeading(val kind: String, val mayMeanAnother: Boolean)

private fun kindHeading(line: String): KindHeading? {
    val text = line.trim().replace(LETTER_SPACED) { it.value.replace(" ", "") }.simplified()
        .replace(COPY_OF, "")
    if (text.split(WHITESPACE).size > MAX_HEADING_WORDS || SENTENCE_END.containsMatchIn(text)) return null
    val (kind, match) = KINDS
        .mapNotNull { (kind, pattern) -> pattern.find(text)?.let { kind.german to it } }
        // The first term is the heading. Of two at the same place, the list has the specific one first.
        .minByOrNull { (_, match) -> match.range.first } ?: return null
    val before = text.substring(0, match.range.first).split(NON_LETTERS).filter(String::isNotEmpty)
    if (before.size > MAX_WORDS_BEFORE || before.any(LEADS_ELSEWHERE::contains)) return null
    val isReference = REFERENCE.containsMatchIn(text.substring(match.range.last + 1))
    return KindHeading(kind, isReference && kind in OFTEN_REFERRED_TO)
}

/** Tax offices write "Bescheid für 2025 über" and put the tax on the next line. */
private fun isTaxSubject(text: String) =
    text.split(WHITESPACE).size <= MAX_HEADING_WORDS && TAX_SUBJECT.containsMatchIn(text)

private const val MAX_HEADING_WORDS = 9
private const val MAX_WORDS_BEFORE = 2
private const val LARGE_PRINT = 1.3

private val LETTER_SPACED = Regex("""(?<!\p{L})(?:\p{L} ){3,}\p{L}(?!\p{L})""")
private val NON_LETTERS = Regex("""[^\p{L}]+""")
private val SENTENCE_END = Regex("""(?<!\bnr)[.,;]\s*$""")
private val REFERENCE =
    Regex("""^\s*-?\s*(?:(?:nr|no|nummer|number|id)\b\.?)?\s*[:#]?\s*(?:vom\s|of\s|dated\s)?\s*[\w/-]*\d""")
private val LEADS_ELSEWHERE = setOf(
    "zu", "zur", "zum", "der", "die", "des", "dem", "den", "von", "vom", "mit", "fur", "per", "auf", "aus",
    "gegen", "keine", "kein", "ohne", "in", "im", "ab", "und", "oder", "als", "laut", "gemass", "bei",
    "to", "for", "of", "with", "no", "on", "the", "and", "or", "from", "by", "this"
)

private val COPY_OF = Regex("""^(?:ausdruck|kopie|duplikat|zweitschrift|copy)\s+(?:der|des|of)\s+(?:the\s+)?""")

// Below, everything is matched against simplified text, hence "kundigung" for "Kündigung".
// Recognition sometimes glues a number to the word, as in "Rechnung2026".
private fun term(pattern: String) = Regex("""\b(?:$pattern)(?!\p{L})""")

/**
 * The pattern need not match the English term: some of those only serve for showing, entering and
 * searching.
 *
 * The specific kind comes before the general one that also matches it.
 */
private val KINDS: List<Pair<Kind, Regex>> = listOf(
    Kind("Mahnung", "Payment reminder") to term("""\w*mahnung|zahlungserinnerung|payment reminder|overdue notice"""),
    Kind("Gutschrift", "Credit note") to term("""\w*gutschrift|credit note"""),
    Kind("Quittung", "Receipt") to term("""\w*quittung|receipt"""),
    Kind("Kassenbon", "Sales receipt") to term("""kassen-?(?:bon|beleg|zettel)"""),
    Kind("Angebot", "Quote") to term("""\w*angebot|kostenvoranschlag|quotation|quote"""),
    Kind("Auftragsbestätigung", "Order confirmation") to term("""(?:auftrags|bestell)bestatigung|order confirmation"""),
    Kind("Lieferschein", "Delivery note") to term("""lieferschein|delivery note|packing slip"""),
    Kind("Mietvertrag", "Rental agreement") to term("""\w*mietvertrag|(?:lease|rental|tenancy) agreement"""),
    Kind("Arbeitsvertrag", "Employment contract") to term("""\w*(?:arbeits|anstellungs)vertrag|employment (?:contract|agreement)"""),
    Kind("Kündigung", "Termination notice") to term("""\w*kundigung|(?:notice of )?termination|cancellation"""),
    Kind("Vertrag", "Contract") to term("""\w*vertrag|contract|agreement"""),
    Kind("Steuerbescheid", "Tax assessment") to term("""\w*steuer-?bescheid|tax assessment(?: notice)?"""),
    Kind("Bescheid", "Official notice") to term("""\w*bescheid"""),
    Kind("Lohnsteuerbescheinigung", "Wage tax certificate") to term("""lohnsteuer-?bescheinigung|wage tax certificate"""),
    Kind("Kontoauszug", "Account statement") to term("""\w*kontoauszug|(?:bank|account) statement|statement of account"""),
    Kind("Gehaltsabrechnung", "Payslip") to term(
        """(?:gehalts|lohn|entgelt|verdienst|bezuge)-?abrechnung|(?:lohn|gehalts)-?\s*(?:und|/)\s*\w+abrechnung|""" +
            """abrechnung der brutto\W*netto-?bezuge|pay ?slip|salary statement"""
    ),
    Kind("Verbrauchsabrechnung", "Utility bill") to term("""(?:\w*verbrauchs|jahres|strom|gas|wasser|energie)-?abrechnung"""),
    Kind("Arbeitszeugnis", "Employment reference") to term("""(?:arbeits|zwischen)zeugnis|employment reference"""),
    Kind("Versicherungsschein", "Insurance policy") to term("""versicherungs(?:schein|police)|insurance policy|certificate of insurance"""),
    Kind("Beitragsrechnung", "Premium invoice") to term("""beitragsrechnung|premium invoice"""),
    Kind("Nebenkostenabrechnung", "Service charge statement") to term(
        """(?:neben|betriebs|heiz)kosten-?abrechnung|(?:service charge|utility) statement"""
    ),
    Kind("Arztbrief", "Medical letter") to term("""arztbrief|(?:entlassungs|entlass)(?:brief|bericht)|doctor's letter"""),
    Kind("Befund", "Medical report") to term("""\w*befund(?:bericht)?|medical report"""),
    Kind("Rezept", "Prescription") to term("""\w*rezept|prescription"""),
    Kind("Arbeitsunfähigkeitsbescheinigung", "Sick note") to
        term("""arbeitsunfahigkeits-?bescheinigung|sick note"""),
    Kind("Bescheinigung", "Certificate") to term("""\w*bescheinigung|certificate"""),
    Kind("Abrechnung", "Statement") to term("""\w*abrechnung"""),
    // Not "Berechnung" and the like.
    Kind("Rechnung", "Invoice") to term("""\w*(?<!ab|be|an|um|ver)rechnung|invoice""")
)

/** The fixed list. The user can enter other kinds, but only these are recognised. */
val RECOGNIZED_KINDS: List<Kind> = KINDS.map { (kind, _) -> kind }

private val MORE_SPECIFIC = mapOf(
    "Mietvertrag" to "Vertrag",
    "Arbeitsvertrag" to "Vertrag",
    "Steuerbescheid" to "Bescheid",
    "Beitragsrechnung" to "Rechnung",
    "Gehaltsabrechnung" to "Abrechnung",
    "Nebenkostenabrechnung" to "Abrechnung",
    "Verbrauchsabrechnung" to "Abrechnung",
    "Lohnsteuerbescheinigung" to "Bescheinigung",
    "Arbeitsunfähigkeitsbescheinigung" to "Bescheinigung"
)

/** Other documents list these with their number, for example an invoice its delivery note. */
private val OFTEN_REFERRED_TO =
    setOf("Lieferschein", "Auftragsbestätigung", "Angebot", "Vertrag", "Versicherungsschein")

private val TAX_SUBJECT =
    Regex("""^\W*(?:uber\s+)?(?:die\s+)?(?:einkommen|umsatz|gewerbe|grund|korperschaft|kraftfahrzeug)-?steuer\b""")

/** Words that give the kind away on pages without a telling heading. */
private val KIND_MARKS = listOf(
    // Tills print a security signature or a receipt number, but rarely the word "Kassenbon".
    "Kassenbon" to Regex("""\b(?:bon-?\s?nr|tse[- ]?(?:signatur|transaktion|seriennummer|start|stop))\b"""),
    "Abrechnung" to Regex("""\babrechnungsdatum\b""")
)
