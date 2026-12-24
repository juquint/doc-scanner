package com.quint.docscanner.data

import java.time.LocalDate

/**
 * The name for a new scan, made of the parts that are known. Without any, it is [fallback]. Gets a
 * number if one of [takenNames] is already called that.
 */
fun suggestName(
    documentDate: LocalDate?,
    kind: String?,
    sender: String?,
    fallback: String,
    takenNames: Collection<String>
): String {
    val content = listOfNotNull(kind, sender)
        .map { it.withoutForbiddenCharacters() }
        .filter { it.isNotEmpty() }
    if (documentDate == null && content.isEmpty()) return fallback
    // LocalDate prints as yyyy-MM-dd.
    val name = (listOfNotNull(documentDate?.toString()) + content.ifEmpty { listOf("Dokument") })
        .joinToString(" ")
    return (sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$name ($it)" }).first { candidate ->
        val fileName = DocumentNamePolicy.normalizePdfName(candidate)
        takenNames.none { it.equals(fileName, ignoreCase = true) }
    }
}

private fun String.withoutForbiddenCharacters() =
    replace(Regex("""\s*[/\\:|]\s*"""), "-").replace(Regex("""[*?"<>\p{Cc}]"""), "").trim(' ', '-')
