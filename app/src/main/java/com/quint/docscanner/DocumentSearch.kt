package com.quint.docscanner

import com.quint.docscanner.data.ArchiveDocument
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class DocumentDateField(val label: String) {
    DOCUMENT_DATE("Document date"),
    CREATED_AT("Added date"),
    UPDATED_AT("Updated date")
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

enum class DocumentSortOrder(val label: String) {
    FILE_NEWEST("File: newest"),
    FILE_OLDEST("File: oldest"),
    DOCUMENT_DATE_NEWEST("Document date: newest"),
    DOCUMENT_DATE_OLDEST("Document date: oldest"),
    CREATED_NEWEST("Added: newest"),
    CREATED_OLDEST("Added: oldest"),
    UPDATED_NEWEST("Updated: newest"),
    UPDATED_OLDEST("Updated: oldest"),
    NAME_ASCENDING("Name A–Z"),
    NAME_DESCENDING("Name Z–A")
}

data class DocumentSearchFilter(
    val query: String = "",
    val folderName: String? = null,
    val dateFilter: DocumentDateFilter? = null,
    val sortOrder: DocumentSortOrder = DocumentSortOrder.FILE_NEWEST
)

fun filterAndSortDocuments(
    documents: List<ArchiveDocument>,
    filter: DocumentSearchFilter,
    zoneId: ZoneId = ZoneId.systemDefault()
): List<ArchiveDocument> {
    val query = filter.query.trim()
    val matching = documents.filter { document ->
        (filter.folderName == null || document.folderName == filter.folderName) &&
            (query.isEmpty() ||
                document.name.contains(query, ignoreCase = true) ||
                document.folderName?.contains(query, ignoreCase = true) == true) &&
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
