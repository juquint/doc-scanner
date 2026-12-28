package com.quint.docscanner

import androidx.annotation.StringRes
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.recognition.kindToStore
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class DocumentDateField(@param:StringRes val label: Int) {
    DOCUMENT_DATE(R.string.date_field_document),
    CREATED_AT(R.string.date_field_added),
    UPDATED_AT(R.string.date_field_updated)
}

data class DocumentDateFilter(
    val field: DocumentDateField,
    val from: LocalDate,
    val untilExclusive: LocalDate
) {
    init {
        require(untilExclusive > from) { "The end date must be after the start date" }
    }
}

enum class DocumentSortOrder(@param:StringRes val label: Int) {
    FILE_NEWEST(R.string.sort_file_newest),
    FILE_OLDEST(R.string.sort_file_oldest),
    DOCUMENT_DATE_NEWEST(R.string.sort_document_date_newest),
    DOCUMENT_DATE_OLDEST(R.string.sort_document_date_oldest),
    CREATED_NEWEST(R.string.sort_added_newest),
    CREATED_OLDEST(R.string.sort_added_oldest),
    UPDATED_NEWEST(R.string.sort_updated_newest),
    UPDATED_OLDEST(R.string.sort_updated_oldest),
    NAME_ASCENDING(R.string.sort_name_ascending),
    NAME_DESCENDING(R.string.sort_name_descending)
}

data class DocumentSearchFilter(
    val query: String = "",
    val folderName: String? = null,
    val dateFilter: DocumentDateFilter? = null,
    val sortOrder: DocumentSortOrder = DocumentSortOrder.FILE_NEWEST,
    val kinds: DetailFilter = DetailFilter(),
    val senders: DetailFilter = DetailFilter()
) {
    /** How many filters are active, apart from the folder. Each of them is a chip below the folders. */
    val activeFilters: Int get() = listOf(dateFilter != null, kinds.isActive, senders.isActive).count { it }

    /** Without the search and all filters, but in the same order. */
    fun reset() = DocumentSearchFilter(sortOrder = sortOrder)
}

/** `assets/backup-page.html` filters and sorts by the same rules: change both. */
fun filterAndSortDocuments(
    documents: List<ArchiveDocument>,
    filter: DocumentSearchFilter,
    zoneId: ZoneId = ZoneId.systemDefault()
): List<ArchiveDocument> {
    val words = SearchWord.wordsOf(filter.query)
    return documents.filter { it.passes(filter, zoneId) && it.wordsMissing(words).isEmpty() }.sortedBy(filter.sortOrder)
}

/**
 * The documents that the search finds only with their text, so none that [filterAndSortDocuments] finds
 * in the same [documents]. Each comes with the first place of the first word that its fields lack.
 * [texts] has what was read so far, by [ArchiveDocument.metadataId].
 */
fun findInTexts(
    documents: List<ArchiveDocument>,
    filter: DocumentSearchFilter,
    texts: Map<Long, DocumentText>,
    zoneId: ZoneId = ZoneId.systemDefault()
): List<TextMatch> = matchesWithText(documents, filter, zoneId) { document, words ->
    texts[document.metadataId]?.find(document.wordsMissing(words))
}

/**
 * Those of [matches] that [findInTexts] would still find in [documents], which were listed again since.
 * A document whose fields lack other words now is left out, because its text has to be searched for
 * them. So is one that needs no text any more.
 */
fun matchesStillIn(
    documents: List<ArchiveDocument>,
    filter: DocumentSearchFilter,
    matches: List<TextMatch>,
    zoneId: ZoneId = ZoneId.systemDefault()
): List<TextMatch> {
    val matchesById = matches.filter { it.document.metadataId != null }.associateBy { it.document.metadataId }
    return matchesWithText(documents, filter, zoneId) { document, words ->
        matchesById[document.metadataId]
            ?.takeIf { it.document.wordsMissing(words) == document.wordsMissing(words) }
            ?.passage
    }
}

/** The documents for which [passageIn] finds the words of the search, in the order of [filter]. */
private fun matchesWithText(
    documents: List<ArchiveDocument>,
    filter: DocumentSearchFilter,
    zoneId: ZoneId,
    passageIn: (ArchiveDocument, List<SearchWord>) -> Passage?
): List<TextMatch> {
    val words = SearchWord.wordsOf(filter.query)
    return documents.filter { it.passes(filter, zoneId) }
        .sortedBy(filter.sortOrder)
        .mapNotNull { document -> passageIn(document, words)?.let { TextMatch(document, it) } }
}

/** Whether all filters let the document through, whatever the search says. */
private fun ArchiveDocument.passes(filter: DocumentSearchFilter, zoneId: ZoneId): Boolean =
    (filter.folderName == null || folderName == filter.folderName) &&
        filter.kinds.matches(kind?.let(::kindToStore)) &&
        filter.senders.matches(sender) &&
        matchesDateFilter(this, filter.dateFilter, zoneId)

private fun List<ArchiveDocument>.sortedBy(order: DocumentSortOrder): List<ArchiveDocument> {
    val matching = this
    return when (order) {
        DocumentSortOrder.FILE_NEWEST -> matching.sortedByDescending(ArchiveDocument::lastModified)
        DocumentSortOrder.FILE_OLDEST -> matching.sortedBy(ArchiveDocument::lastModified)
        DocumentSortOrder.DOCUMENT_DATE_NEWEST -> matching.sortedWith(
            compareByDescending<ArchiveDocument> { it.documentDate != null }
                .thenByDescending { it.documentDate }
        )
        DocumentSortOrder.DOCUMENT_DATE_OLDEST -> matching.sortedWith(
            compareByDescending<ArchiveDocument> { it.documentDate != null }
                .thenBy { it.documentDate }
        )
        DocumentSortOrder.CREATED_NEWEST -> matching.sortedWith(nullableTimestampComparator(true) { it.createdAt })
        DocumentSortOrder.CREATED_OLDEST -> matching.sortedWith(nullableTimestampComparator(false) { it.createdAt })
        DocumentSortOrder.UPDATED_NEWEST -> matching.sortedWith(nullableTimestampComparator(true) { it.updatedAt })
        DocumentSortOrder.UPDATED_OLDEST -> matching.sortedWith(nullableTimestampComparator(false) { it.updatedAt })
        DocumentSortOrder.NAME_ASCENDING -> matching.sortedBy { it.name.lowercase() }
        DocumentSortOrder.NAME_DESCENDING -> matching.sortedByDescending { it.name.lowercase() }
    }
}

/** Those of [words] that occur in none of the fields, not even as the term of the other language. */
private fun ArchiveDocument.wordsMissing(words: List<SearchWord>): List<SearchWord> {
    if (words.isEmpty()) return words
    val fields = listOfNotNull(name, folderName, kind?.let(::kindToStore), sender).map(::SearchableText)
    return words.filterNot { word ->
        fields.any { word in it } ||
            // The words of the term may stand anywhere, like those that the user types.
            word.translations.any { term -> term.all { part -> fields.any { it.find(part) != null } } }
    }
}

/** Some computers, such as Macs, store an "ü" in a file name as "u" and a separate mark. */
fun String.withWholeUmlauts(): String = Normalizer.normalize(this, Normalizer.Form.NFC)

private fun matchesDateFilter(
    document: ArchiveDocument,
    filter: DocumentDateFilter?,
    zoneId: ZoneId
): Boolean {
    if (filter == null) return true
    val date = when (filter.field) {
        DocumentDateField.DOCUMENT_DATE -> document.documentDate
        DocumentDateField.CREATED_AT -> document.createdAt?.toLocalDate(zoneId)
        DocumentDateField.UPDATED_AT -> document.updatedAt?.toLocalDate(zoneId)
    } ?: return false
    return date >= filter.from && date < filter.untilExclusive
}

private fun Long.toLocalDate(zoneId: ZoneId): LocalDate =
    Instant.ofEpochMilli(this).atZone(zoneId).toLocalDate()

private fun nullableTimestampComparator(
    descending: Boolean,
    selector: (ArchiveDocument) -> Long?
): Comparator<ArchiveDocument> = Comparator { left, right ->
    val leftValue = selector(left)
    val rightValue = selector(right)
    when {
        leftValue == null && rightValue == null -> 0
        leftValue == null -> 1
        rightValue == null -> -1
        descending -> rightValue.compareTo(leftValue)
        else -> leftValue.compareTo(rightValue)
    }
}
