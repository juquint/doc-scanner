package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The connection drops, or Android ends the app, while a scan is being saved. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "+de-rDE")
class InterruptedSaveWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun afterALostConnection_nothingIsKeptAndSavingAgainWorks() {
        scanAsLetter()
        app.archive.storage.onWrite = { app.archive.storage.isUnreachable = true }
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()

        val error = app.text(R.string.error_with_cause, app.text(R.string.failed_save_document), app.text(R.string.cause_pdf_not_saved))
        app.waitForText(error)
        app.compose.onNodeWithText(error).assertIsDisplayed()
        app.screenshot("save-interrupted-german")
        assertEquals(emptyList<String>(), letters())

        app.archive.storage.onWrite = {}
        app.archive.storage.isUnreachable = false
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        app.waitForText(app.text(R.string.document_saved, "Letter.pdf"))
        assertArrayEquals(samplePdf("Scan"), app.archive.file("Insurance/Letter.pdf").readBytes())
    }

    @Test
    fun aPdfThatGotItsName_isNotSavedASecondTimeAfterTheAppWasEnded() {
        scanAsLetter()
        app.archive.storage.beforeRenaming = {
            app.archive.storage.losesOnlyAnswers = true
            app.archive.storage.fails = { true }
        }
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        app.waitForTextPart(app.text(R.string.cause_pdf_not_saved))

        app.returnAfterAndroidEndedTheApp {
            app.archive.storage.beforeRenaming = {}
            app.archive.storage.fails = { false }
        }
        app.waitForText(app.text(R.string.name_scan_title))
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement("Letter new")
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()

        val told = app.text(R.string.document_saved_before, "Letter.pdf", "Insurance")
        app.waitForText(told)
        app.screenshot("scan-was-saved-before-german")
        assertEquals(listOf("Letter.pdf"), letters())
    }

    private fun scanAsLetter() {
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement("Letter")
    }

    private fun letters() = app.archive.fileNames("Insurance").filter { it.startsWith("Letter") }
}
