package com.quint.docscanner.acceptance

import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Which folder a scan goes to. */
@RunWith(AndroidJUnit4::class)
class ScanFolderWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun theFilteredFolder_getsTheScan_andTheLastOneTheNextAlsoAfterARestart() {
        app.openSampleArchive()
        filterBy("Medical")
        app.finishScan()
        assertFolder("Medical")
        save("Letter")
        assertTrue(app.archive.file("Medical/Letter.pdf").exists())

        app.restartApp()
        app.finishScan()
        assertFolder("Medical")
        app.compose.onNodeWithText("Cancel").performClick()

        app.archive.file("Medical").deleteRecursively()
        app.reloadArchive()
        app.finishScan()
        assertFolder("Insurance")
    }

    /** The next scan goes there too, as long as the app is open. */
    @Test
    fun aFolderThatCannotBeRemembered_isNoErrorForTheSavedScan() {
        app.openSampleArchive()
        // DataStore writes to this file first, and deletes it after a failure unless something is in it.
        File(app.compose.activity.filesDir, "datastore/archive_settings.preferences_pb.tmp/kept").mkdirs()
        app.finishScan()
        choose("Medical")
        save("Letter")
        assertTrue(app.archive.file("Medical/Letter.pdf").exists())

        app.finishScan()
        assertFolder("Medical")
        app.compose.onNodeWithText("Cancel").performClick()
        app.restartApp()
        app.finishScan()
        assertFolder("Insurance")
    }

    @Test
    fun anotherFolder_changesTheNumberOfTheNameUntilItIsTyped() {
        app.openSampleArchive()
        app.finishScan { INVOICE }
        app.waitForText("2026-03-02 Invoice")
        save("2026-03-02 Invoice")

        app.finishScan { INVOICE }
        app.waitForText("2026-03-02 Invoice (2)")
        choose("Taxes")
        app.compose.onNode(field("PDF name")).assertTextContains("2026-03-02 Invoice")
        app.compose.activityRule.scenario.recreate()
        assertFolder("Taxes")

        app.compose.onNode(field("PDF name")).performTextReplacement("Bill")
        choose("Insurance")
        app.compose.onNode(field("PDF name")).assertTextContains("Bill")
        choose("Taxes")
        save("Bill")
        assertTrue(app.archive.file("Taxes/Bill.pdf").exists())
    }

    @Test
    fun aNewFolder_isCreatedFromTheDialogAndChosen() = createTravel("scan-folder")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun aNewFolder_inGermanAndDark() = createTravel("de-dark-scan-folder")

    private fun createTravel(screenshots: String) {
        app.openSampleArchive()
        app.finishScan { INVOICE }
        app.screenshot(screenshots)
        app.compose.onNode(field(app.text(R.string.folder))).performClick()
        app.screenshot("$screenshots-choice")
        app.compose.onNode(entry(app.text(R.string.new_folder))).performClick()
        app.compose.onNodeWithText(app.text(R.string.folder_name)).performTextInput("Travel")
        app.compose.onNodeWithContentDescription(app.text(R.string.color_pink)).performClick()
        assertInFront(app.text(R.string.folder_name))
        app.screenshot("$screenshots-new")
        app.compose.onNodeWithText(app.text(R.string.create)).performClick()

        app.compose.waitUntil(10_000) { app.archive.file("Travel").isDirectory }
        app.finishSlowListing()
        assertFolder("Travel")
        app.compose.onNodeWithText(app.text(R.string.folder_ready, "Travel")).assertDoesNotExist()
        app.screenshot("$screenshots-created")
        assertEquals(FolderColor.PINK, app.folderColor("Travel"))

        save("Ticket")
        assertEquals(setOf("Ticket.pdf"), app.archive.fileNames("Travel"))
        app.compose.onNode(hasText(app.text(R.string.folders)) and hasClickAction()).performClick()
        app.screenshot("$screenshots-page")
    }

    /** Both are blue, and the next scan goes to the first one. */
    @Test
    fun allFolders_lookEquallyStrong() {
        app.openSampleArchive()
        app.createFolder("Travel")
        app.waitForText("Folder 'Travel' ready")
        assertEquals(colorsOf("Insurance"), colorsOf("Travel"))
    }

    /** The colour of the card and that of its number of documents. */
    private fun colorsOf(folder: String): Pair<Color, Color> {
        val pixels = app.compose.onNode(hasText(folder) and hasClickAction()).captureToImage().toPixelMap()
        val background = pixels[pixels.width / 2, pixels.height - 6]
        val count = (pixels.height * 3 / 4 until pixels.height - 6)
            .flatMap { y -> (30 until pixels.width - 30).map { x -> pixels[x, y] } }
            .minBy { it.luminance() }
        return background to count
    }

    /** The scanner can return while the dialog for a new folder is open. */
    @Test
    fun theDialogForANewFolder_isInFrontOfTheScan() {
        app.openSampleArchive()
        app.openNewFolder()
        app.compose.onNodeWithText("Folder name").performTextInput("Travel")

        app.finishScan()
        assertInFront("Folder name")
        app.screenshot("scan-folder-new-before-scan")
        app.compose.onNodeWithText("Folder name").assertTextContains("Travel")
        app.compose.onNodeWithText("Create").performClick()

        app.compose.waitUntil(10_000) { app.archive.file("Travel").isDirectory }
        app.finishSlowListing()
        assertFolder("Travel")
    }

    @Test
    fun aFolderDeletedOnThePcMeanwhile_isReportedAndAnotherOneCanBeChosen() {
        app.openSampleArchive()
        filterBy("Medical")
        app.finishScan()
        app.compose.onNode(field("PDF name")).performTextReplacement("Letter")
        app.archive.file("Medical").deleteRecursively()
        app.compose.onNodeWithText("Save").performClick()
        val error = "Could not save document: Folder 'Medical' no longer exists"
        app.waitForText(error)
        app.screenshot("scan-folder-gone")

        choose("Taxes")
        app.compose.onNodeWithText(error).assertDoesNotExist()
        save("Letter")
        assertTrue(app.archive.file("Taxes/Letter.pdf").exists())
    }

    @Test
    fun whileTheScanIsBeingSaved_theFolderCannotBeChanged() {
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNode(field("PDF name")).performTextReplacement("Letter")
        app.archive.makeSlow()
        app.compose.onNodeWithText("Save").performClick()
        app.waitForSlowListing()
        app.compose.onNode(field("Folder")).assertIsNotEnabled()

        app.finishSlowListing()
        app.waitForText("Document saved as Letter.pdf")
        assertTrue(app.archive.file("Insurance/Letter.pdf").exists())
    }

    @Test
    @Config(qualifiers = "+de-rDE-h400dp")
    fun onASmallScreen_theChoiceFits() {
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNode(field("Ordner")).assertIsEnabled().performClick()
        app.compose.onNode(entry("Neuer Ordner")).assertIsDisplayed()
        app.screenshot("de-small-scan-folder-choice")
    }

    /** Both are in the same store. Another load would take long and hide the message. */
    @Test
    fun rememberingTheFolder_isNoNewChoiceOfTheArchive() = runBlocking {
        app.openSampleArchive()
        val repository = ArchiveRepository(app.compose.activity)
        val choices = mutableListOf<Uri?>()
        val observer = launch(Dispatchers.IO) { repository.archiveRootUri.collect { choices += it } }
        while (choices.isEmpty()) delay(10)
        val scan = File(app.archive.directory.parentFile, "scan.pdf").apply { writeBytes(samplePdf("Scan")) }

        repository.savePdf(Uri.fromFile(scan), app.archive.uri, ArchiveFolder("Taxes"), "Letter", DocumentDetails())
        delay(300)
        observer.cancel()

        assertEquals("Taxes", repository.lastScanFolder(app.archive.uri))
        assertNull(repository.lastScanFolder(app.backupLocation.uri))
        assertEquals(listOf<Uri?>(app.archive.uri), choices)
    }

    private fun filterBy(folder: String) {
        app.compose.onAllNodes(hasText(folder) and hasClickAction()).onFirst().performScrollTo().performClick()
    }

    private fun entry(name: String) = hasText(name) and hasAnyAncestor(isPopup())

    private fun choose(folder: String) {
        app.compose.onNode(field("Folder")).performClick()
        app.compose.onNode(entry(folder)).performClick()
        assertFolder(folder)
    }

    private fun assertFolder(name: String) {
        app.compose.onNode(field(app.text(R.string.folder))).assertTextContains(name)
    }

    /** Whether the dialog that was opened last has the field with this label. */
    private fun assertInFront(label: String) {
        val root = app.compose.onNode(field(label)).fetchSemanticsNode().root as ViewRootForTest
        assertSame(ShadowDialog.getLatestDialog().window?.decorView, root.view.rootView)
    }

    private fun save(name: String) {
        app.compose.onNode(field(app.text(R.string.pdf_name))).performTextReplacement(name)
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        app.waitForText(app.text(R.string.document_saved, "$name.pdf"))
    }

    private companion object {
        val INVOICE = listOf("Rechnung Nr. 4711", "Rechnungsdatum: 02.03.2026")
    }
}
