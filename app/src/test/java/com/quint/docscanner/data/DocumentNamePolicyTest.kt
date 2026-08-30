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
        assertThrows(IllegalArgumentException::class.java) {
            DocumentNamePolicy.normalizePdfName("   ")
        }
    }

    @Test
    fun `rejects path separators`() {
        assertThrows(IllegalArgumentException::class.java) {
            DocumentNamePolicy.normalizePdfName("Taxes/2026")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentNamePolicy.normalizePdfName("Taxes\\2026")
        }
    }
}
