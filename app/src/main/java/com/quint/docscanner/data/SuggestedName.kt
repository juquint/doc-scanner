package com.quint.docscanner.data

/**
 * The name for a new scan, made of the [details] that are known. Without any, it is [fallback]. Gets
 * a number if one of [takenNames] is already called that.
 */
fun suggestName(
    details: DocumentDetails,
    fallback: String,
    takenNames: Collection<String>
): String {
    val content = listOfNotNull(details.kind, details.sender)
        .map { it.withoutForbiddenCharacters() }
        .filter { it.isNotEmpty() }
    if (details.date == null && content.isEmpty()) return fallback
    // LocalDate prints as yyyy-MM-dd.
    val name = (listOfNotNull(details.date?.toString()) + content.ifEmpty { listOf("Dokument") })
        .joinToString(" ")
    return firstFreeName(name, takenNames)
}

/** [name], with a number if one of [takenNames] is already called that. */
internal fun firstFreeName(name: String, takenNames: Collection<String>): String =
    (sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$name ($it)" }).first { candidate ->
        val fileName = DocumentNamePolicy.normalizePdfName(candidate)
        takenNames.none { it.equals(fileName, ignoreCase = true) }
    }

internal fun String.withoutForbiddenCharacters() =
    replace(Regex("""\s*[/\\:|]\s*"""), "-").replace(Regex("""[*?"<>\p{Cc}]"""), "").trim(' ', '-')
