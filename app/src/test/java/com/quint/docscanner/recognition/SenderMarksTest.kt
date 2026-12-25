package com.quint.docscanner.recognition

import com.quint.docscanner.recognition.SenderMarkType.DOMAIN
import com.quint.docscanner.recognition.SenderMarkType.IBAN
import com.quint.docscanner.recognition.SenderMarkType.RECOGNIZED_SENDER
import com.quint.docscanner.recognition.SenderMarkType.VAT_ID
import org.junit.Assert.assertEquals
import org.junit.Test

class SenderMarksTest {
    @Test
    fun `a letter shows its marks in the order in which they count`() {
        assertEquals(
            listOf(
                SenderMark(VAT_ID, "DE123456789"),
                SenderMark(IBAN, "DE89370400440532013000"),
                SenderMark(DOMAIN, "musterfunk.de"),
                SenderMark(RECOGNIZED_SENDER, "MUSTERFUNK")
            ),
            findSenderMarks(
                lines(
                    "Musterfunk GmbH", "www.musterfunk.de", "Bank: IBAN DE89 3704 0044 0532 0130 00 BIC MUSTDEFF",
                    "USt-IdNr.: DE123456789"
                ),
                recognizedSender = "MUSTERFUNK"
            )
        )
    }

    @Test
    fun `VAT IDs are found with and without spaces, also from other countries`() {
        mapOf(
            "USt-IdNr. DE123456789" to "DE123456789",
            "DE 123 456 789" to "DE123456789",
            "Umsatzsteuer-ID: de123456789, Amtsgericht Musterstadt" to "DE123456789",
            "USt-IdNr. DE123456789 12345 Musterstadt" to "DE123456789",
            "UID: ATU12345678" to "ATU12345678",
            "VAT No. NL123456789B01" to "NL123456789B01",
            "VAT ID IE 1234567X" to "IE1234567X"
        ).forEach { (line, id) -> assertEquals(line, listOf(SenderMark(VAT_ID, id)), marks(line)) }
    }

    @Test
    fun `VAT IDs from other countries are found however they are grouped`() {
        mapOf(
            "UID: ATU 12345678" to "ATU12345678",
            "UID: AT U12345678, FN 123456a" to "ATU12345678",
            "UID-Nr. AT U 12 345 678 Musterstadt" to "ATU12345678",
            "UID ATU 12345678 1010 Wien" to "ATU12345678",
            "VAT No. NL 123456789 B01" to "NL123456789B01",
            "VAT No. NL 1234.56.789.B01" to null,
            "VAT ID IE 1234567 XA" to "IE1234567XA",
            "VAT BE 0123 456 789" to "BE0123456789",
            "VAT FR 12 345 678 901" to "FR12345678901",
            "VAT GB 123 4567 89" to "GB123456789",
            "VAT ES B12345678" to "ESB12345678",
            "VAT CZ1234567890" to "CZ1234567890",
            "VAT IT 12345678901 / PL 123-456-78-90" to "IT12345678901",
            "UID: ATU 1234567" to null,
            "UID: ATU 123456789" to null,
            "VAT included at 12345678 items" to null
        ).forEach { (line, id) ->
            assertEquals(line, listOfNotNull(id?.let { SenderMark(VAT_ID, it) }), marks(line))
        }
    }

    @Test
    fun `the country of a VAT ID is read letter by letter`() {
        assertVatIds("XI123456789", "VAT No. XI 123456789")
        assertVatIds("XI123456789012", "VAT No. XI123456789012")
        listOf("inkl. 19 % MwSt., Auftrag BI 123456789", "VAT BI 123456789", "VAT AI123456789012")
            .forEach { assertVatIds(null, it) }
    }

    @Test
    fun `a German VAT ID is found in any grouping after its label only`() {
        listOf(
            "DE 12 34 56 789", "DE 12 3456789", "DE12 3456 789", "DE 1 2 3 4 5 6 7 8 9", "DE 1234 56789, Amtsgericht Musterstadt"
        ).forEach {
            assertVatIds("DE123456789", "USt-IdNr.: $it")
            assertVatIds("DE123456789", "Umsatzsteuer-Identifikationsnummer $it")
            assertVatIds(null, it)
            assertVatIds(null, "inkl. 19 % MwSt., Auftrag $it")
        }
        assertVatIds("DE123456789", "USt-IdNr. DE 123 456 789 12345 Musterstadt")
        assertVatIds("DE123456789", "USt-IdNr.DE123456789")
        assertVatIds("DE123456789", "USt-IdNr.DE 123 456 789 12345 Musterstadt")
        assertVatIds("DE123456789", "USt-ldNr. DE 12 3456789")
    }

    @Test
    fun `the legal reference and N° may stand between a label and its VAT ID`() {
        val label = "Umsatzsteuer-Identifikationsnummer"
        listOf(
            "$label gem. § 27a UStG: ATU12345678", "$label gemäß § 27 a Umsatzsteuergesetz: ATU 12345678",
            "USt-IdNr. nach §27a UStG ATU12345678", "USt-IdNr. (§ 27a UStG): ATU12345678"
        ).forEach { assertVatIds("ATU12345678", it) }
        listOf("VAT N° FR12345678901", "VAT N°: FR 12 345678901", "VAT Nº FR12345678901").forEach { assertVatIds("FR12345678901", it) }
        listOf(
            "inkl. MwSt. gem. § 27a UStG FI 12345678", "$label gem. § 27a UStG, Auftrag FI 12345678", "USt-IdNr. gem. FI 12345678",
            "USt-IdNr. § 14 UStG FI 12345678", "VAT N FR12345678901"
        ).forEach { assertVatIds(null, it) }
    }

    @Test
    fun `a German VAT ID is found after a label that only says ID number`() {
        listOf(
            "EG-Ident-Nr. DE123456789", "Id.-Nr. DE123456789", "Tax ID No. DE123456789", "IdNr.DE 123 456 789", "Ident.-Nr. DE 123456789",
            "Musterfunk GmbH, Id.-Nr. DE123456789", "HRB 1234 Id.-Nr. DE123456789 12345 Musterstadt", "Musterfunk GmbH Steuer-ID Nr. DE123456789"
        ).forEach { assertVatIds("DE123456789", it) }
        listOf(
            "Kunden-ID Nr. DE123456789", "Kunden ID-Nr. DE123456789", "Kd.-Id.-Nr. DE123456789", "Customer ID No. DE123456789",
            "Auftrags-Ident-Nr. DE123456789", "Artikel-Nr. DE123456789", "Id.-Nr. des Kunden. DE123456789", "Covid Nr. DE123456789",
            "Gläubiger-ID Nr. DE98ZZZ09999999999", "Id.-Nr. DE98ZZZ09999999999",
            // The personal tax ID has eleven digits.
            "Steuer-ID Nr. DE12345678901", "Steuer-ID Nr. DE 12 345 678 901", "Steuer-ID Nr. DE 123 456 789 01", "Steuer-Id.-Nr. 12345678901",
            "Id.-Nr. DE 089 123456", "Id.-Nr. FI 12345678", "Id.-Nr. ATU12345678", "Id.-Nr. siehe musterfunk.de 123456789"
        ).forEach { assertVatIds(null, it) }
    }

    @Test
    fun `what follows a VAT ID does not become part of it`() {
        mapOf(
            "BG 123 456 7890" to "BG1234567890",
            "BG123456789 1 Seite" to "BG123456789",
            "BG 123 456 789 1 Seite" to null,
            "CZ 123 45 678 12.03.2026" to null,
            "GB123456789 123 High Street" to "GB123456789",
            "GB 123 4567 89 123" to null,
            "IE 1234567X A Street" to "IE1234567X",
            "IE 1234567 X A Street" to null,
            "RO12345 1010 Wien" to "RO12345",
            "FR 12 345 678 901 75001 Paris" to null
        ).forEach { (text, id) -> assertVatIds(id, "VAT No. $text") }
    }

    @Test
    fun `a number after another word than the label is no VAT ID`() {
        val texts = listOf(
            "Auftrag FI 12345678", "Kunde SI 12345678", "Best.-Nr. ES 1234567 A", "bis Fr 12 03 2026 123", "Tel. AT 0221 123456",
            "Betrag 1 234 567 890 EUR", "Steuernummer 12/345/67890", "St.-Nr. DE 12 345 6789", "Rechnung Nr. IT 12345678901"
        )
        for (label in listOf("inkl. 19 % MwSt.", "zzgl. USt", "VAT", "UID:", "USt-IdNr.:", "USt-IdNr. DE123456789,"))
            for (text in texts) assertVatIds("DE123456789".takeIf { it in label }, "$label $text")
        assertVatIds(null, "inkl. MwSt. FI 12345678")
    }

    @Test
    fun `no part of an IBAN is a VAT ID`() {
        assertVatIds("CZ12345678", "VAT: CZ12345678 IBAN: CZ65 0800 0000 1920 0014 5399")
        assertVatIds("BE0123456789", "VAT BE 0123.456.789 IBAN BE68 5390 0754 7034 / VAT BE 0123 456 789")
        listOf(
            "VAT BE68 5390 0754 7034", "VAT PL61 1090 1014 0000 0712 1981 2874", "VAT: SK31 1200 0000 1987 4263 7541",
            "VAT BE6853900754 7034",
            // Misread, so the checksum does not help.
            "VAT / IBAN: CZ65 0800 0000 1920 0014 5390", "VAT BE68 5390 0754 7O34", "VAT PL61 1090 1014 0000 07",
            // It goes on in the next line.
            "VAT PL61 1090 1014", "VAT BE68 5390 0754 BIC MUSTBEBB",
            "USt-IdNr. / IBAN: DE89 3704 004 0532 0130 00", "USt-IdNr.: DE89 370 0044 0532 0130 00",
            "USt-IdNr., IBAN DE893704004 40532013001", "IBAN: DE893704004"
        ).forEach { assertVatIds(null, it) }
    }

    @Test
    fun `other numbers are no VAT ID`() {
        listOf(
            "Steuernummer 12/345/67890", "St.-Nr. 123456789", "Steuer-Nr. DE12/345/678", "DE1234567890",
            "Gläubiger-ID DE98ZZZ09999999999", "Auftrag ATU12345678", "Kundennummer 123 456 789", "Modell 123456789"
        ).forEach { assertEquals(it, emptyList<SenderMark>(), marks(it)) }
    }

    @Test
    fun `the ending of an address does not start a VAT ID`() {
        val addresses = listOf(
            "www.musterfunk.de", "info@musterfunk.de", "https://musterfunk.de", "Mehr auf musterfunk.de",
            "WWW.MUSTERFUNK.DE", "Musterfunk.DE", "muster-funk24.de", "covid.de",
            // Misread: a space in the address, or no dot.
            "musterfunk. de", "www.musterfunk. de", "info@musterfunk .de", "www. musterfunk . de", "www.musterfunk de", "info@musterfunk,de"
        )
        val numbers = listOf(" 089 123456-0", " 030 123 456 78", " 123456789", "089123456", " 123 456 789")
        for (address in addresses) for (number in numbers) {
            assertVatIds(null, address + number)
            assertVatIds(null, "USt-IdNr. siehe $address$number")
            assertVatIds("DE123456789", "USt-IdNr. DE123456789 $address$number")
        }
    }

    @Test
    fun `the ending of an address does not start an IBAN`() {
        // Phone and fax happen to have the right length and checksum.
        val numbers = "0221 123456 0221 123481"
        listOf("www.musterfunk.de", "info@musterfunk.de", "musterfunk.de", "www.musterfunk. de", "www.musterfunk de").forEach {
            assertEquals(it, emptyList<SenderMark>(), marks("$it $numbers").filter { it.type == IBAN })
        }
        listOf(
            "IBAN.DE89 3704 0044 0532 0130 00", "IBAN-Nr.DE89 3704 0044 0532 0130 00", "Musterbank Köln. DE89 3704 0044 0532 0130 00",
            "www.musterfunk.com DE89370400440532013000"
        ).forEach { assertEquals(it, listOf(SenderMark(IBAN, "DE89370400440532013000")), marks(it).filter { it.type == IBAN }) }
    }

    @Test
    fun `other parts of a footer are no VAT ID or IBAN`() {
        assertVatIds(null, "Hotline DE 089 123456, AT 01 123456")
        assertVatIds(null, "www.service.musterfunk de 030 123 456 78")
        // As long as an IBAN with the word after it, and with a matching checksum.
        assertEquals(listOf(SenderMark(VAT_ID, "DE123456704")), marks("USt-IdNr. DE123456704 Amtsgericht Musterstadt"))
    }

    @Test
    fun `IBANs are found however they are written`() {
        mapOf(
            "DE89 3704 0044 0532 0130 00" to "DE89370400440532013000",
            "IBAN:DE89370400440532013000" to "DE89370400440532013000",
            "IBAN DE 89 37040044 0532013000 BIC MUSTDEFF" to "DE89370400440532013000",
            "iban de89 3704 0044 0532 0130 00" to "DE89370400440532013000",
            "IBAN NL91 ABNA 0417 1643 00" to "NL91ABNA0417164300",
            "IBAN AT61 1904 3002 3457 3201" to "AT611904300234573201"
        ).forEach { (line, iban) -> assertEquals(line, listOf(SenderMark(IBAN, iban)), marks(line)) }
        assertEquals(
            listOf("DE89370400440532013000", "NL91ABNA0417164300"),
            marks("DE89 3704 0044 0532 0130 00 / IBAN NL91 ABNA 0417 1643 00").map { it.value }
        )
    }

    @Test
    fun `an IBAN from another country is found right after the word IBAN only`() {
        listOf(
            "IBAN NL91 ABNA 0417 1643 00", "IBAN: NL91ABNA0417164300", "IBANNL91ABNA0417164300", "IBAN-Nr.NL91 ABNA 0417 1643 00",
            "IBAN-Nr.: NL91 ABNA 0417 1643 00", "IBAN No. NL91 ABNA 0417 1643 00", "IBAN Nummer NL91 ABNA 0417 1643 00",
            "Bank Account Number (IBAN): NL91 ABNA 0417 1643 00 BIC ABNANL2A"
        ).forEach { assertEquals(it, listOf(SenderMark(IBAN, "NL91ABNA0417164300")), marks(it)) }
        listOf(
            // Not IBANs, but with the right length and checksum.
            "No 90 Baker Street", "Order No 2812345678901", "IBAN siehe Rechnung, Order No 2812345678901",
            "NL91 ABNA 0417 1643 00", "BIC ABNANL2A NL91 ABNA 0417 1643 00", "Liban NL91 ABNA 0417 1643 00"
        ).forEach { assertEquals(it, emptyList<SenderMark>(), marks(it)) }
    }

    @Test
    fun `a word after a missing space does not hide a German IBAN`() {
        listOf("IBAN DE89 3704 0044 0532 0130 00BIC MUSTDEFF", "DE89370400440532013000BIC: MUSTDEFF")
            .forEach { assertEquals(it, listOf(SenderMark(IBAN, "DE89370400440532013000")), marks(it)) }
        listOf("DE89 3704 0044 0532 0130 01BIC", "DE89 3704 0044 0532 0130 0BIC", "IBAN NL91 ABNA 0417 1643 00BIC")
            .forEach { assertEquals(it, emptyList<SenderMark>(), marks(it)) }
    }

    @Test
    fun `an IBAN that was misread is ignored`() {
        listOf(
            "IBAN DE89 3704 0044 0532 0130 01", "IBAN DE98370400440532013000", "IBAN DE89 3704 0044 0532 0130",
            "IBAN DE89 3704 0044 0532 0130 001", "IBAN DE89 3704 O044 0532 0130 00", "IBAN DE00 1234"
        ).forEach { assertEquals(it, emptyList<SenderMark>(), marks(it)) }
    }

    @Test
    fun `domains come from web and email addresses, without subdomains`() {
        mapOf(
            "www.musterfunk.de" to "musterfunk.de",
            "WWW.Musterfunk.DE/Hilfe" to "musterfunk.de",
            "https://service.kunden.musterfunk.de/login.html" to "musterfunk.de",
            "Mehr auf musterfunk.de." to "musterfunk.de",
            "E-Mail: max.info@mail.musterfunk.de" to "musterfunk.de",
            "info@stadt-köln.example" to "stadt-köln.example",
            "www.muster.co.uk" to "muster.co.uk",
            "help@service.muster.co.uk" to "muster.co.uk"
        ).forEach { (line, domain) -> assertEquals(line, listOf(SenderMark(DOMAIN, domain)), marks(line)) }
        assertEquals(1, marks("www.musterfunk.de", "info@musterfunk.de").size)
    }

    @Test
    fun `a word after a missing space does not become part of the domain`() {
        mapOf(
            "Besuchen Sie www.musterfunk.de.Bitte beachten" to "musterfunk.de",
            "info@musterfunk.de.Tel. 0221 123" to "musterfunk.de",
            "https://service.musterfunk.de.Bitte beachten" to "musterfunk.de",
            "WWW.MUSTERFUNK.DE.BITTE BEACHTEN" to "musterfunk.de",
            "www.musterfunk.de.oder" to "musterfunk.de",
            // These words could be an ending themselves.
            "www.musterfunk.de.Info" to "musterfunk.de",
            "www.musterfunk.com.Im Juli" to "musterfunk.com",
            "www.muster.co.uk.Bitte" to "muster.co.uk",
            "www.musterfunk.shop.Bitte" to "musterfunk.shop",
            "www.musterstadt.bayern.Bitte" to "musterstadt.bayern",
            "info@musterfunk.deTel. 0221 123" to "musterfunk.de",
            // Reads the same with a subdomain before the ending "info", but that is rarer.
            "www.musterstadt.bayern.Info" to "musterstadt.bayern",
            "www.service.musterfunk.Info" to "service.musterfunk"
        ).forEach { (line, domain) -> assertEquals(line, listOf(SenderMark(DOMAIN, domain)), marks(line)) }
        assertEquals(emptyList<SenderMark>(), marks("praxis@web.de.Tel. 0221 123"))
    }

    @Test
    fun `text around an address does not change its domain`() {
        val addresses = listOf(
            "www.musterfunk.de", "www.service.musterfunk.de", "https://musterfunk.de", "https://service.musterfunk.de",
            "info@musterfunk.de", "info@mail.musterfunk.de"
        )
        val following = listOf(
            "0221 123", "0221/123", "0221-123", "0221.123", ".0221 123", ".12.Mai", "-Portal", "Tel.0221", "Tel0221",
            ".T-Shirts", ".Bitte", ".", "...", ". Bitte", ",", ":", ";", ")", "!", "/", "/Hilfe", "/hilfe/konto.html",
            "/?von=beispiel.com", "?von=beispiel.com", "#beispiel.com", "/info@beispiel.com", " - Portal", " 0221 123"
        )
        val preceding = listOf("", "Web:", "(", "Tel. 0221/123 ", "Besuchen Sie:")
        for (address in addresses) {
            for (before in preceding) assertDomain("musterfunk.de", before + address)
            for (after in following) assertDomain("musterfunk.de", address + after)
        }
        assertDomain("musterfunk.de", "WWW.SERVICE.MUSTERFUNK.DE0221 123")
        assertDomain("musterstadt.bayern", "www.service.musterstadt.bayern/hilfe-2.html")
        assertDomain("musterstadt.bayern", "www.service.musterstadt.bayern.")
        assertDomain("musterfunk.de", "https://my_shop.musterfunk.de")
    }

    @Test
    fun `an address whose end cannot be told is no domain`() {
        listOf(
            "www.service.musterfunk.de_neu", "www.musterfunk.de_neu", "www.service.musterfunk.de-", "www.service.musterfunk.de@",
            "www.service.musterfunk.deoder", "WWW.SERVICE.MUSTERFUNK.DEBITTE", "www.service.musterfunk.d",
            "www.service.musterfunk.d3", "www.service.musterfunk-", "www.service.muster_funk", "info@muster_funk.de",
            // A space or a second dot before the ending.
            "www.service.musterfunk. de", "www.service.musterfunk .de", "www.service.musterfunk..de",
            "www.musterfunk.de.am 12.03.2026", "info@12.03.2026", "https://de.0221", "www.de0221", "https://de.T-Shirts", "www..de",
            // Text right before the address.
            "x/www.service.musterfunk.de", "_www.service.musterfunk.de", "0221-/info@service.musterfunk.de"
        ).forEach { assertEquals(it, emptyList<SenderMark>(), marks(it)) }
    }

    @Test
    fun `an ending that starts like a common one is kept`() {
        listOf("musterfunk.dev", "musterfunk.design", "musterfunk.community", "musterfunk.network", "musterfunk.church")
            .forEach { assertDomain(it, "www.service.$it") }
    }

    @Test
    fun `unusual endings are kept`() {
        mapOf(
            "www.musterstadt.bayern" to "musterstadt.bayern",
            "www.shop.bayern" to "shop.bayern",
            "www.Musterstadt.Bayern" to "musterstadt.bayern",
            "info@mail.shop.bayern" to "shop.bayern",
            "https://portal.at.musterfunk.bayern" to "musterfunk.bayern",
            "https://portal.at.musterfunk.com" to "musterfunk.com",
            "https://de.musterfunk.online" to "musterfunk.online",
            "www.de.musterfunk.De" to "musterfunk.de",
            "www.muster.com.tr" to "muster.com.tr",
            "www.muster.or.at" to "muster.or.at"
        ).forEach { (line, domain) -> assertEquals(line, listOf(SenderMark(DOMAIN, domain)), marks(line)) }
    }

    @Test
    fun `mail providers and other text with dots are no domain`() {
        listOf(
            "praxis@gmx.net", "praxis@gmail.com", "praxis@t-online.de", "praxis@web.de", "praxis@outlook.de",
            "poststelle@musterstadt.de-mail.de",
            "Dr.med. Eva Beispiel", "z.B. heute", "Turnverein e.V.", "12.03.2026", "Danke.Ihre Praxis", "Eva.deBeispiel", "1.234,00", "info@"
        ).forEach { assertEquals(it, emptyList<SenderMark>(), marks(it)) }
    }

    @Test
    fun `a sentence after a missing space is no ending of an address`() {
        listOf("Bezahlen Sie bequem.Online unter Mein Konto", "Bitte beachten.Info folgt", "Alles im shop.App laden")
            .forEach { assertEquals(it, emptyList<SenderMark>(), marks(it)) }
        listOf(
            "Mehr auf musterfunk.online", "MEHR AUF MUSTERFUNK.ONLINE", "Musterfunk.Online", "www.musterfunk.Online",
            "https://musterfunk.Online", "info@musterfunk.Online"
        ).forEach { assertDomain("musterfunk.online", it) }
        assertDomain("musterfunk.de", "Mehr auf musterfunk.DE")
    }

    @Test
    fun `marks are the same apart from case and spaces`() {
        val mark = SenderMark(RECOGNIZED_SENDER, "MUSTER FUNK")

        assertEquals(true, mark.isSameAs(SenderMark(RECOGNIZED_SENDER, "Musterfunk")))
        assertEquals(false, mark.isSameAs(SenderMark(RECOGNIZED_SENDER, "Musterfunk Shop")))
        assertEquals(false, mark.isSameAs(SenderMark(DOMAIN, "Musterfunk")))
    }

    private fun assertVatIds(id: String?, line: String) =
        assertEquals(line, listOfNotNull(id), marks(line).filter { it.type == VAT_ID }.map { it.value })

    private fun assertDomain(domain: String, line: String) =
        assertEquals(line, listOf(SenderMark(DOMAIN, domain)), marks(line))

    private fun marks(vararg lines: String) = findSenderMarks(lines(*lines), recognizedSender = null)

    private fun lines(vararg lines: String) =
        lines.mapIndexed { i, text -> TextLine(text, 100, i * 60, 900, i * 60 + 40) }
}
