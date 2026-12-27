package com.quint.docscanner.acceptance

import android.view.MotionEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Closing the dialog after a scan by accident does not cost the scan. */
@RunWith(AndroidJUnit4::class)
class ClosedScanDialogWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aTapNextToTheDialog_changesNothing() {
        scanAndEnterName()
        tapNextToTheDialog()
        assertQuestion(isShown = false)
        assertEntered()
    }

    @Test
    fun goingBack_asksBeforeTheScanIsDiscarded() = goBackAndDecide("discard-scan")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun goingBack_inGermanAndDark() = goBackAndDecide("de-dark-discard-scan")

    private fun goBackAndDecide(screenshot: String) {
        scanAndEnterName()
        goBack()
        assertQuestion(isShown = true)
        app.screenshot(screenshot)
        app.compose.onNodeWithText(app.text(R.string.keep_scan)).performClick()
        assertQuestion(isShown = false)
        assertEntered()

        goBack()
        app.compose.activityRule.scenario.recreate()
        assertQuestion(isShown = true)
        app.compose.onNodeWithText(app.text(R.string.discard)).performClick()
        app.compose.onNodeWithText(app.text(R.string.name_scan_title)).assertDoesNotExist()

        // Nothing of it is left for the next scan.
        app.finishScan()
        assertQuestion(isShown = false)
    }

    /** One gesture too many, for example after closing the dialog for a new folder. */
    @Test
    fun goingBackFromTheQuestion_keepsTheScan() {
        scanAndEnterName()
        app.compose.onNode(field("Folder")).performClick()
        app.compose.onNodeWithText("New folder").performClick()
        goBack()
        assertQuestion(isShown = false)
        goBack()
        assertQuestion(isShown = true)
        goBack()
        assertQuestion(isShown = false)
        assertEntered()

        goBack()
        tapNextToTheDialog()
        assertQuestion(isShown = false)
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Letter.pdf")
        assertTrue(app.archive.file("Insurance/Letter.pdf").exists())
    }

    @Test
    fun cancel_discardsTheScanAtOnce() {
        scanAndEnterName()
        app.compose.onNodeWithText("Cancel").performClick()
        assertQuestion(isShown = false)
        app.compose.onNodeWithText("Name scanned document").assertDoesNotExist()
    }

    /** It is the same dialog, but closing it costs only the typed name. */
    @Test
    fun renaming_isClosedByATapNextToItAndByGoingBack() {
        app.openSampleArchive()
        for (close in listOf(::tapNextToTheDialog, ::goBack)) {
            app.openDocumentMenu("Car policy")
            app.compose.onNodeWithText("Rename").performClick()
            app.compose.onNodeWithText("Rename document").assertIsDisplayed()
            close()
            assertQuestion(isShown = false)
            app.compose.onNodeWithText("Rename document").assertDoesNotExist()
        }
    }

    private fun scanAndEnterName() {
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNode(field(app.text(R.string.pdf_name))).performTextReplacement("Letter")
    }

    private fun assertEntered() {
        app.compose.onNodeWithText(app.text(R.string.name_scan_title)).assertIsDisplayed()
        app.compose.onNode(field(app.text(R.string.pdf_name))).assertTextContains("Letter")
    }

    private fun assertQuestion(isShown: Boolean) {
        app.compose.waitForIdle()
        val question = app.compose.onNodeWithText(app.text(R.string.discard_scan_title))
        if (isShown) question.assertIsDisplayed() else question.assertDoesNotExist()
    }

    private fun goBack() {
        app.compose.waitForIdle()
        Espresso.pressBack()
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
