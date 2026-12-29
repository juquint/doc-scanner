package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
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
        app.renameDocument("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
        app.compose.onNodeWithText("Letter").assertIsDisplayed()
        app.screenshot("rename-case")
    }

    @Test
    fun changingOnlyTheCase_renamesTheFileOnStorageThatIgnoresCase() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.renameDocument("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    @Test
    fun renamingInAFolderDeletedOutsideTheApp_saysThatTheFolderIsGone() {
        openArchiveWithLetter()
        app.archive.file("Insurance").deleteRecursively()
        app.renameDocument("letter", "Letter")
        app.waitForTextPart("Folder 'Insurance' no longer exists")
    }

    /** Some storage providers refuse a taken name instead of numbering it. */
    @Test
    fun changingOnlyTheCase_renamesTheFileThatIsInItsOwnWay() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.refuseRenaming { name ->
            app.archive.fileNames("Insurance").any { it.equals(name, ignoreCase = true) }
        }
        app.renameDocument("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    /** The name in between is ".pdf", which the user could not choose. */
    @Test
    fun changingOnlyTheCaseOfADoubledExtension_renamesTheFileWhereTheStorageOnlyPretendsTo() {
        openArchiveWithLetter()
        app.renameDocument("letter", ".pdf.pdf")
        app.waitForText("Document renamed to .pdf.pdf")
        app.archive.pretendCaseChanges()
        app.renameDocument(".pdf", ".pdf.PDF")
        app.waitForText("Document renamed to .pdf.PDF")
        assertEquals(setOf("Car policy.pdf", "Home contents.pdf", ".pdf.PDF"), app.archive.fileNames("Insurance"))
    }

    /** The provider's answer about the single document cannot be relied on; the folder's listing can. */
    @Test
    fun changingOnlyTheCase_renamesTheFileWhoseNameCannotBeQueried() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.makeUnqueryable("Insurance/Letter (1).pdf")
        app.renameDocument("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    @Test
    fun changingOnlyTheCase_renamesTheFileWhereTheStorageOnlyPretendsTo() {
        openArchiveWithLetter()
        app.archive.pretendCaseChanges()
        app.renameDocument("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    @Test
    fun aCaseChangeThatStopsHalfway_isReportedWithTheNameTheDocumentHasNow() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.refuseRenaming {
            it.equals("letter.pdf", ignoreCase = true) && !app.archive.file("Insurance/letter.pdf").exists()
        }
        app.renameDocument("letter", "Letter")
        app.waitForTextPart("Could not rename document")
        app.screenshot("rename-case-halfway")
        app.waitForTextPart("now called 'Letter (1).pdf'")
        assertLetterIsNow("Letter (1)")

        app.archive.refuseRenaming { false }
        app.renameDocument("Letter (1)", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    @Test
    fun aCaseChangeThatCannotBeConfirmed_isReportedAndKeepsTheDetails() {
        openArchiveWithLetter()
        app.archive.makeUnlistableOnceRenaming("Insurance")
        app.renameDocument("letter", "Letter")
        assertUnconfirmedAndThenListedAs("Letter")
    }

    @Test
    fun aCaseChangeTheStorageOnlyPretendsAndThatCannotBeConfirmed_keepsTheDetails() {
        openArchiveWithLetter()
        app.archive.pretendCaseChanges()
        app.archive.makeUnlistableOnceRenaming("Insurance")
        app.renameDocument("letter", "Letter")
        assertUnconfirmedAndThenListedAs("letter")
    }

    @Test
    fun aCaseChangeWithAnOutdatedListing_isNotTakenForRefused() {
        openArchiveWithLetter()
        app.archive.makeListingOutdated("Insurance")
        app.renameDocument("letter", "Letter")
        assertUnconfirmedAndThenListedAs("Letter")
    }

    @Test
    fun changingOnlyTheCase_renamesTheFileWhereTheStorageWronglyReportsFailures() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.failAfterRenaming()
        app.renameDocument("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    /** As when the connection is lost while the storage provider renames. */
    @Test
    fun aCaseChangeWithoutAnAnswerOrAListing_keepsTheDetails() {
        openArchiveWithLetter()
        app.archive.failAfterRenaming()
        app.archive.makeUnlistableOnceRenaming("Insurance")
        app.renameDocument("letter", "Letter")
        assertUnconfirmedAndThenListedAs("Letter")
    }

    @Test
    fun anotherNameWithoutAnAnswerOrAListing_keepsTheDetails() {
        openArchiveWithLetter()
        app.archive.failAfterRenaming()
        app.archive.makeUnlistableOnceRenaming("Insurance")
        app.renameDocument("letter", "No: tice")
        assertUnconfirmedAndThenListedAs("No_ tice")
    }

    @Test
    fun anotherNameWithoutAnAnswerAndWithAnOutdatedListing_keepsTheDetails() {
        openArchiveWithLetter()
        app.archive.failAfterRenaming()
        app.archive.makeListingOutdated("Insurance")
        app.renameDocument("letter", "Notice")
        assertUnconfirmedAndThenListedAs("Notice")
    }

    @Test
    fun anotherNameTheStorageAdjustsAndWronglyReportsAsFailed_isApplied() {
        openArchiveWithLetter()
        app.archive.failAfterRenaming()
        app.renameDocument("letter", "No: tice")
        app.waitForText("Document renamed to No_ tice.pdf")
        assertLetterIsNow("No_ tice")
    }

    @Test
    fun anotherNameTheStorageAdjustsAndWronglyReportsAsFailed_isAppliedOnceIfTheUriStays() {
        openArchiveWithLetter()
        app.archive.keepUrisWhenRenaming()
        app.archive.failAfterRenaming()
        app.renameDocument("letter", "No: tice")
        app.waitForText("Document renamed to No_ tice.pdf")
        assertLetterIsNow("No_ tice")
    }

    @Test
    fun changingOnlyTheCase_renamesTheFileWhereTheUriStays() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.keepUrisWhenRenaming()
        app.renameDocument("letter", "Letter")
        app.waitForText("Document renamed to Letter.pdf")
        assertLetterIsNow("Letter")
    }

    /** The app still shows the old name. */
    @Test
    fun theNameTheFileAlreadyGotOutsideTheApp_isTakenOver() {
        openArchiveWithLetter()
        app.archive.renameOutsideTheApp("Insurance/letter.pdf", "Notice.pdf")
        app.archive.refuseRenaming()
        app.renameDocument("letter", "Notice")
        app.waitForText("Document renamed to Notice.pdf")
        assertLetterIsNow("Notice")
    }

    @Test
    fun theNameTheFileAlreadyGotOutsideTheAppInOtherCase_isApplied() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.keepUrisWhenRenaming()
        app.archive.renameOutsideTheApp("Insurance/letter.pdf", "Notice.pdf")
        app.renameDocument("letter", "notice")
        app.waitForText("Document renamed to notice.pdf")
        assertLetterIsNow("notice")
    }

    /** "Letter (1)" is confirmed, but not the step from there to "Letter". */
    @Test
    fun aCaseChangeWhoseLastStepCannotBeConfirmed_keepsTheDetails() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.makeUnlistableOnceRenaming("Insurance", times = 2)
        app.renameDocument("letter", "Letter")
        assertUnconfirmedAndThenListedAs("Letter")
    }

    /** Nothing was renamed, so what the app remembers about it must not move the details to the next scan. */
    @Test
    fun anUnconfirmedNameThatWasNotApplied_leavesTheDetailsWithTheDocument() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.archive.makeUnlistableOnceRenaming("Insurance")
        app.renameDocument("letter", "Notice")
        assertUnconfirmedAndThenListedAs("letter")

        app.archive.file("Insurance/letter.pdf").delete()
        // Saving renames the finished file.
        app.archive.refuseRenaming { false }
        saveScanWithoutDetailsAs("Notice")
        assertEquals(DocumentDetails(), detailsOf("Notice"))
    }

    @Test
    fun aScanSavedAfterAnUnconfirmedRename_leavesTheDetailsWithTheRenamedDocument() {
        openArchiveWithLetter()
        renameWithoutAnswerOrListing("No: tice")
        app.archive.makeReadable()
        saveScanWithoutDetailsAs("Ticket")
        assertEquals(LETTER_DETAILS, detailsOf("No_ tice"))
        assertEquals(DocumentDetails(), detailsOf("Ticket"))
    }

    @Test
    fun aScanSavedUnderTheOldNameAfterAnUnconfirmedRename_getsNoDetails() {
        openArchiveWithLetter()
        renameWithoutAnswerOrListing("Notice")
        app.archive.makeReadable()
        saveScanWithoutDetailsAs("letter")
        assertEquals(LETTER_DETAILS, detailsOf("Notice"))
        assertEquals(DocumentDetails(), detailsOf("letter"))
    }

    @Test
    fun detailsEnteredWhileARenameIsUnconfirmed_areKept() {
        openArchiveWithLetter()
        renameWithoutAnswerOrListing("Notice")
        app.archive.makeReadable()
        app.archive.makeStillLoading("Insurance")
        app.reloadDisturbedArchive()
        assertEquals(DocumentDetails(), detailsOf("Notice"))
        enterSender("Notice", "Musterfunk")

        app.reloadArchive()
        assertEquals(DocumentDetails(sender = "Musterfunk"), detailsOf("Notice"))
    }

    @Test
    fun detailsEnteredUnderTheOldNameWhileACaseChangeIsUnconfirmed_areKept() {
        openArchiveWithLetter()
        app.archive.makeListingOutdated("Insurance")
        app.renameDocument("letter", "Letter")
        app.waitForTextPart("did not confirm the new name")
        enterSender("letter", "Musterfunk")

        app.reloadArchive()
        assertEquals(LETTER_DETAILS.copy(sender = "Musterfunk"), detailsOf("Letter"))
    }

    /** The storage provider has answered that it is "Letter (1)", but the folder cannot be listed. */
    @Test
    fun aNumberedCaseChangeThatCannotBeConfirmed_keepsTheDetailsAlsoNextToANewDocument() {
        openArchiveWithLetter()
        numberWithoutListing()
        app.archive.addDocument("Insurance/Added.pdf")

        app.reloadArchive()
        assertEquals(LETTER_DETAILS, detailsOf("Letter (1)"))
        assertEquals(DocumentDetails(), detailsOf("Added"))
    }

    @Test
    fun aNumberedCaseChangeThatCannotBeConfirmed_keepsTheDetailsAlsoWhenTheAppIsClosed() {
        openArchiveWithLetter()
        numberWithoutListing()
        app.archive.makeReadable()

        app.restartApp()
        assertEquals(LETTER_DETAILS, detailsOf("Letter (1)"))
    }

    private fun numberWithoutListing() {
        app.archive.makeCaseInsensitive()
        app.archive.makeUnlistableOnceRenaming("Insurance")
        app.renameDocument("letter", "Letter")
        app.waitForTextPart("did not confirm the new name")
    }

    /** Neither new document has the requested name, so the app cannot tell which one it was. */
    @Test
    fun aRenamedDocumentThatCannotBeToldFromANewOne_isReportedAndTheArchiveLoaded() {
        openArchiveWithLetter()
        app.archive.failAfterRenaming()
        app.archive.addDocumentOnceRenaming("Insurance/Added.pdf")
        app.renameDocument("letter", "No: tice")
        app.waitForTextPart("no longer found under this name")
        assertEquals(DocumentDetails(), detailsOf("Added"))
        assertEquals(DocumentDetails(), detailsOf("No_ tice"))
    }

    @Test
    fun tryingAnUnconfirmedRenameAgain_showsTheDocumentUnderItsNewName() {
        openArchiveWithLetter()
        app.archive.makeListingOutdated("Insurance")
        app.renameDocument("letter", "Letter")
        app.waitForTextPart("did not confirm the new name")
        app.archive.makeReadable()

        app.renameDocument("letter", "Letter")
        app.waitForTextPart("no longer found under this name")
        app.screenshot("rename-again")
        assertLetterIsNow("Letter")
    }

    @Test
    fun aDocumentAddedMeanwhileInAFolderStillLoading_isNotTakenForTheRenamedOne() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.archive.addDocumentAndListOnlyThatOnceRenaming("Insurance/Added.pdf")
        app.renameDocument("letter", "Notice")
        app.waitForTextPart("did not confirm the new name")

        app.reloadArchive()
        assertEquals(LETTER_DETAILS, detailsOf("letter"))
        assertEquals(DocumentDetails(), detailsOf("Added"))
    }

    /** The other document shows up only after the check whether the name is taken. */
    @Test
    fun aDocumentListedLate_isNotTakenForTheRenamedOne() {
        openArchiveWithLetter()
        val carPolicy = detailsOf("Car policy")
        app.archive.refuseRenaming()
        app.archive.makeStillLoadingUntilRenaming("Insurance")
        app.renameDocument("letter", "Car policy")
        app.waitForText("Document renamed to Car policy (1).pdf")
        assertLetterIsNow("Car policy (1)")
        assertEquals(carPolicy, detailsOf("Car policy"))
    }

    @Test
    fun aCaseChangeTheStorageRefuses_isReportedAndChangesNothing() {
        openArchiveWithLetter()
        app.archive.refuseRenaming { it == "Letter.pdf" }
        app.renameDocument("letter", "Letter")
        app.waitForTextPart("did not apply the new name")
        app.screenshot("rename-case-refused")
        assertRefusedAndUnchanged("did not apply the new name")
    }

    @Test
    fun aCaseChangeOnStorageThatCannotRename_isReportedAndChangesNothing() {
        openArchiveWithLetter()
        app.archive.makeCaseInsensitive()
        app.archive.refuseRenaming()
        app.renameDocument("letter", "Letter")
        assertRefusedAndUnchanged("did not apply the new name")
    }

    @Test
    fun anotherNameOnStorageThatCannotRename_isAppliedToACopy() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.renameDocument("letter", "Notice")
        app.waitForText("Document renamed to Notice.pdf")
        assertLetterIsNow("Notice")
    }

    @Test
    fun renamingADocumentThatIsOpenOnAPc_leavesNoSecondOne() {
        openArchiveWithLetter()
        app.archive.openOnPc("Insurance/letter.pdf")
        app.renameDocument("letter", "Notice")
        assertRefusedAndUnchanged("can neither be renamed nor deleted")
    }

    /** The copy cannot be deleted either, for example because a virus scanner on the PC reads it. */
    @Test
    fun aCopyThatStaysAfterAFailedRename_isReportedAndListed() {
        openArchiveWithLetter()
        app.archive.openOnPc("Insurance/letter.pdf")
        app.archive.openOnPc("Insurance/Notice.pdf")
        app.renameDocument("letter", "Notice")
        app.waitForTextPart("a copy named 'Notice.pdf' may be left")
        app.screenshot("rename-copy-left")
        assertEquals(LETTER_DETAILS, detailsOf("letter"))
        assertEquals(DocumentDetails(), detailsOf("Notice"))
    }

    @Test
    fun aRenameWhoseOriginalIsDeletedWithoutAnAnswer_isApplied() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.archive.storage.failsAfterDeleting = true
        app.renameDocument("letter", "Notice")
        app.waitForText("Document renamed to Notice.pdf")
        assertLetterIsNow("Notice")
    }

    @Test
    fun aConnectionLostAfterDeletingTheOriginal_keepsTheCopyWithTheDetails() {
        openArchiveWithLetter()
        val id = app.document("letter.pdf").metadataId
        app.archive.refuseRenaming()
        app.archive.loseConnectionOnceDeleting("Insurance/letter.pdf", deletes = true)
        app.renameDocument("letter", "Notice")
        app.waitForTextPart("may be in the folder twice")
        app.screenshot("rename-original-unconfirmed")

        app.reloadArchive()
        assertLetterIsNow("Notice")
        // The same row, or the backup would send the document again.
        assertEquals(id, app.document("Notice.pdf").metadataId)
    }

    @Test
    fun aConnectionLostAfterDeletingTheOriginal_keepsTheDetailsAlsoWhenTheAppIsClosed() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.archive.loseConnectionOnceDeleting("Insurance/letter.pdf", deletes = true)
        app.renameDocument("letter", "Notice")
        app.waitForTextPart("may be in the folder twice")
        app.archive.makeReadable()

        app.restartApp()
        assertLetterIsNow("Notice")
    }

    @Test
    fun aConnectionLostBeforeDeletingTheOriginal_keepsBothWithTheDetails() {
        openArchiveWithLetter()
        app.archive.loseConnectionOnceDeleting("Insurance/letter.pdf", deletes = false)
        app.renameDocument("letter", "Notice")
        app.waitForTextPart("may be in the folder twice")

        app.reloadArchive()
        assertEquals(LETTER_DETAILS, detailsOf("letter"))
        assertEquals(LETTER_DETAILS, detailsOf("Notice"))
    }

    @Test
    fun aConnectionLostForAMomentAfterDeletingTheOriginal_isSettledByTheReload() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.archive.loseConnectionBrieflyOnceDeleting()
        app.renameDocument("letter", "Notice")
        app.waitForText("Document renamed to Notice.pdf")
        assertLetterIsNow("Notice")
    }

    @Test
    fun aConnectionLostForAMomentAfterRenaming_isSettledByTheReload() {
        openArchiveWithLetter()
        app.archive.failAfterRenaming()
        app.archive.loseConnectionBrieflyOnceRenaming()
        app.renameDocument("letter", "Notice")
        app.waitForText("Document renamed to Notice.pdf")
        assertLetterIsNow("Notice")
    }

    /** The network drive only marks the original, and deletes it when the PC closes it. */
    @Test
    fun anOriginalThatIsDeletedOnlyLater_leavesTheCopyWithTheDetails() {
        openArchiveWithLetter()
        app.archive.markAsDeletedOnly("Insurance/letter.pdf")
        app.renameDocument("letter", "Notice")
        app.waitForTextPart("may be in the folder twice")

        app.archive.file("Insurance/letter.pdf").delete()
        app.reloadArchive()
        assertLetterIsNow("Notice")
    }

    @Test
    fun aConnectionLostWhileCopying_isReportedWithTheCopyThatMayBeLeft() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.archive.storage.losesConnectionAt = "Insurance/Notice.pdf"
        app.renameDocument("letter", "Notice")
        app.waitForTextPart("a copy named 'Notice.pdf' may be left")

        app.archive.storage.isUnreachable = false
        app.reloadArchive()
        assertEquals(LETTER_DETAILS, detailsOf("letter"))
        assertEquals(DocumentDetails(), detailsOf("Notice"))
    }

    @Test
    fun aCopyCreatedWithoutAnAnswer_isRemoved() {
        openArchiveWithLetter()
        app.archive.refuseRenaming()
        app.archive.storage.failsAfterCreating = true
        app.renameDocument("letter", "Notice")
        assertRefusedAndUnchanged("neither renaming nor creating a replacement PDF")
    }

    @Test
    fun aNameThatAnotherDocumentHasInOtherCase_isRefused() {
        openArchiveWithLetter()
        app.renameDocument("letter", "CAR POLICY")
        assertRefusedAndUnchanged("already exists")
    }

    /** Files a scan as "letter.pdf" with date, kind and sender. */
    private fun openArchiveWithLetter() {
        app.openSampleArchive()
        app.finishScan { listOf("Kündigung", "Datum: 05.04.2026") }
        app.waitForText("5 Apr 2026")
        app.compose.onNode(field("Sender")).performTextReplacement("Musterwerke")
        app.compose.onNodeWithText("PDF name").performTextReplacement("letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as letter.pdf")
    }

    private fun assertUnconfirmedAndThenListedAs(name: String) {
        app.waitForTextPart("did not confirm the new name")
        app.reloadArchive()
        assertLetterIsNow(name)
    }

    private fun assertRefusedAndUnchanged(reason: String) {
        app.waitForTextPart(reason)
        app.compose.onNodeWithText("Cancel").performClick()
        app.reloadArchive()
        assertLetterIsNow("letter")
    }

    private fun assertLetterIsNow(name: String) {
        assertEquals(
            setOf("Car policy.pdf", "Home contents.pdf", "$name.pdf"),
            app.archive.fileNames("Insurance")
        )
        assertArrayEquals(samplePdf("Scan"), app.archive.file("Insurance/$name.pdf").readBytes())
        assertEquals(LETTER_DETAILS, detailsOf(name))
    }

    private fun detailsOf(name: String): DocumentDetails {
        val document = app.document("$name.pdf")
        return DocumentDetails(document.documentDate, document.kind, document.sender)
    }

    /** As when the connection is lost while the storage provider renames "letter". */
    private fun renameWithoutAnswerOrListing(to: String) {
        app.archive.failAfterRenaming()
        app.archive.makeUnlistableOnceRenaming("Insurance")
        app.renameDocument("letter", to)
        app.waitForTextPart("did not confirm the new name")
    }

    private fun enterSender(document: String, sender: String) {
        app.openDocumentMenu(document)
        app.compose.onNodeWithText("Edit details").performClick()
        app.compose.onNode(field("Sender")).performTextReplacement(sender)
        app.compose.onNodeWithText("Save").performClick()
        app.compose.waitUntil(10_000) { detailsOf(document).sender == sender }
    }

    private fun saveScanWithoutDetailsAs(name: String) {
        app.finishScan()
        app.compose.onNodeWithText("PDF name").performTextReplacement(name)
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as $name.pdf")
    }

    private companion object {
        val LETTER_DETAILS = DocumentDetails(LocalDate.of(2026, 4, 5), "Kündigung", "Musterwerke")
    }
}
