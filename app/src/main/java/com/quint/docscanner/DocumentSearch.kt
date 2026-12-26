package com.quint.docscanner

import androidx.annotation.StringRes
import com.quint.docscanner.data.ArchiveDocument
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
    /** Whether a filter is active that the row of chips below the folders shows. */
    val hasActiveChip: Boolean get() = dateFilter != null || kinds.isActive || senders.isActive

    /** Without the search and all filters, but in the same order. */
    fun reset() = DocumentSearchFilter(sortOrder = sortOrder)
}

fun filterAndSortDocuments(
    documents: List<ArchiveDocument>,
    filter: DocumentSearchFilter,
    zoneId: ZoneId = ZoneId.systemDefault()
): List<ArchiveDocument> {
    val words = filter.query.withWholeUmlauts().split(WHITESPACE).filter(String::isNotEmpty)
    val matching = documents.filter { document ->
        (filter.folderName == null || document.folderName == filter.folderName) &&
            words.all(document::mentions) &&
            filter.kinds.matches(document.kind) &&
            filter.senders.matches(document.sender) &&
            matchesDateFilter(document, filter.dateFilter, zoneId)
    }

    return when (filter.sortOrder) {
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

private val WHITESPACE = Regex("""\s+""")

private fun ArchiveDocument.mentions(word: String): Boolean =
    listOfNotNull(name, folderName, kind, sender).any { it.withWholeUmlauts().contains(word, ignoreCase = true) }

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
