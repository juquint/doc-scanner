package com.quint.docscanner.acceptance

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The user imports several PDFs, which the app shows one after the other. */
@RunWith(AndroidJUnit4::class)
class ImportRowWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun severalPickedPdfs_areFiledOneAfterTheOther() = fileThree("import-row")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun severalPickedPdfs_areFiledOneAfterTheOther_inGermanAndDark() = fileThree("import-row-de-dark")

    private fun fileThree(screenshots: String) {
        app.openSampleArchive()
        app.pickPdfs(put("Letter", "Invoice", "Ticket"))
        assertOpen("Letter", 1, of = 3)
        app.screenshot("$screenshots-first")
        chooseFolder("Taxes")
        app.compose.onNode(field(app.text(R.string.sender))).performTextReplacement("Musterwerke")
        enterName("My letter")
        tap(R.string.save)

        assertOpen("Invoice", 2, of = 3)
        app.compose.onNode(field(app.text(R.string.folder))).assertTextContains("Taxes")
        app.compose.onNode(field(app.text(R.string.sender)) and hasText("Musterwerke")).assertDoesNotExist()
        app.screenshot("$screenshots-second")
        tap(R.string.save)

        assertOpen("Ticket", 3, of = 3)
        tap(R.string.save)
        app.waitForText(app.text(R.string.imports_saved, "3"))
        app.screenshot("$screenshots-saved")
        assertArrayEquals(samplePdf("Letter"), app.archive.file("Taxes/My letter.pdf").readBytes())
        assertArrayEquals(samplePdf("Invoice"), app.archive.file("Taxes/Invoice.pdf").readBytes())
        assertArrayEquals(samplePdf("Ticket"), app.archive.file("Taxes/Ticket.pdf").readBytes())
        waitUntil { app.importCopies().isEmpty() }
    }

    @Test
    fun fromAMixedSelection_thePdfsAreImported_andTheFirstDialogNamesTheRest() = shareMixed("import-row-mixed")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun fromAMixedSelection_thePdfsAreImported_inGermanAndDark() = shareMixed("import-row-de-dark-mixed")

    private fun shareMixed(screenshots: String) {
        app.openSampleArchive()
        val photos = (1..5).map { app.files.put("IMG_$it.jpg", "photo".toByteArray()) }
        val lost = app.files.put("Gone.pdf", samplePdf("Gone")).also(app.files::lose)
        val (letter, invoice) = put("Letter", "Invoice")
        app.shareSeveral(photos.take(2) + letter + lost + photos.drop(2) + invoice)
        assertOpen("Letter", 1, of = 2)
        val photosLeftOut = app.text(R.string.imports_not_pdfs, app.text(R.string.names_and_more, "IMG_1.jpg, IMG_2.jpg, IMG_3.jpg", "2"))
        val lostLeftOut = app.text(R.string.import_not_fetched, "Gone.pdf")
        app.compose.onNodeWithText(photosLeftOut).assertIsDisplayed()
        app.compose.onNodeWithText(lostLeftOut).assertIsDisplayed()
        app.screenshot("$screenshots-first")
        tap(R.string.save)
        assertOpen("Invoice", 2, of = 2)
        app.compose.onNodeWithText(photosLeftOut).assertDoesNotExist()
        tap(R.string.save)
        app.waitForText(app.text(R.string.imports_saved, "2"))

        app.shareSeveral(photos)
        app.waitForText(photosLeftOut)
        app.screenshot("$screenshots-nothing-left")
        app.compose.onNodeWithText(app.text(R.string.name_import_title)).assertDoesNotExist()
        assertEquals(0, app.importCopies().size)
    }

    @Test
    fun ofAMixedSelection_aSinglePdfIsImportedLikeAnyOther() {
        app.openSampleArchive()
        app.shareSeveral(put("Letter") + app.files.put("Photo.jpg", "photo".toByteArray()))
        app.waitForText(app.text(R.string.import_not_a_pdf, "Photo.jpg"))
        app.compose.onNodeWithText("1 of 1").assertDoesNotExist()
        app.compose.onNodeWithText("Skip").assertDoesNotExist()
        tap(R.string.save)
        app.waitForText(app.text(R.string.document_saved, "Letter.pdf"))
    }

    @Test
    fun ifThereIsNoRoomForAll_noneIsTaken() {
        app.openSampleArchive()
        val huge = app.files.put("Huge.pdf", samplePdf("Huge"), size = Long.MAX_VALUE / 2)
        app.shareSeveral(put("Letter") + huge)
        app.waitForText(app.text(R.string.error_with_cause, app.text(R.string.failed_import), app.text(R.string.cause_no_room)))
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        assertEquals(0, app.importCopies().size)
    }

    @Test
    fun aPdfThatIsShared_joinsTheOpenRow_andTheTotalGrows() {
        app.openSampleArchive()
        app.share(put("Letter").single())
        app.waitForText("Name imported PDF")
        app.compose.onNodeWithText("Cancel").assertIsDisplayed()
        app.shareSeveral(put("Invoice", "Ticket"))
        assertOpen("Letter", 1, of = 3)
        tap(R.string.skip_import)
        assertOpen("Invoice", 2, of = 3)
        app.share(put("Photo").single())
        assertOpen("Invoice", 2, of = 4)
        tap(R.string.save)
        assertOpen("Ticket", 3, of = 4)
        app.compose.onNodeWithText(app.text(R.string.document_saved, "Invoice.pdf")).assertDoesNotExist()
    }

    @Test
    fun skippingAndCancellingAll_keepWhatIsSaved() = skipAndCancel("import-row")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun skippingAndCancellingAll_inGermanAndDark() = skipAndCancel("import-row-de-dark")

    private fun skipAndCancel(screenshots: String) {
        app.openSampleArchive()
        app.pickPdfs(put("Letter", "Invoice", "Ticket", "Photo"))
        assertOpen("Letter", 1, of = 4)
        tap(R.string.save)
        assertOpen("Invoice", 2, of = 4)
        tap(R.string.skip_import)
        assertOpen("Ticket", 3, of = 4)
        waitUntil { app.importCopies().size == 2 }

        tap(R.string.cancel_all_imports)
        app.waitForText(app.text(R.string.discard_imports_title, "2"))
        app.screenshot("$screenshots-discard")
        tap(R.string.keep_imports)
        assertOpen("Ticket", 3, of = 4)
        assertEquals(2, app.importCopies().size)
        // The back gesture means the same.
        Espresso.pressBack()
        app.waitForText(app.text(R.string.discard_imports_title, "2"))
        tap(R.string.discard)
        app.waitForText(app.text(R.string.imports_saved_and_skipped, "1", "3"))
        app.screenshot("$screenshots-cancelled")
        app.compose.onNodeWithText(app.text(R.string.name_import_title)).assertDoesNotExist()
        waitUntil { app.importCopies().isEmpty() }
        val names = app.archive.fileNames("Insurance")
        assertTrue("Letter.pdf" in names)
        assertEquals(emptySet<String>(), names.toSet() intersect setOf("Invoice.pdf", "Ticket.pdf", "Photo.pdf"))
    }

    @Test
    fun onTheLastPdf_cancellingAllDoesNotAsk_butGoingBackDoes() {
        app.openSampleArchive()
        app.pickPdfs(put("Letter", "Invoice"))
        assertOpen("Letter", 1, of = 2)
        tap(R.string.save)
        assertOpen("Invoice", 2, of = 2)
        Espresso.pressBack()
        app.waitForText("Discard import?")
        tap(R.string.keep_import)
        tap(R.string.cancel_all_imports)
        app.waitForText("PDFs saved: 1, skipped: 1")
        waitUntil { app.importCopies().isEmpty() }
    }

    @Test
    fun aScanInFrontOfTheRow_isDiscardedWithoutIt() {
        app.openSampleArchive()
        app.finishScan()
        app.shareSeveral(put("Letter", "Invoice"))
        waitUntil { app.importCopies().size == 2 }
        app.compose.onNodeWithText("Cancel all").assertDoesNotExist()
        app.compose.onNodeWithText("Skip").assertDoesNotExist()
        Espresso.pressBack()
        app.waitForText("Discard scan?")
        tap(R.string.discard)
        assertOpen("Letter", 1, of = 2)
        assertEquals(2, app.importCopies().size)
    }

    @Test
    fun ifSavingFails_thePdfStaysOpen_andTheRowGoesOnAfterIt() {
        app.openSampleArchive()
        app.pickPdfs(put("Car policy", "Invoice"))
        assertOpen("Car policy (2)", 1, of = 2)
        enterName("Car policy")
        app.archive.storage.isUnreachable = true
        tap(R.string.save)
        app.waitForTextPart(app.text(R.string.failed_save_document))
        app.screenshot("import-row-failed")
        assertOpen("Car policy", 1, of = 2)
        assertEquals(2, app.importCopies().size)
        app.archive.storage.isUnreachable = false
        enterName("Second policy")
        tap(R.string.save)
        assertOpen("Invoice", 2, of = 2)
        assertArrayEquals(samplePdf("Car policy"), app.archive.file("Insurance/Second policy.pdf").readBytes())
    }

    /** Another app offers a PDF with each of these [names], which it holds as its text too. */
    private fun put(vararg names: String): List<Uri> = names.map { app.files.put("$it.pdf", samplePdf(it)) }

    /** Until the dialog for the PDF called [name] is open, which says where in the row it is. */
    private fun assertOpen(name: String, position: Int, of: Int) {
        waitUntil {
            app.compose.onAllNodes(field(app.text(R.string.pdf_name)) and hasText(name)).fetchSemanticsNodes().isNotEmpty()
        }
        app.compose.onNodeWithText(app.text(R.string.import_position, position, of)).assertIsDisplayed()
    }

    private fun tap(button: Int) = app.compose.onNodeWithText(app.text(button)).assertIsEnabled().performClick().let { }

    private fun enterName(name: String) =
        app.compose.onNode(field(app.text(R.string.pdf_name))).performTextReplacement(name)

    private fun chooseFolder(name: String) {
        app.compose.onNode(field(app.text(R.string.folder))).performClick()
        app.compose.onNode(hasText(name) and hasAnyAncestor(isPopup())).performClick()
    }

    private fun waitUntil(condition: () -> Boolean) = app.compose.waitUntil(10_000) {
        // The main thread runs only when asked to.
        app.compose.waitForIdle()
        condition()
    }
}
