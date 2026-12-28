package com.quint.docscanner.acceptance

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.acceptance.SamplePdfOpener.Companion.shown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class DeleteWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aDocumentThatIsOpenOnAPc_isNotDeletedAndKeepsItsDetails() {
        app.openSampleArchive()
        app.archive.openOnPc(CAR_POLICY)
        delete()
        app.waitForTextPart("may be open on a computer")
        app.screenshot("delete-open-on-pc")
        app.compose.onNodeWithText("Cancel").performClick()
        app.reloadArchive()
        assertKeptWithDetails()
    }

    @Test
    fun aDocumentTheStorageRefusesToDelete_keepsItsDetails() {
        app.openSampleArchive()
        app.archive.openOnPc(CAR_POLICY, pretendsDeleting = false)
        delete()
        app.waitForTextPart("may be open on a computer")
        app.compose.onNodeWithText("Cancel").performClick()
        app.reloadArchive()
        assertKeptWithDetails()
    }

    @Test
    @Config(qualifiers = "de")
    fun aDocumentThatIsOpenOnAPc_staysOpenInTheViewer_inGerman() {
        app.openSampleArchive()
        app.archive.openOnPc(CAR_POLICY)
        app.compose.onNodeWithText("Car policy").performClick()
        app.waitForText(shown("Car policypdf"))
        delete()
        app.waitForTextPart("am PC geöffnet")
        app.screenshot("delete-open-on-pc-viewer-german")
        app.compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        app.waitForText(shown("Car policypdf"))
        Espresso.pressBack()
        app.waitForText("Home contents")
        app.reloadArchive()
        assertKeptWithDetails()
    }

    @Test
    fun aConnectionLostBeforeDeleting_isReportedAndKeepsTheDetails() {
        app.openSampleArchive()
        app.archive.loseConnectionOnceDeleting(CAR_POLICY, deletes = false)
        delete()
        app.waitForTextPart("not certain whether the document was deleted")
        app.screenshot("delete-unconfirmed")
        app.reloadArchive()
        assertKeptWithDetails()
    }

    @Test
    fun aConnectionLostAfterDeleting_isReportedAndTheDocumentIsGoneLater() {
        app.openSampleArchive()
        app.archive.loseConnectionOnceDeleting(CAR_POLICY, deletes = true)
        delete()
        app.waitForTextPart("not certain whether the document was deleted")
        app.reloadArchive()
        assertFalse("Car policy.pdf" in app.documentNames())
    }

    @Test
    fun aDeletionOfWhichOnlyTheAnswerIsLost_isReportedAsDone() {
        app.openSampleArchive()
        app.archive.storage.failsAfterDeleting = true
        delete()
        app.waitForText("Document deleted")
        assertFalse(app.archive.file(CAR_POLICY).exists())
        assertFalse("Car policy.pdf" in app.documentNames())
    }

    @Test
    fun aConnectionLostForAMomentAfterDeleting_isSettledByTheReload_andClosesTheViewer() {
        app.openSampleArchive()
        app.archive.loseConnectionBrieflyOnceDeleting()
        app.compose.onNodeWithText("Car policy").performClick()
        app.waitForText(shown("Car policypdf"))
        delete()
        app.waitForText("Document deleted")
        app.waitForText("Home contents")
        assertFalse("Car policy.pdf" in app.documentNames())
    }

    @Test
    fun aConnectionLostForAMomentBeforeDeleting_isSettledByTheReload_andLeavesTheViewerOpen() {
        app.openSampleArchive()
        app.archive.openOnPc(CAR_POLICY)
        app.archive.loseConnectionBrieflyOnceDeleting()
        app.compose.onNodeWithText("Car policy").performClick()
        app.waitForText(shown("Car policypdf"))
        delete()
        app.waitForTextPart("It is still there")
        // Unlike after a refused deletion, because only the reload has shown it.
        app.compose.onNodeWithText(app.text(R.string.delete_title)).assertDoesNotExist()
        app.waitForText(shown("Car policypdf"))
        assertKeptWithDetails()
    }

    private fun delete() = app.deleteDocument("Car policy")

    private fun assertKeptWithDetails() {
        assertTrue(app.archive.file(CAR_POLICY).exists())
        assertEquals(LocalDate.of(2026, 3, 1), app.document("Car policy.pdf").documentDate)
    }

    private companion object {
        const val CAR_POLICY = "Insurance/Car policy.pdf"
    }
}
