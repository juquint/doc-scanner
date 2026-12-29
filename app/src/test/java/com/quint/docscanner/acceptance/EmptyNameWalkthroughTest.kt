package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The user deletes everything before ".pdf" in the name. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "+de-rDE")
class EmptyNameWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aScanNamedOnlyPdf_isRefusedAndCanBeSavedUnderAnotherName() {
        app.openSampleArchive()
        val before = app.archive.fileNames("Insurance")
        app.finishScan()
        saveScanAs(".pdf")

        assertRefused(R.string.failed_save_document)
        app.screenshot("empty-name-scan-german")
        assertEquals(before, app.archive.fileNames("Insurance"))

        saveScanAs("Brief ?.pdf")
        app.waitForText(app.text(R.string.document_saved, "Brief.pdf"))
        assertEquals(before + "Brief.pdf", app.archive.fileNames("Insurance"))
    }

    @Test
    fun aDocumentRenamedToOnlyPdf_keepsItsName() {
        app.openSampleArchive()
        val before = app.archive.fileNames("Insurance")
        app.openDocumentMenu("Car policy")
        app.compose.onNodeWithText(app.text(R.string.rename)).performClick()
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement(".pdf")
        app.compose.onNodeWithText(app.text(R.string.rename)).performClick()

        assertRefused(R.string.failed_rename_document)
        app.screenshot("empty-name-rename-german")
        assertEquals(before, app.archive.fileNames("Insurance"))
    }

    private fun saveScanAs(name: String) {
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement(name)
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
    }

    private fun assertRefused(whatFailed: Int) {
        val error = app.text(R.string.error_with_cause, app.text(whatFailed), app.text(R.string.cause_document_name_empty))
        app.waitForText(error)
        app.compose.onNodeWithText(error).assertIsDisplayed()
    }
}
