package com.quint.docscanner.recognition

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import java.time.LocalDate

/** Invented pages, laid out like the real thing: A4 at 200 dpi, 1654 x 2339 pixels. */
class WholePageTest {
    @Test
    fun `utility bill with logo, address window and footer`() = check(
        RecognizedDocument(LocalDate.of(2026, 12, 3), "Rechnung", "Stadtwerke Musterstadt"),
        TextLine("STADTWERKE", 1150, 90, 1500, 150),
        TextLine("Energie für Ihre Region", 1150, 160, 1500, 185),
        TextLine("Stadtwerke Musterstadt GmbH · Werkstr. 1 · 12345 Musterstadt", 160, 380, 800, 400),
        TextLine("Herrn", 160, 430, 260, 460),
        TextLine("Max Mustermann", 160, 470, 450, 500),
        TextLine("Hauptstraße 5", 160, 510, 400, 540),
        TextLine("12345 Musterstadt", 160, 550, 480, 580),
        TextLine("Kundennummer", 1050, 430, 1280, 460), TextLine("4711 0815", 1320, 430, 1500, 460),
        TextLine("Vertrag 998877", 1050, 470, 1300, 500),
        TextLine("Datum", 1050, 510, 1150, 540), TextLine("03.12.2026", 1320, 510, 1500, 540),
        TextLine("Ihre Stromrechnung", 160, 760, 600, 805),
        TextLine("Sehr geehrter Herr Mustermann,", 160, 860, 650, 890),
        TextLine("für den Zeitraum vom 01.11.2026 bis 30.11.2026 berechnen wir Ihnen:", 160, 920, 1300, 950),
        TextLine("Gesamtbetrag", 160, 1100, 400, 1130), TextLine("84,20 EUR", 1300, 1100, 1500, 1130),
        TextLine("Stadtwerke Musterstadt GmbH", 160, 2180, 450, 2200),
        TextLine("Sparkasse Musterstadt", 700, 2180, 950, 2200),
        TextLine("Geschäftsführer: Erika Beispiel", 1150, 2180, 1450, 2200)
    )

    @Test
    fun `tax assessment`() = check(
        RecognizedDocument(LocalDate.of(2026, 5, 12), "Steuerbescheid", "Finanzamt Musterstadt"),
        TextLine("Finanzamt Musterstadt", 160, 100, 520, 135),
        TextLine("Steuernummer 12/345/67890", 160, 145, 600, 175),
        TextLine("12345 Musterstadt, 12.05.2026", 1000, 100, 1500, 135),
        TextLine("Finanzamt Musterstadt, Amtsweg 3, 12345 Musterstadt", 160, 380, 800, 400),
        TextLine("Herrn und Frau", 160, 430, 400, 460),
        TextLine("Max und Erika Mustermann", 160, 470, 600, 500),
        TextLine("Hauptstr. 5", 160, 510, 400, 540),
        TextLine("12345 Musterstadt", 160, 550, 480, 580),
        TextLine("Bescheid für 2025 über", 900, 430, 1400, 470),
        TextLine("Einkommensteuer", 900, 480, 1300, 520),
        TextLine("und Solidaritätszuschlag", 900, 530, 1350, 570),
        TextLine("Festsetzung", 160, 800, 400, 830),
        TextLine("Commerzbank Musterstadt AG IBAN DE00 1234", 160, 2200, 800, 2225)
    )

    @Test
    fun `till receipt`() = check(
        RecognizedDocument(LocalDate.of(2026, 12, 5), "Kassenbon", "Muster Markt"),
        TextLine("MUSTER", 250, 20, 550, 110),
        TextLine("Muster Markt GmbH", 260, 130, 540, 160),
        TextLine("Hauptstr. 12", 300, 170, 500, 200),
        TextLine("12345 Musterstadt", 270, 210, 530, 240),
        TextLine("Vollmilch", 60, 320, 220, 350), TextLine("1,19 A", 640, 320, 740, 350),
        TextLine("Brot", 60, 360, 150, 390), TextLine("2,49 A", 640, 360, 740, 390),
        TextLine("SUMME EUR", 60, 440, 250, 480), TextLine("3,68", 660, 440, 740, 480),
        TextLine("05.12.2026 14:12 Bon-Nr.:4711", 60, 560, 600, 590),
        TextLine("TSE-Signatur: abcdef", 60, 650, 500, 680),
        TextLine("Vielen Dank für Ihren Einkauf", 200, 760, 600, 790)
    )

    @Test
    fun `reminder that lists an open invoice`() = check(
        RecognizedDocument(LocalDate.of(2026, 12, 10), "Mahnung", "Möbel Beispiel"),
        TextLine("Möbel Beispiel GmbH & Co. KG", 900, 90, 1500, 140),
        TextLine("Max Mustermann", 160, 470, 450, 500),
        TextLine("Hauptstr. 5", 160, 510, 400, 540),
        TextLine("12345 Musterstadt", 160, 550, 480, 580),
        TextLine("Musterstadt, den 10.12.2026", 1000, 620, 1500, 650),
        TextLine("2. Mahnung", 160, 760, 420, 795),
        TextLine("Leider konnten wir zu folgender Rechnung keinen Zahlungseingang feststellen:", 160, 900, 1400, 930),
        TextLine("Rechnung 2026-88", 160, 1000, 500, 1030), TextLine("vom 02.11.2026", 600, 1000, 850, 1030),
        TextLine("Bitte zahlen Sie bis zum 20.12.2026.", 160, 1100, 900, 1130)
    )

    @Test
    fun `tenancy agreement between private persons`() = check(
        RecognizedDocument(null, "Mietvertrag", null),
        TextLine("Mietvertrag", 600, 100, 1050, 170),
        TextLine("Zwischen", 160, 260, 320, 290),
        TextLine("Erika Beispiel, Gartenweg 2, 12345 Musterstadt", 160, 310, 900, 340),
        TextLine("- Vermieter -", 160, 350, 350, 380),
        TextLine("und", 160, 390, 220, 420),
        TextLine("Max Mustermann, Hauptstr. 5, 12345 Musterstadt", 160, 430, 900, 460),
        TextLine("- Mieter -", 160, 470, 330, 500),
        TextLine("§ 1 Mietsache", 160, 600, 400, 640),
        TextLine("§ 2 Kündigung", 160, 1200, 400, 1240)
    )

    private fun check(expected: RecognizedDocument, vararg page: TextLine) = runTest {
        val recognizer = DocumentRecognizer({ page.toList() }, { LocalDate.of(2026, 12, 23) })
        assertEquals(expected, recognizer.recognize(listOf(mock())))
    }
}
