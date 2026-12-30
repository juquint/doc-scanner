package com.quint.docscanner.acceptance

import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.MainActivity
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The user files a PDF that another app has, such as one from the downloads. */
@RunWith(AndroidJUnit4::class)
class ImportWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aPickedPdf_isFiledLikeAScan() = fileLikeAScan("import")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun aPickedPdf_isFiledLikeAScan_inGermanAndDark() = fileLikeAScan("import-de-dark")

    private fun fileLikeAScan(screenshots: String) {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription(app.text(R.string.scan)).assertIsDisplayed()
        app.screenshot("$screenshots-button")
        val original = app.files.put("Abrechnung Mai.pdf", samplePdf("Invoice"))

        val picker = app.openPdfPicker()
        assertEquals(listOf("application/pdf"), picker.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())
        app.compose.runOnUiThread { app.answerPdfPicker(picker, listOf(original)) }
        app.waitForText(app.text(R.string.name_import_title))
        app.compose.onNodeWithText(app.text(R.string.imported_from, "Abrechnung Mai.pdf")).assertIsDisplayed()
        assertName("Abrechnung Mai")
        // Access to the original can end from here on.
        assertArrayEquals(samplePdf("Invoice"), app.importCopies().single().readBytes())
        app.screenshot("$screenshots-dialog")

        chooseFolder("Taxes")
        app.compose.onNode(field(app.text(R.string.sender))).performTextReplacement("Musterwerke")
        // With a detail, it is called like a scan with that detail.
        assertName("Musterwerke")
        enterName("Letter")
        save("Letter.pdf")
        app.screenshot("$screenshots-saved")
        assertArrayEquals(samplePdf("Invoice"), app.archive.file("Taxes/Letter.pdf").readBytes())
        assertEquals("Musterwerke", app.document("Letter.pdf").sender)
        assertArrayEquals(samplePdf("Invoice"), app.files.content(original))
        waitUntilNoCopyIsLeft()
    }

    @Test
    fun theFolder_followsTheRuleForScans_andAnImportCountsAsTheLastOne() {
        app.openSampleArchive()
        app.importPdf(app.files.put("Letter.pdf", samplePdf("Invoice")))
        assertFolder("Insurance")
        chooseFolder("Medical")
        save("Letter.pdf")

        app.importPdf(app.files.put("Second.pdf", samplePdf("Second")))
        assertFolder("Medical")
        app.compose.onNodeWithText("Cancel").performClick()
        app.finishScan()
        assertFolder("Medical")
        app.compose.onNodeWithText("Cancel").performClick()

        app.compose.onAllNodes(hasText("Taxes") and hasClickAction()).onFirst().performScrollTo().performClick()
        app.importPdf(app.files.put("Third.pdf", samplePdf("Third")))
        assertFolder("Taxes")
    }

    @Test
    fun theSuggestedName_isCleanedAndGetsANumberIfItIsTaken() {
        app.openSampleArchive()
        app.importPdf(app.files.put("Bill: May?.PDF", samplePdf("Invoice")))
        app.compose.onNodeWithText("From the file 'Bill: May?.PDF'").assertIsDisplayed()
        assertName("Bill-May")
        app.compose.onNodeWithText("Cancel").performClick()

        app.importPdf(app.files.put("car policy.pdf", samplePdf("Invoice")))
        assertName("car policy (2)")
        chooseFolder("Medical")
        assertName("car policy")
        app.compose.onNodeWithText("Cancel").performClick()

        // The user has not named it, so there is nothing to suggest but the time.
        app.importPdf(app.files.put("???.pdf", samplePdf("Invoice")))
        app.compose.onNode(field("PDF name")).assertTextContains("_document", substring = true)
    }

    /** Another app says what its file is called, so that must never lead anywhere else. */
    @Test
    fun aNameThatLooksLikeAPath_leadsNowhere() {
        app.openSampleArchive()
        app.importPdf(app.files.put("../../Insurance/Car policy.pdf", samplePdf("Invoice")))
        assertEquals(1, app.importCopies().size)
        val before = app.archive.file("Insurance/Car policy.pdf").readBytes()
        enterName("../Letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForTextPart("Document saved as")
        assertArrayEquals(before, app.archive.file("Insurance/Car policy.pdf").readBytes())
        assertTrue(app.archive.fileNames("Insurance").any { it.endsWith("Letter.pdf") })
        assertFalse(app.archive.file("Letter.pdf").exists())
    }

    /** The button is there without a folder, unlike the one for scanning. */
    @Test
    fun withoutAFolder_theUserCreatesOneInTheDialog() {
        app.archive.directory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Create first folder")
        app.compose.onNodeWithContentDescription("Scan").assertDoesNotExist()
        app.compose.onNodeWithText("Import PDF").assertIsDisplayed()
        app.screenshot("import-without-folders")

        app.importPdf(app.files.put("Ticket.pdf", samplePdf("Invoice")))
        app.screenshot("import-dialog-without-folders")
        app.compose.onNodeWithText("Save").performClick()
        app.compose.onNodeWithText("Choose a folder for the document").assertIsDisplayed()
        app.compose.onNode(field("Folder")).performClick()
        app.compose.onNodeWithText("New folder").performClick()
        app.compose.onNodeWithText("Folder name").performTextReplacement("Travel")
        app.compose.onNodeWithText("Create").performClick()
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodes(field("Folder") and hasText("Travel")).fetchSemanticsNodes().isNotEmpty()
        }
        assertName("Ticket")
        save("Ticket.pdf")
        assertEquals(setOf("Ticket.pdf"), app.archive.fileNames("Travel"))
    }

    @Test
    fun cancel_discardsTheImportAtOnce() {
        importAsLetter()
        app.compose.onNodeWithText("Cancel").performClick()
        assertNoDialog()
        waitUntilNoCopyIsLeft()
        assertEquals(emptyList<String>(), letters())
        app.returnAfterAndroidEndedTheApp()
        assertNoDialog()
    }

    @Test
    fun goingBack_asksFirst_andATapNextToTheDialogDoesNothing() = goBackAndDecide("import-discard")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun goingBack_asksFirst_inGermanAndDark() = goBackAndDecide("import-de-dark-discard")

    private fun goBackAndDecide(screenshot: String) {
        val original = importAsLetter()
        tapNextToTheDialog()
        app.compose.waitForIdle()
        assertName("Letter")

        Espresso.pressBack()
        app.compose.onNodeWithText(app.text(R.string.discard_import_title)).assertIsDisplayed()
        app.screenshot(screenshot)
        app.compose.onNodeWithText(app.text(R.string.keep_import)).performClick()
        assertName("Letter")
        assertEquals(1, app.importCopies().size)

        Espresso.pressBack()
        app.compose.onNodeWithText(app.text(R.string.discard)).performClick()
        assertNoDialog()
        waitUntilNoCopyIsLeft()
        assertArrayEquals(samplePdf("Invoice"), app.files.content(original))
    }

    @Test
    fun ifNothingIsPicked_nothingHappens_andTheUserCanTryAgain() {
        app.openSampleArchive()
        app.pickPdf(null)
        assertNoDialog()
        app.importPdf(app.files.put("Letter.pdf", samplePdf("Invoice")))
        assertName("Letter")
    }

    @Test
    fun theImportAndWhatWasEntered_areThereAgain_afterAndroidEndedTheApp() {
        val original = importAsLetter()
        chooseFolder("Taxes")
        app.compose.onNode(field("Sender")).performTextReplacement("Musterwerke")
        app.returnAfterAndroidEndedTheApp { app.files.lose(original) }

        app.waitForText("Name imported PDF")
        app.screenshot("import-is-back")
        app.compose.onNodeWithText("From the file 'Invoice.pdf'").assertIsDisplayed()
        assertFolder("Taxes")
        app.compose.onNode(field("Sender")).assertTextContains("Musterwerke")
        assertName("Letter")
        save("Letter.pdf")
        assertArrayEquals(samplePdf("Invoice"), app.archive.file("Taxes/Letter.pdf").readBytes())
        waitUntilNoCopyIsLeft()

        app.returnAfterAndroidEndedTheApp()
        assertNoDialog()
    }

    @Test
    fun anImportWhoseCopyIsGone_isReported() = loseCopy("import-is-gone")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun anImportWhoseCopyIsGone_isReported_inGermanAndDark() = loseCopy("import-de-dark-is-gone")

    private fun loseCopy(screenshot: String) {
        importAsLetter()
        app.returnAfterAndroidEndedTheApp { app.importCopies().forEach(File::delete) }
        app.waitForText(app.text(R.string.unsaved_import_gone))
        assertNoDialog()
        app.screenshot(screenshot)
        app.returnAfterAndroidEndedTheApp()
        app.waitForText(app.text(R.string.unsaved_import_gone))
        app.compose.onNodeWithContentDescription(app.text(R.string.dismiss)).performClick()
        app.returnAfterAndroidEndedTheApp()
        assertNoDialog()
        app.compose.onNodeWithText(app.text(R.string.unsaved_import_gone)).assertDoesNotExist()
    }

    @Test
    fun withoutTheArchive_theImportWaitsForIt() {
        importAsLetter()
        app.returnAfterAndroidEndedTheApp { app.archive.makeUnlistable("Medical") }
        app.waitForText("Reconnect your archive")
        app.compose.onNodeWithText(app.text(R.string.unsaved_import_waiting)).assertIsDisplayed()
        app.compose.onNodeWithText("Import PDF").assertDoesNotExist()
        app.screenshot("import-waits")

        app.archive.makeReadable()
        app.pickSampleArchive(R.string.reconnect_choose)
        app.waitForText("Name imported PDF")
        assertName("Letter")
        save("Letter.pdf")
    }

    /** The user has tapped "Save" and left the app while that was still going on. */
    @Test
    fun anImportThatWasSavedMeanwhile_doesNotComeBack() {
        importAsLetter()
        app.returnAfterAndroidEndedTheApp {
            runBlocking {
                ArchiveRepository(app.compose.activity).savePdf(
                    Uri.fromFile(app.importCopies().single()), app.archive.uri, ArchiveFolder("Insurance"), "Letter", DocumentDetails()
                )
            }
        }
        assertNoDialog()
        assertEquals(listOf("Letter.pdf"), letters())
        waitUntilNoCopyIsLeft()
    }

    @Test
    fun aSaveThatFails_keepsTheImport_andSaysWhy() {
        importAsLetter()
        app.archive.storage.onWrite = { app.archive.storage.isUnreachable = true }
        app.compose.onNodeWithText("Save").performClick()
        val error = app.text(R.string.error_with_cause, app.text(R.string.failed_save_document), app.text(R.string.cause_pdf_not_saved))
        app.waitForText(error)
        app.compose.onNodeWithText(error).assertIsDisplayed()
        app.screenshot("import-not-saved")

        app.archive.storage.onWrite = {}
        app.archive.storage.isUnreachable = false
        save("Letter.pdf")
        assertArrayEquals(samplePdf("Invoice"), app.archive.file("Insurance/Letter.pdf").readBytes())
        waitUntilNoCopyIsLeft()
    }

    /** The PDF got its name, but the archive did not confirm it, and Android ended the app. */
    @Test
    fun savingAgainAfterAnInterruption_makesNoSecondPdf() {
        importAsLetter()
        app.archive.storage.beforeRenaming = {
            app.archive.storage.losesOnlyAnswers = true
            app.archive.storage.fails = { true }
        }
        app.compose.onNodeWithText("Save").performClick()
        app.waitForTextPart(app.text(R.string.cause_pdf_not_saved))
        app.returnAfterAndroidEndedTheApp {
            app.archive.storage.beforeRenaming = {}
            app.archive.storage.fails = { false }
        }
        app.waitForText("Name imported PDF")
        enterName("Letter new")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("This import was already saved as Letter.pdf in folder 'Insurance'")
        assertEquals(listOf("Letter.pdf"), letters())
        waitUntilNoCopyIsLeft()
    }

    /** They are two imports, whatever the file is called and holds. */
    @Test
    fun theSameFileImportedTwice_isSavedTwice() {
        app.openSampleArchive()
        val original = app.files.put("Letter.pdf", samplePdf("Invoice"))
        app.importPdf(original)
        val first = app.importCopies().single().name
        save("Letter.pdf")
        app.importPdf(original)
        waitUntil { app.importCopies().size == 1 }
        assertNotEquals(first, app.importCopies().single().name)
        save("Letter (2).pdf")
        assertEquals(listOf("Letter (2).pdf", "Letter.pdf"), letters().sorted())
    }

    @Test
    fun whatIsNoCompletePdf_isRefusedByName() = refuse("import-refused")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun whatIsNoCompletePdf_isRefusedByName_inGermanAndDark() = refuse("import-de-dark-refused")

    private fun refuse(screenshots: String) {
        app.openSampleArchive()
        val files = app.files
        assertRefused(files.put("Empty.pdf", ByteArray(0)), R.string.import_empty, "Empty.pdf")
        val page = "<html>Please sign in</html>".toByteArray()
        assertRefused(files.put("Download.pdf", page), R.string.import_not_a_pdf, "Download.pdf")
        app.screenshot("$screenshots-not-a-pdf")
        assertRefused(files.put("Gone.pdf", samplePdf("Gone")).also(files::lose), R.string.import_not_fetched, "Gone.pdf")
        app.screenshot("$screenshots-not-fetched")
        val pdf = samplePdf("Invoice")
        val half = pdf.copyOf(pdf.size / 2)
        assertRefused(files.put("Half.pdf", half, size = pdf.size.toLong()), R.string.import_not_fetched, "Half.pdf")
        assertRefused(files.put("Unknown.pdf", half, size = null), R.string.import_not_fetched, "Unknown.pdf")

        // The content decides, not the name.
        app.importPdf(files.put("Invoice.doc", pdf, size = null))
        assertName("Invoice.doc")
    }

    private fun assertRefused(file: Uri, reason: Int, name: String) {
        app.pickPdf(file)
        app.waitForText(app.text(reason, name))
        assertNoDialog()
        assertEquals(emptyList<File>(), app.importCopies())
    }

    @Test
    fun withoutRoom_nothingIsImported() = runOutOfRoom("import-no-room")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun withoutRoom_nothingIsImported_inGermanAndDark() = runOutOfRoom("import-de-dark-no-room")

    private fun runOutOfRoom(screenshot: String) {
        app.openSampleArchive()
        app.pickPdf(app.files.put("Huge.pdf", samplePdf("Invoice"), size = Long.MAX_VALUE))
        app.waitForText(app.text(R.string.error_with_cause, app.text(R.string.failed_import), app.text(R.string.cause_no_room)))
        app.screenshot(screenshot)
        assertNoDialog()
        assertEquals(emptyList<File>(), app.importCopies())
    }

    /** As after a crash, while Android has kept the import that is still to be saved. */
    @Test
    fun copiesThatBelongToNoImport_areDeletedAtTheNextStart() {
        importAsLetter()
        val copy = app.importCopies().single()
        app.returnAfterAndroidEndedTheApp {
            File(copy.parentFile, "0b6f.part").writeBytes(samplePdf("Invoice").copyOf(20))
            File(copy.parentFile, "1c7a.pdf").writeBytes(samplePdf("Invoice"))
        }
        waitUntil { app.importCopies() == listOf(copy) }
        app.waitForText("Name imported PDF")
        assertName("Letter")
        save("Letter.pdf")
    }

    /** That discards the import, so the user starts with an empty screen. */
    @Test
    fun swipingTheAppAway_leavesNoCopyAfterTheNextStart() {
        importAsLetter()
        app.compose.activityRule.scenario.close()
        assertEquals(1, app.importCopies().size)
        ActivityScenario.launch(MainActivity::class.java).use {
            app.compose.waitUntil(10_000) {
                app.compose.waitForIdle()
                app.importCopies().isEmpty()
            }
            app.waitForText("Car policy")
            app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        }
    }

    /** A second scan or import would replace the one that is just arriving. */
    @Test
    fun whileAFileArrives_noOtherBegins() {
        app.openSampleArchive()
        val gate = CountDownLatch(1)
        app.files.onRead = { gate.await(10, TimeUnit.SECONDS) }
        app.pickPdf(app.files.put("Letter.pdf", samplePdf("Invoice")))
        waitUntil { app.importCopies().size == 1 }
        app.screenshot("import-arriving")
        app.compose.onNodeWithText("Import PDF").performClick()
        app.compose.onNodeWithContentDescription("Scan").performClick()
        app.compose.waitForIdle()
        assertNull(shadowOf(app.compose.activity).nextStartedActivityForResult)
        gate.countDown()
        app.waitForText("Name imported PDF")
        assertName("Letter")
    }

    @Test
    fun anImport_isReadFoundAndShownLikeAScan() {
        app.pdfs.put("Invoice", "Musterfunk GmbH", "Kabelanschluss")
        importAsLetter()
        save("Letter.pdf")
        app.letReadingStart()
        app.compose.onNode(hasSetTextAction()).performTextReplacement("kabelanschluss")
        app.waitForText("Found in the text (1)")
        app.screenshot("import-found-by-text")
        app.compose.onNodeWithText("Letter").performClick()
        app.waitForText(SamplePdfOpener.shown("Invoice", firstPage = 2))
    }

    private fun importAsLetter(): Uri {
        app.openSampleArchive()
        val original = app.files.put("Invoice.pdf", samplePdf("Invoice"))
        app.importPdf(original)
        enterName("Letter")
        return original
    }

    private fun chooseFolder(name: String) {
        app.compose.onNode(field(app.text(R.string.folder))).performClick()
        app.compose.onNode(hasText(name) and hasAnyAncestor(isPopup())).performClick()
    }

    private fun enterName(name: String) =
        app.compose.onNode(field(app.text(R.string.pdf_name))).performTextReplacement(name)

    private fun save(expectedName: String) {
        app.compose.onNodeWithText(app.text(R.string.save)).assertIsEnabled().performClick()
        app.waitForText(app.text(R.string.document_saved, expectedName))
    }

    private fun assertName(name: String) {
        app.compose.onNode(field(app.text(R.string.pdf_name))).assertTextContains(name)
    }

    private fun assertFolder(name: String) {
        app.compose.onNode(field(app.text(R.string.folder))).assertTextContains(name)
    }

    private fun assertNoDialog() {
        app.waitForText("Car policy")
        app.compose.waitForIdle()
        app.compose.onNodeWithText(app.text(R.string.name_import_title)).assertDoesNotExist()
    }

    private fun letters() = app.archive.fileNames("Insurance").filter { it.startsWith("Letter") }

    private fun waitUntilNoCopyIsLeft() = waitUntil { app.importCopies().isEmpty() }

    private fun waitUntil(condition: () -> Boolean) = app.compose.waitUntil(10_000) {
        // The main thread runs only when asked to.
        app.compose.waitForIdle()
        condition()
    }

    private fun tapNextToTheDialog() {
        app.compose.waitForIdle()
        app.compose.runOnUiThread {
            val dialog = ShadowDialog.getLatestDialog()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, -100f, -100f, 0)
                dialog.dispatchTouchEvent(event)
                event.recycle()
            }
        }
    }
}
