package com.quint.docscanner.recognition

import com.quint.docscanner.TextLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class KindTest {
    @Test
    fun `every kind of the list has a German and an English term of its own`() {
        val expected = mapOf(
            "Rechnung" to "Invoice",
            "Mahnung" to "Payment reminder",
            "Gutschrift" to "Credit note",
            "Quittung" to "Receipt",
            "Kassenbon" to "Sales receipt",
            "Angebot" to "Quote",
            "Auftragsbestätigung" to "Order confirmation",
            "Lieferschein" to "Delivery note",
            "Vertrag" to "Contract",
            "Mietvertrag" to "Rental agreement",
            "Arbeitsvertrag" to "Employment contract",
            "Kündigung" to "Termination notice",
            "Bescheid" to "Official notice",
            "Steuerbescheid" to "Tax assessment",
            "Lohnsteuerbescheinigung" to "Wage tax certificate",
            "Kontoauszug" to "Account statement",
            "Gehaltsabrechnung" to "Payslip",
            "Arbeitszeugnis" to "Employment reference",
            "Versicherungsschein" to "Insurance policy",
            "Beitragsrechnung" to "Premium invoice",
            "Nebenkostenabrechnung" to "Service charge statement",
            "Verbrauchsabrechnung" to "Utility bill",
            "Abrechnung" to "Statement",
            "Arztbrief" to "Medical letter",
            "Befund" to "Medical report",
            "Rezept" to "Prescription",
            "Arbeitsunfähigkeitsbescheinigung" to "Sick note",
            "Bescheinigung" to "Certificate"
        )
        assertEquals(expected, RECOGNIZED_KINDS.associate { it.german to it.english })
        assertEquals(expected.size, RECOGNIZED_KINDS.size)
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
        // As in text pasted from a PDF or a Mac.
        assertEquals("Gutschrift", kindToStore("Credit\u00A0note"))
        assertEquals("Kündigung", kindToStore("Ku\u0308ndigung"))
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
