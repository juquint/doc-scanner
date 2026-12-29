package com.quint.docscanner.data

import com.quint.docscanner.TextLanguage
import com.quint.docscanner.recognition.kindShownIn
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Stands in suggested names if neither kind nor sender is known. The search treats both words like the
 * two terms of a kind.
 */
fun documentTermIn(language: TextLanguage): String = when (language) {
    TextLanguage.GERMAN -> "Dokument"
    TextLanguage.ENGLISH -> "Document"
}

/** The name for a scan about which nothing else is known. */
fun scanTimeName(scannedAt: LocalDateTime, language: TextLanguage): String =
    "${SCAN_TIME_FORMAT.format(scannedAt)}_${documentTermIn(language).lowercase()}.pdf"

private val SCAN_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss")

/**
 * The name for a new scan in [language], made of the [details] that are known. Without any, it is
 * [fallback]. Gets a number if one of [takenNames] is already called that.
 */
fun suggestName(
    details: DocumentDetails,
    fallback: String,
    takenNames: Collection<String>,
    language: TextLanguage
): String {
    val content = listOfNotNull(details.kind?.let { kindShownIn(language, it) }, details.sender)
        .map { it.withoutForbiddenCharacters() }
        .filter { it.isNotEmpty() }
    if (details.date == null && content.isEmpty()) return fallback
    // LocalDate prints as yyyy-MM-dd.
    val name = (listOfNotNull(details.date?.toString()) + content.ifEmpty { listOf(documentTermIn(language)) })
        .joinToString(" ")
    // As when saving, or a taken name could look free.
    return firstFreeName(DocumentNamePolicy.cleanScanName(name), takenNames)
}

/** [name], with a number if one of [takenNames] is already called that. */
internal fun firstFreeName(name: String, takenNames: Collection<String>): String =
    (sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$name ($it)" }).first { candidate ->
        val fileName = DocumentNamePolicy.withExtension(candidate)
        takenNames.none { it.equals(fileName, ignoreCase = true) }
    }

internal fun String.withoutForbiddenCharacters() =
    replace(Regex("""\s*[/\\:|]\s*"""), "-").replace(Regex("""[*?"<>\p{Cc}]"""), "").trim { it.isWhitespace() || it == '-' }
