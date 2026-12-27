package com.quint.docscanner.acceptance

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class KindLanguageWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun inEnglish_aScanIsNamedInEnglishButStoredInGerman() {
        app.openSampleArchive()
        app.finishScan { listOf("Stadtwerke Musterstadt GmbH", "Rechnung Nr. 4711", "Rechnungsdatum: 02.03.2026") }
        app.waitForText("2026-03-02 Invoice Stadtwerke Musterstadt")
        app.compose.onNode(field("Kind")).assertTextContains("Invoice")
        app.screenshot("kind-en-scan")
        app.compose.onNodeWithText("Save").performClick()

        app.waitForText("Document saved as 2026-03-02 Invoice Stadtwerke Musterstadt.pdf")
        assertTrue("2026-03-02 Invoice Stadtwerke Musterstadt.pdf" in app.archive.fileNames("Insurance"))
        assertEquals("Rechnung", app.document("2026-03-02 Invoice Stadtwerke Musterstadt.pdf").kind)
    }

    @Test
    fun aChangeOfLanguage_changesTheOpenScanDialog() {
        app.openSampleArchive()
        app.finishScan { listOf("Rechnung", "Rechnungsdatum: 02.03.2026") }
        app.waitForText("2026-03-02 Invoice")

        app.switchLanguage("de")
        assertField(R.string.kind, "Rechnung")
        assertField(R.string.pdf_name, "2026-03-02 Rechnung")
        app.screenshot("kind-de-scan")

        // The English term gives the same kind. While typing, it stays as it is.
        type(R.string.kind, "Contract")
        assertField(R.string.kind, "Contract")
        assertField(R.string.pdf_name, "2026-03-02 Vertrag")
        type(R.string.kind, "Vertrag")
        app.switchLanguage("en")
        assertField(R.string.kind, "Contract")
        assertField(R.string.pdf_name, "2026-03-02 Contract")

        // Typed in the other language, it follows a change there and back.
        type(R.string.kind, "Vertrag")
        app.switchLanguage("de")
        app.switchLanguage("en")
        assertField(R.string.kind, "Contract")

        type(R.string.kind, "")
        assertField(R.string.pdf_name, "2026-03-02 Document")
        app.switchLanguage("de")
        assertField(R.string.pdf_name, "2026-03-02 Dokument")
        click(R.string.no_date)
        app.compose.onNode(hasText("_dokument.pdf", substring = true) and hasSetTextAction()).assertExists()
        app.switchLanguage("en")
        app.compose.onNode(hasText("_document.pdf", substring = true) and hasSetTextAction()).assertExists()

        type(R.string.pdf_name, "Meine Rechnung")
        app.switchLanguage("de")
        assertField(R.string.pdf_name, "Meine Rechnung")
    }

    @Test
    fun listFilterAndDetails_followTheLanguage_alsoForWhatEarlierVersionsStored() {
        store("Insurance/Car policy.pdf", "Invoice")
        store("Insurance/Home contents.pdf", "RECHNUNG")
        store("Medical/Vaccination record.pdf", "Arztbrief")
        app.openSampleArchive()
        assertShown("Invoice", times = 2)
        assertShown("Medical letter", times = 1)
        app.screenshot("kind-en-list")

        app.openFilterSheet()
        click(R.string.kind)
        app.screenshot("kind-en-filter")
        option("Invoice", "2").performClick()
        app.switchLanguage("de")
        option("Rechnung", "2").assertIsOn()
        app.screenshot("kind-de-filter")
        click(R.string.apply)
        app.closeFilterSheet()
        app.compose.onNodeWithText("Car policy").assertExists()
        app.compose.onNodeWithText("Home contents").assertExists()
        app.compose.onNodeWithText("Vaccination record").assertDoesNotExist()
        app.compose.onNode(hasText("Rechnung") and isSelectable()).assertExists()
        app.screenshot("kind-de-list")

        // Another detail changes, the kind stays as it is stored. The dialog follows the language too.
        app.compose.onNodeWithContentDescription(app.text(R.string.document_options, "Car policy.pdf")).performClick()
        click(R.string.edit_details)
        assertField(R.string.kind, "Rechnung")
        type(R.string.sender, "Musterschutz")
        app.switchLanguage("en")
        assertField(R.string.kind, "Invoice")
        app.screenshot("kind-en-details")
        click(R.string.save)
        app.waitForText("Invoice · Musterschutz")
        assertEquals("Invoice", app.document("Car policy.pdf").kind)

        app.compose.onNodeWithContentDescription(app.text(R.string.document_options, "Car policy.pdf")).performClick()
        click(R.string.edit_details)
        type(R.string.kind, "Rech")
        app.compose.onNode(hasText("Premium invoice") and hasAnyAncestor(isPopup())).assertExists()
        app.screenshot("kind-en-selection")
        type(R.string.kind, "Mahnung")
        click(R.string.save)
        app.compose.waitUntil(10_000) { app.document("Car policy.pdf").kind == "Mahnung" }
        assertEquals("RECHNUNG", app.document("Home contents.pdf").kind)
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_theEnglishTermIsStoredAndShownInGerman() {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription(app.text(R.string.document_options, "Car policy.pdf")).performClick()
        click(R.string.edit_details)
        type(R.string.kind, "insurance policy")
        click(R.string.save)

        app.waitForText("Versicherungsschein")
        assertEquals("Versicherungsschein", app.document("Car policy.pdf").kind)
    }

    @Test
    fun theSearch_findsNamesFoldersAndKindsInBothLanguages() {
        store("Medical/Vaccination record.pdf", "Rechnung")
        app.archive.addDocument("Insurance/Stromrechnung Mai.pdf")
        app.archive.file("Rechnungen").mkdir()
        app.archive.addDocument("Rechnungen/Heizung.pdf")
        app.openSampleArchive()

        app.compose.onNodeWithText("Search documents").performTextReplacement("Invoice")
        app.compose.waitForIdle()
        listOf("Vaccination record", "Stromrechnung Mai", "Heizung").forEach { app.compose.onNodeWithText(it).assertExists() }
        listOf("Car policy", "Home contents").forEach { app.compose.onNodeWithText(it).assertDoesNotExist() }
        app.screenshot("kind-en-search")

        app.compose.onNode(hasText("Invoice") and hasSetTextAction()).performTextReplacement("")
        app.archive.addDocument("Insurance/2026-03_credit_note_Amazon.pdf")
        app.reloadArchive()
        app.switchLanguage("de")
        app.compose.onNodeWithText("Dokumente durchsuchen").performTextReplacement("Gutschrift")
        app.waitForText("2026-03_credit_note_Amazon")
        app.compose.onNodeWithText("Heizung").assertDoesNotExist()
        app.screenshot("kind-de-search")
    }

    /** What an earlier version of the app has stored as the kind of the document at [path]. */
    private fun store(path: String, kind: String) = runBlocking {
        val dao = ArchiveDatabase.getInstance(ApplicationProvider.getApplicationContext()).documentMetadataDao()
        val existing = dao.listForArchive(app.archive.uri.toString())
            .single { "${it.folderName}/${it.name}" == path }
        dao.update(existing.copy(kind = kind))
    }

    private fun click(@StringRes name: Int) =
        app.compose.onNode(hasText(app.text(name)) and hasClickAction()).performClick()

    private fun type(@StringRes label: Int, text: String) =
        app.compose.onNode(field(app.text(label)) and hasSetTextAction()).performTextReplacement(text)

    private fun assertField(@StringRes label: Int, text: String) =
        app.compose.onNode(field(app.text(label)) and hasSetTextAction()).assertTextContains(text)

    private fun assertShown(text: String, times: Int) =
        assertEquals(times, app.compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size)

    private fun option(name: String, count: String) = app.compose.onNode(hasText(name) and hasText(count) and isToggleable())
}
