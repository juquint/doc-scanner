package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.data.DocumentDetails
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class RenameWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun changingOnlyTheCase_renamesTheFile() {
        openArchiveWithLetter()
        rename("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
        app.compose.onNodeWithText("Letter").assertIsDisplayed()
        app.screenshot("rename-case")
    }

    @Test
    fun changingOnlyTheCase_renamesTheFileOnStorageThatIgnoresCase() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        rename("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    /** Some storage providers refuse a taken name instead of numbering it. */
    @Test
    fun changingOnlyTheCase_renamesTheFileThatIsInItsOwnWay() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.refuseRenaming { name ->
            app.archive.fileNames("Insurance").any { it.equals(name, ignoreCase = true) }
        }
        rename("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    @Test
    fun aCaseChangeTheStorageRefuses_isReportedAndChangesNothing() {
        openArchiveWithLetter()
        app.archive.refuseRenaming { it == "Letter.pdf" }
        rename("letter", "Letter")
        waitForTextPart("did not apply the new name")
        app.screenshot("rename-case-refused")
        assertLetterIsNow("letter")
    }

    @Test
    fun aCaseChangeOnStorageThatCannotRename_isReportedAndChangesNothing() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.refuseRenaming()
        rename("letter", "Letter")
        waitForTextPart("did not apply the new name")
        assertLetterIsNow("letter")
    }

    @Test
    fun anotherNameOnStorageThatCannotRename_isAppliedToACopy() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        rename("letter", "Notice")
        app.waitForText("Document renamed to Notice.pdf")
        assertLetterIsNow("Notice")
    }

    @Test
    fun aNameThatAnotherDocumentHasInOtherCase_isRefused() {
        openArchiveWithLetter()
        rename("letter", "CAR POLICY")
        waitForTextPart("already exists")
        assertLetterIsNow("letter")
    }

    /** Files a scan as "letter.pdf" with date, kind and sender. */
    private fun openArchiveWithLetter() {
        app.openSampleArchive()
        app.finishScan { listOf("Kündigung", "Datum: 05.04.2026") }
        app.waitForText("5 Apr 2026")
        app.compose.onNodeWithText("Sender").performTextReplacement("Musterwerke")
        app.compose.onNodeWithText("PDF name").performTextReplacement("letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as letter.pdf")
    }

    private fun rename(from: String, to: String) {
        app.compose.onNodeWithContentDescription("More options for $from.pdf").performClick()
        app.compose.onNodeWithText("Rename").performClick()
        app.compose.onNodeWithText("PDF name").performTextReplacement(to)
        app.compose.onNode(hasText("Rename") and hasClickAction()).performClick()
    }

    private fun waitForTextPart(text: String) = app.compose.waitUntil(10_000) {
        app.compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertLetterIsNow(name: String) {
        assertEquals(
            setOf("Car policy.pdf", "Home contents.pdf", "$name.pdf"),
            app.archive.fileNames("Insurance")
        )
        assertArrayEquals(samplePdf("Scan"), app.archive.file("Insurance/$name.pdf").readBytes())
        val document = app.document("$name.pdf")
        assertEquals(
            DocumentDetails(LocalDate.of(2026, 4, 5), "Kündigung", "Musterwerke"),
            DocumentDetails(document.documentDate, document.kind, document.sender)
        )
    }
}
