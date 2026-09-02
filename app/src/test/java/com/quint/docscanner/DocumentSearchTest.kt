package com.quint.docscanner

import android.net.Uri
import com.quint.docscanner.data.ArchiveDocument
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import java.time.LocalDate
import java.time.ZoneOffset

class DocumentSearchTest {
    @Test
    fun `june document-date filter includes entire month and excludes missing dates`() {
        val first = document("First.pdf", documentDate = LocalDate.of(2025, 6, 1))
        val last = document("Last.pdf", documentDate = LocalDate.of(2025, 6, 30))
        val july = document("July.pdf", documentDate = LocalDate.of(2025, 7, 1))
        val missing = document("Missing.pdf")

        val result = filterAndSortDocuments(
            listOf(first, last, july, missing),
            DocumentSearchFilter(
                dateFilter = DocumentDateFilter(
                    DocumentDateField.DOCUMENT_DATE,
                    LocalDate.of(2025, 6, 1),
                    LocalDate.of(2025, 7, 1)
                )
            ),
            ZoneOffset.UTC
        )

        assertEquals(setOf(first, last), result.toSet())
    }

    @Test
    fun `created and updated filters use their respective timestamps`() {
        val june15 = LocalDate.of(2025, 6, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val july15 = LocalDate.of(2025, 7, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val createdInJune = document("Created.pdf", createdAt = june15, updatedAt = july15)
        val updatedInJune = document("Updated.pdf", createdAt = july15, updatedAt = june15)
        val juneRange = LocalDate.of(2025, 6, 1) to LocalDate.of(2025, 7, 1)

        val createdResult = filterAndSortDocuments(
            listOf(createdInJune, updatedInJune),
            DocumentSearchFilter(
                dateFilter = DocumentDateFilter(
                    DocumentDateField.CREATED_AT,
                    juneRange.first,
                    juneRange.second
                )
            ),
            ZoneOffset.UTC
        )
        val updatedResult = filterAndSortDocuments(
            listOf(createdInJune, updatedInJune),
            DocumentSearchFilter(
                dateFilter = DocumentDateFilter(
                    DocumentDateField.UPDATED_AT,
                    juneRange.first,
                    juneRange.second
                )
            ),
            ZoneOffset.UTC
        )

        assertEquals(listOf(createdInJune), createdResult)
        assertEquals(listOf(updatedInJune), updatedResult)
    }

    @Test
    fun `text folder and date filters are combined`() {
        val matching = document(
            "Car policy.pdf",
            folder = "Insurance",
            documentDate = LocalDate.of(2025, 6, 10)
        )
        val wrongFolder = matching.copy(folderName = "Taxes")
        val wrongTitle = matching.copy(name = "Home policy.pdf")
        val filter = DocumentSearchFilter(
            query = "Car",
            folderName = "Insurance",
            dateFilter = DocumentDateFilter(
                DocumentDateField.DOCUMENT_DATE,
                LocalDate.of(2025, 6, 1),
                LocalDate.of(2025, 7, 1)
            )
        )

        assertEquals(
            listOf(matching),
            filterAndSortDocuments(listOf(matching, wrongFolder, wrongTitle), filter)
        )
    }

    @Test
    fun `documents without selected sort date are placed last`() {
        val older = document("Older.pdf", documentDate = LocalDate.of(2025, 1, 1))
        val newer = document("Newer.pdf", documentDate = LocalDate.of(2025, 2, 1))
        val missing = document("Missing.pdf")

        assertEquals(
            listOf(newer, older, missing),
            filterAndSortDocuments(
                listOf(missing, older, newer),
                DocumentSearchFilter(sortOrder = DocumentSortOrder.DOCUMENT_DATE_NEWEST)
            )
        )
        assertEquals(
            listOf(older, newer, missing),
            filterAndSortDocuments(
                listOf(missing, newer, older),
                DocumentSearchFilter(sortOrder = DocumentSortOrder.DOCUMENT_DATE_OLDEST)
            )
        )
    }

    private fun document(
        name: String,
        folder: String = "Insurance",
        documentDate: LocalDate? = null,
        createdAt: Long? = null,
        updatedAt: Long? = null
    ) = ArchiveDocument(
        name = name,
        uri = mock(Uri::class.java),
        lastModified = 1L,
        folderName = folder,
        documentDate = documentDate,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}
