package com.quint.docscanner

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class SavedSearchFilterTest {
    @Test
    fun theWholeSearch_isRestored() {
        val filter = DocumentSearchFilter(
            query = "policy",
            folderName = "Insurance",
            dateFilter = DocumentDateFilter(
                DocumentDateField.CREATED_AT, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1)
            ),
            sortOrder = DocumentSortOrder.NAME_DESCENDING,
            // Null stands for documents without one.
            kinds = DetailFilter("Rechnung", null),
            senders = DetailFilter("Musterfunk")
        )

        assertEquals(filter, searchFilterFrom(filter.toBundle()))
        assertEquals(DocumentSearchFilter(), searchFilterFrom(DocumentSearchFilter().toBundle()))
    }
}
