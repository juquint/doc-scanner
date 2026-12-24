package com.quint.docscanner.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SenderFinderTest {
    @Test
    fun `a letterhead with a clear sign names the sender`() {
        mapOf(
            "Stadtwerke Berlin GmbH" to "Stadtwerke Berlin",
            "Müller & Söhne GmbH & Co. KG" to "Müller & Söhne",
            "Muster Energie AG" to "Muster Energie",
            "Mieterverein Musterstadt e. V." to "Mieterverein Musterstadt",
            "Turnverein Musterstadt e.V." to "Turnverein Musterstadt",
            "Allianz Versicherungs-AG" to "Allianz Versicherungs-AG",
            "Bücher Beispiel GmbH - Ihr Partner für Bücher" to "Bücher Beispiel",
            "Finanzamt Musterstadt" to "Finanzamt Musterstadt",
            "Stadt Köln" to "Stadt Köln",
            "Praxis Dr. Eva Beispiel" to "Praxis Dr. Eva Beispiel",
            "Dr. med. Eva Beispiel" to "Dr. med. Eva Beispiel",
            "Muster Krankenkasse" to "Muster Krankenkasse",
            "Agentur für Arbeit Musterstadt" to "Agentur für Arbeit Musterstadt"
        ).forEach { (line, sender) -> assertEquals(line, sender, find(line, "Rechnung", "Text", "Text")) }
    }

    @Test
    fun `without a clear sign there is no sender`() {
        listOf(
            "Handschriftliche Notiz", "Willkommen", "Krankenkasse", "Rentenversicherung", "2 kg Mehl",
            "Ihre Krankenkasse", "Rechnung der Muster GmbH", "Wir sind die Muster GmbH", "Gesamt 12,00", ""
        ).forEach { assertNull(it, find(it, "Text", "Text", "Text")) }
        assertNull(find())
    }

    @Test
    fun `the sender line above the address field comes first`() {
        assertEquals(
            "Eva Beispiel",
            find(
                "Muster Bank", "Eva Beispiel · Musterweg 1 · 10115 Berlin", "Max Mustermann",
                "Hauptstr. 5", "50667 Köln"
            )
        )
        assertEquals("Muster Telefon", find("Muster Telefon GmbH, 53171 Bonn", "Herr Max Mustermann"))
    }

    @Test
    fun `the recipient is never the sender`() {
        // A company as recipient, below a letterhead without a sign.
        val lines = listOf(
            TextLine("mustershop", 900, 0, 1200, 40),
            TextLine("Empfang Muster GmbH", 100, 300, 500, 330),
            TextLine("Hauptstr. 5", 100, 340, 400, 370),
            TextLine("50667 Köln", 100, 380, 400, 410),
            TextLine("Rechnung", 100, 700, 400, 740),
            TextLine("Leistung für Empfang Muster GmbH", 100, 900, 800, 940),
            TextLine("Danke", 100, 1500, 400, 1540)
        )
        assertNull(findSender(lines))
        assertNull(find("Rechnung an", "Empfang Muster GmbH", "Hauptstr. 5", "50667 Köln", "Text", "Text"))
        assertNull(find("Herr Max Muster, Hauptstr. 5, 50667 Köln"))
        assertEquals("Shop Beispiel", findSender(lines + TextLine("Shop Beispiel GmbH", 100, 1550, 600, 1580)))
    }

    @Test
    fun `an address at the top of the page belongs to the sender`() {
        assertEquals("Muster Markt", find("Muster Markt GmbH", "Hauptstr. 5", "50667 Köln", "Brot 2,49", "Summe 2,49"))
    }

    @Test
    fun `the footer names the sender but its bank does not`() {
        val body = Array(12) { "Text" }
        assertEquals("Muster Druck", find("Logo", *body, "Muster Bank AG IBAN DE00", "Muster Druck GmbH"))
        assertNull(find("Logo", *body, "Muster Bank AG", "Finanzamt Musterstadt"))
    }

    @Test
    fun `companies mentioned in the text do not count`() {
        assertNull(find("Logo", "Text", "Text", "Text", "Andere Muster GmbH", "Text", "Text", "Text"))
    }

    @Test
    fun `a billing service is not the sender`() {
        assertEquals("Praxis Beispiel", find("Ärztliche Verrechnungsstelle Muster GmbH", "Praxis Beispiel", "a", "b", "c", "d"))
    }

    @Test
    fun `a logo names the sender before the footer does`() {
        assertEquals("MUSTRONA", findSender(pageWithLargePrint("MUSTRONA") + TextLine("Nordland e.V.", 100, 1960, 500, 1990)))
        assertEquals("bspl+", findSender(pageWithLargePrint("bspl+")))
    }

    @Test
    fun `other large print at the top is no logo`() {
        listOf(
            "Willkommen", "Wichtige Mitteilung", "Hausordnung", "Rechnung", "Kundeninformation", "12.500",
            "Ergänzende Informationen für alle Kunden", "Einkaufsliste", "Seite 1", "Ihre Karte"
        ).forEach { assertNull(it, findSender(pageWithLargePrint(it))) }
        // Too little text to tell what is large, as on a handwritten note.
        assertNull(findSender(listOf(TextLine("Milch", 100, 0, 400, 90), TextLine("Brot", 100, 100, 300, 130))))
    }

    private fun pageWithLargePrint(text: String) = listOf(TextLine(text, 900, 0, 1300, 60)) +
        List(20) { TextLine("Text", 100, 300 + it * 80, 900, 330 + it * 80) }

    /** Lines below each other, as on a letter. */
    private fun find(vararg lines: String) =
        findSender(lines.mapIndexed { i, text -> TextLine(text, 100, i * 60, 900, i * 60 + 40) })
}
