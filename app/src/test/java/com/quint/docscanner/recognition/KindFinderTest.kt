package com.quint.docscanner.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KindFinderTest {
    @Test
    fun `German headings give their kind`() {
        mapOf(
            "Rechnung" to "Rechnung", "RECHNUNG Nr. 2026-17" to "Rechnung", "R E C H N U N G" to "Rechnung",
            "Ihre Stromrechnung für November 2026" to "Rechnung", "Rechnung Nr." to "Rechnung", "Rechnung2026" to "Rechnung",
            "1. Mahnung" to "Mahnung", "Zahlungserinnerung" to "Mahnung", "Rechnungsgutschrift" to "Gutschrift",
            "Quittung" to "Quittung", "Kassenbeleg" to "Kassenbon", "Angebot Nr. 5" to "Angebot",
            "Auftragsbestätigung" to "Auftragsbestätigung", "Auftragsbestatigung" to "Auftragsbestätigung",
            "Lieferschein" to "Lieferschein", "Kaufvertrag" to "Vertrag", "Wohnraummietvertrag" to "Mietvertrag",
            "Unbefristeter Arbeitsvertrag" to "Arbeitsvertrag",
            "Betreff: Kündigung meines Vertrags Nr. 12" to "Kündigung", "Gebührenbescheid" to "Bescheid",
            "Einkommensteuerbescheid für 2025" to "Steuerbescheid",
            "Ausdruck der elektronischen Lohnsteuerbescheinigung für 2025" to "Lohnsteuerbescheinigung",
            "Elektronische Lohnsteuerbescheinigung" to "Lohnsteuerbescheinigung",
            "Kontoauszug 11/2026" to "Kontoauszug", "Entgeltabrechnung" to "Gehaltsabrechnung",
            "Lohn- und Gehaltsabrechnung" to "Gehaltsabrechnung", "Arbeitszeugnis" to "Arbeitszeugnis",
            "Versicherungsschein" to "Versicherungsschein", "Beitragsrechnung 2026" to "Beitragsrechnung",
            "Betriebskostenabrechnung 2025" to "Nebenkostenabrechnung", "Arztbrief" to "Arztbrief",
            "Befundbericht" to "Befund", "Privatrezept" to "Rezept",
            "Arbeitsunfähigkeitsbescheinigung" to "Arbeitsunfähigkeitsbescheinigung",
            "Meldebescheinigung" to "Bescheinigung", "Jahresabrechnung 2025" to "Verbrauchsabrechnung",
            "Reisekostenabrechnung" to "Abrechnung"
        ).forEach { (heading, kind) -> assertEquals(heading, kind, find(heading)) }
    }

    @Test
    fun `English headings give the German kind`() {
        mapOf(
            "Invoice" to "Rechnung", "TAX INVOICE #42" to "Rechnung", "Payment reminder" to "Mahnung",
            "Receipt" to "Quittung", "Employment contract" to "Arbeitsvertrag", "Bank statement" to "Kontoauszug",
            "Payslip" to "Gehaltsabrechnung", "Insurance policy" to "Versicherungsschein"
        ).forEach { (heading, kind) -> assertEquals(heading, kind, find(heading)) }
    }

    @Test
    fun `words that only contain a kind do not count`() {
        listOf(
            "Rechnungsnummer: 5", "Rechnungsdatum 03.12.2026", "Vertragsnummer 12", "Berechnung",
            "Hallo Welt", ""
        ).forEach { assertNull(it, find(it)) }
    }

    @Test
    fun `running text does not count`() {
        assertNull(find("Bitte überweisen Sie den Betrag aus der Rechnung innerhalb von 14 Tagen"))
        assertNull(find("Zahlung der Rechnung"))
        assertNull(find("Rechnung wurde bereits bezahlt."))
        assertNull(find("Widerspruch gegen Bescheid"))
    }

    @Test
    fun `the heading in large print wins`() {
        val lines = listOf(
            TextLine("Quittung", 100, 0, 300, 30),
            TextLine("Rechnung", 100, 200, 500, 260),
            TextLine("Position", 100, 300, 300, 330),
            TextLine("Betrag", 100, 350, 300, 380)
        )
        assertEquals("Rechnung", findKind(lines))
    }

    @Test
    fun `a reference to another document gives way`() {
        assertEquals("Rechnung", find("Lieferschein Nr. 77", "Auftragsbestätigung vom 01.12.2026", "Rechnung Nr. 5"))
        assertEquals("Lieferschein", find("Lieferschein Nr. 77"))
    }

    @Test
    fun `the topmost heading wins otherwise`() {
        assertEquals("Mahnung", find("Mahnung", "Rechnung 4711"))
    }

    @Test
    fun `the more specific kind wins`() {
        assertEquals("Mietvertrag", find("Vertrag", "Mietvertrag"))
        assertEquals("Steuerbescheid", find("Finanzamt Musterstadt", "Bescheid für 2025 über", "Einkommensteuer"))
        assertEquals("Bescheid", find("Bescheid", "Sie zahlen darauf auch Einkommensteuer."))
    }

    @Test
    fun `a till receipt is known by its receipt number or signature`() {
        assertEquals("Kassenbon", find("Musterladen", "Brot 2,49", "Bon-Nr. 1234"))
        assertEquals("Kassenbon", find("Musterladen", "Brot 2,49", "TSE-Signatur: abc"))
    }

    /** Lines below each other in the same size. */
    private fun find(vararg lines: String) =
        findKind(lines.mapIndexed { i, text -> TextLine(text, 100, i * 60, 900, i * 60 + 40) })
}
