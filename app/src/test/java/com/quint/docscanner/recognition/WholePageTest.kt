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

    @Test
    fun `sender line whose dots were misread, with a branch in the footer`() {
        listOf(
            "MUKL e.V. · Mitgliederservice · 54321 Beispielstadt", "MUKL e.V. Mitgliederservice 54321 Beispielstadt",
            "MUKL e.V.. Mitgliederservice. 54321 Beispielstadt", "MUKL e.V.-Mitgliederservice-54321 Beispielstadt"
        ).forEach { senderLine ->
            check(
                RecognizedDocument(null, "Rechnung", "MUKL"),
                TextLine("MUKL", 1111, 243, 1276, 306),
                TextLine(senderLine, 178, 413, 505, 440),
                TextLine("*1037*", 220, 445, 330, 470),
                TextLine("Max Mustermann", 220, 475, 420, 505),
                TextLine("Hauptstr. 5", 220, 510, 360, 540),
                TextLine("12345 Musterstadt", 220, 545, 440, 575),
                TextLine("Rechnung", 1140, 545, 1290, 585),
                TextLine("Zeitraum", 177, 740, 283, 764),
                TextLine("01.06.21 - 31.05.22", 176, 764, 384, 792),
                TextLine("heute erhalten Sie die Beitragsrechnung für Ihre Mitgliedschaft.", 178, 1108, 734, 1134),
                TextLine("Mit freundlichen Grüßen", 186, 1552, 434, 1581),
                TextLine("MUKL-Geschäftsstelle", 190, 1836, 408, 1867),
                TextLine("Nordland e.V.", 190, 1867, 322, 1898),
                TextLine("Nebenstr. 39-41", 192, 1896, 464, 1926),
                TextLine("23456 Nebenstadt", 191, 1926, 390, 1955),
                TextLine("www.mukl.example/regional", 192, 2133, 422, 2174)
            )
        }
    }

    @Test
    fun `sender and recipient live in the same town`() = check(
        RecognizedDocument(LocalDate.of(2024, 2, 1), "Verbrauchsabrechnung", "Stadtwerke St. Muster"),
        TextLine("REGIONALE", 1286, 203, 1442, 226),
        TextLine("STADTWERKE", 1196, 231, 1406, 261),
        TextLine("ST. MUSTER", 1297, 265, 1484, 294),
        TextLine("Stadtwerke St. Muster GmbH · Werkstr. 1 · 12345 St. Muster", 164, 373, 797, 401),
        TextLine("Max Mustermann", 164, 560, 400, 590),
        TextLine("Hauptstr. 5", 164, 595, 330, 625),
        TextLine("12345 St. Muster", 164, 630, 380, 660),
        TextLine("Datum: 01.02.2024", 982, 445, 1164, 471),
        TextLine("Verbrauchsabrechnung 2023", 150, 872, 562, 905),
        TextLine("Bruttobetrag", 1317, 1064, 1471, 1096),
        TextLine("Text", 164, 2100, 400, 2130)
    )

    @Test
    fun `contract with a company that writes itself in lower case`() = check(
        RecognizedDocument(LocalDate.of(2019, 7, 15), "Vertrag", "bspl+"),
        TextLine("bspl+", 895, 422, 1151, 509),
        TextLine("W e r k v e r t r a g  B a c h e l o r a r b e i t", 405, 611, 997, 661),
        TextLine("zwischen", 651, 712, 753, 742),
        TextLine("bspl+ GmbH", 634, 764, 770, 790),
        TextLine("Kaiserstr. 170 - 174", 580, 788, 820, 818),
        TextLine("12345 St. Muster", 610, 813, 794, 846),
        TextLine("(im nachfolgenden „Gesellschaft“ genannt)", 484, 864, 924, 900),
        TextLine("Max Mustermann", 610, 1000, 800, 1030),
        TextLine("Hauptstr. 5", 640, 1030, 780, 1060),
        TextLine("12345 St. Muster", 610, 1060, 794, 1090),
        TextLine("wird folgende Vereinbarung geschlossen:", 484, 1185, 914, 1216),
        TextLine("bspl+ GmbH, 15.07.2019", 207, 1873, 411, 1899)
    )

    @Test
    fun `statement with nothing but a logo`() = check(
        RecognizedDocument(LocalDate.of(2024, 7, 29), "Abrechnung", "MUSTRONA"),
        TextLine("MUSTRONA", 1145, 32, 1543, 85),
        TextLine("Ergänzende Informationen in der Abrechnung", 75, 80, 920, 135),
        TextLine("Abrechnungsdatum:", 917, 225, 1131, 252), TextLine("29.07.2024", 1196, 221, 1311, 251),
        TextLine("Abrechnungszeitraum:", 917, 258, 1156, 285),
        TextLine("01.01.2023 - 31.12.2023", 1197, 254, 1437, 282),
        TextLine("Max Mustermann", 100, 290, 330, 317),
        TextLine("Hauptstr. 5", 100, 325, 280, 352),
        TextLine("12345 Musterstadt", 100, 360, 340, 387),
        TextLine("40682911_60_11", 33, 1070, 56, 1217),
        TextLine("Vorjahreszeitraum", 187, 1070, 309, 1087),
        TextLine("Seite 6 von 7", 1365, 2175, 1498, 2211)
    )

    private fun check(expected: RecognizedDocument, vararg page: TextLine) = runTest {
        val recognizer = DocumentRecognizer({ page.toList() }, { LocalDate.of(2026, 12, 23) })
        val recognized = recognizer.recognize(listOf(mock()))
        assertEquals(expected, recognized.copy(senderMarks = emptyList()))
    }
}
