package com.quint.docscanner.recognition

import com.quint.docscanner.TextLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class KindTest {
    @Test
    fun `every kind of the list has a German and an English term of its own`() {
        assertEquals(28, RECOGNIZED_KINDS.size)
        val terms = RECOGNIZED_KINDS.flatMap { listOf(it.german, it.english) }

        assertEquals(emptyList<String>(), terms.filter(String::isBlank))
        assertEquals(56, terms.map { it.lowercase() }.toSet().size)
    }

    @Test
    fun `either term names the kind, whatever its case`() {
        listOf("Mietvertrag", "Rental agreement", " RENTAL agreement ", "mietVERTRAG").forEach {
            assertEquals(it, "Mietvertrag", kindToStore(it))
            assertEquals(it, "Mietvertrag", kindShownIn(TextLanguage.GERMAN, it))
            assertEquals(it, "Rental agreement", kindShownIn(TextLanguage.ENGLISH, it))
        }
        assertSame(Kind.of("Invoice"), Kind.of("Rechnung"))
    }

    @Test
    fun `a kind of the user's own is neither translated nor respelled`() {
        listOf("spendenBRIEF", "Invoice copy", "Dokument", "").forEach {
            assertNull(it, Kind.of(it))
            assertEquals(it, kindToStore(it))
            TextLanguage.entries.forEach { language -> assertEquals(it, kindShownIn(language, it)) }
        }
    }
}
