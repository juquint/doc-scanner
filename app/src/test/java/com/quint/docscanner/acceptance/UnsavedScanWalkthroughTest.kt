package com.quint.docscanner.acceptance

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Android ends the app in the background while a scan is not saved yet. */
@RunWith(AndroidJUnit4::class)
class UnsavedScanWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun theScanAndWhatWasEntered_areThereAgain() {
        scanIntoTaxes()
        app.returnAfterAndroidEndedTheApp()

        app.waitForText("Name scanned document")
        app.screenshot("unsaved-scan-is-back")
        app.compose.onNode(field("Folder")).assertTextContains("Taxes")
        app.compose.onNode(field("Sender")).assertTextContains("Musterwerke")
        app.compose.onNode(field("PDF name")).assertTextContains("Letter")
        save()
        assertArrayEquals(samplePdf("Scan"), app.archive.file("Taxes/Letter.pdf").readBytes())
        assertEquals("Musterwerke", app.document("Letter.pdf").sender)

        app.returnAfterAndroidEndedTheApp()
        assertNoDialog()
    }

    @Test
    fun aDiscardedScan_doesNotComeBack() {
        scanIntoTaxes()
        app.compose.onNodeWithText("Cancel").performClick()
        app.returnAfterAndroidEndedTheApp()
        assertNoDialog()
    }

    /** The user has tapped "Save" and left the app while that was still going on. */
    @Test
    fun aScanThatWasSavedMeanwhile_doesNotComeBack() {
        scanIntoTaxes()
        app.returnAfterAndroidEndedTheApp {
            runBlocking {
                ArchiveRepository(app.compose.activity)
                    .savePdf(Uri.fromFile(app.scan), app.archive.uri, ArchiveFolder("Taxes"), "Letter", DocumentDetails())
            }
        }
        assertNoDialog()
        assertEquals(1, app.documentNames().count { it.startsWith("Letter") })
    }

    /** Android has ended the app while the PDF was being copied, which leaves an unfinished file. */
    @Test
    fun aScanThatWasOnlyPartlySaved_leavesNoPdfAndCanBeSavedAgain() {
        scanIntoTaxes()
        app.returnAfterAndroidEndedTheApp {
            app.archive.file("Taxes/1f2e3d.docscanner-part").writeBytes(samplePdf("Scan").copyOf(20))
        }

        app.waitForText("Name scanned document")
        assertEquals(emptyList<String>(), app.documentNames().filter { "docscanner-part" in it || it.startsWith("Letter") })
        assertFalse(app.archive.file("Taxes/1f2e3d.docscanner-part").exists())
        save()
        assertArrayEquals(samplePdf("Scan"), app.archive.file("Taxes/Letter.pdf").readBytes())
    }

    @Test
    fun aScanWhoseFileIsGone_isReported() = loseFile("unsaved-scan-is-gone")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun aScanWhoseFileIsGone_inGermanAndDark() = loseFile("de-dark-unsaved-scan-is-gone")

    private fun loseFile(screenshot: String) {
        scanIntoTaxes()
        app.returnAfterAndroidEndedTheApp { app.scan.delete() }
        app.waitForText(app.text(R.string.unsaved_scan_gone))
        assertNoDialog()
        app.screenshot(screenshot)

        // Without the note, the user would not know. So it stays until they have closed it.
        app.returnAfterAndroidEndedTheApp { app.archive.makeUnlistable("Medical") }
        app.waitForText(app.text(R.string.reconnect_title))
        app.compose.onNodeWithText(app.text(R.string.unsaved_scan_gone)).assertIsDisplayed()
        app.returnAfterAndroidEndedTheApp { app.archive.makeReadable() }
        assertNoDialog()
        app.compose.onNodeWithText(app.text(R.string.unsaved_scan_gone)).assertIsDisplayed()

        app.compose.onNodeWithContentDescription(app.text(R.string.dismiss)).performClick()
        app.compose.onNodeWithText(app.text(R.string.unsaved_scan_gone)).assertDoesNotExist()
        app.returnAfterAndroidEndedTheApp()
        assertNoDialog()
        app.compose.onNodeWithText(app.text(R.string.unsaved_scan_gone)).assertDoesNotExist()
    }

    /** The dialog would be in front of the button for reconnecting. */
    @Test
    fun withoutTheArchive_theScanWaitsForIt() {
        scanIntoTaxes()
        app.returnAfterAndroidEndedTheApp { app.archive.makeUnlistable("Medical") }
        app.waitForText("Reconnect your archive")
        app.compose.onNodeWithText("Name scanned document").assertDoesNotExist()
        app.compose.onNodeWithText(app.text(R.string.unsaved_scan_waiting)).assertIsDisplayed()
        // Another scan would replace this one.
        app.compose.onNodeWithContentDescription("Scan").assertDoesNotExist()
        app.screenshot("unsaved-scan-waits")

        app.archive.makeReadable()
        app.pickSampleArchive(R.string.reconnect_choose)
        app.waitForText("Name scanned document")
        app.compose.onNode(field("Folder")).assertTextContains("Taxes")
        app.compose.onNode(field("PDF name")).assertTextContains("Letter")
        app.compose.onNodeWithText(app.text(R.string.unsaved_scan_waiting)).assertDoesNotExist()
        save()
        app.compose.onNodeWithContentDescription("Scan").assertIsDisplayed()
    }

    /** As on a slow connection to the FRITZ!Box. */
    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun whileTheArchiveLoads_theScanIsMentioned() {
        scanIntoTaxes()
        app.returnAfterAndroidEndedTheApp { app.archive.makeSlow() }
        app.waitForSlowListing()
        app.compose.onNodeWithText(app.text(R.string.unsaved_scan_waiting)).assertIsDisplayed()
        app.compose.onNodeWithContentDescription(app.text(R.string.scan)).assertDoesNotExist()
        app.screenshot("de-dark-unsaved-scan-while-loading")
        app.finishSlowListing()
        app.waitForText(app.text(R.string.name_scan_title))
        app.compose.onNode(field(app.text(R.string.pdf_name))).assertTextContains("Letter")
    }

    @Test
    fun aSecondEndBeforeTheArchiveIsBack_keepsTheScanToo() {
        scanIntoTaxes()
        app.returnAfterAndroidEndedTheApp { app.archive.makeUnlistable("Medical") }
        app.waitForText("Reconnect your archive")
        app.returnAfterAndroidEndedTheApp { app.archive.makeReadable() }
        app.waitForText("Name scanned document")
        app.compose.onNode(field("Folder")).assertTextContains("Taxes")
        app.compose.onNode(field("PDF name")).assertTextContains("Letter")
    }

    private fun scanIntoTaxes() {
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNode(field(app.text(R.string.folder))).performClick()
        app.compose.onNode(hasText("Taxes") and hasAnyAncestor(isPopup())).performClick()
        app.compose.onNode(field(app.text(R.string.sender))).performTextReplacement("Musterwerke")
        app.compose.onNode(field(app.text(R.string.pdf_name))).performTextReplacement("Letter")
    }

    private fun save() {
        app.compose.onNodeWithText("Save").assertIsEnabled().performClick()
        app.waitForText("Document saved as Letter.pdf")
    }

    private fun assertNoDialog() {
        app.waitForText("Car policy")
        app.compose.waitForIdle()
        app.compose.onNodeWithText(app.text(R.string.name_scan_title)).assertDoesNotExist()
    }
}
