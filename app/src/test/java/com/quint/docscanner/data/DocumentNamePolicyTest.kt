package com.quint.docscanner.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentNamePolicyTest {
    @Test
    fun `adds pdf extension when it is missing`() {
        assertEquals("Insurance 2026.pdf", DocumentNamePolicy.normalizePdfName("Insurance 2026"))
    }

    @Test
    fun `preserves an existing extension regardless of case`() {
        assertEquals("Taxes.PDF", DocumentNamePolicy.normalizePdfName("Taxes.PDF"))
    }

    @Test
    fun `trims surrounding whitespace`() {
        assertEquals("Medical.pdf", DocumentNamePolicy.normalizePdfName("  Medical  "))
    }

    @Test
    fun `rejects empty or whitespace-only names`() {
        assertThrows(ArchiveException::class.java) {
            DocumentNamePolicy.normalizePdfName("   ")
        }
    }

    @Test
    fun `rejects names that consist of the extension only`() {
        listOf(".pdf", ".PDF", "  .pdf ").forEach { name ->
            assertThrows(name, ArchiveException::class.java) { DocumentNamePolicy.normalizePdfName(name) }
        }
    }

    @Test
    fun `rejects path separators`() {
        assertThrows(ArchiveException::class.java) {
            DocumentNamePolicy.normalizePdfName("Taxes/2026")
        }
        assertThrows(ArchiveException::class.java) {
            DocumentNamePolicy.normalizePdfName("Taxes\\2026")
        }
    }
}
