package com.quint.docscanner.acceptance

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.acceptance.SamplePdfOpener.Companion.shown
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class MoveWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aDocument_isMovedToTheChosenFolderWithItsDetails() {
        app.openSampleArchive()
        val dao = ArchiveDatabase.getInstance(app.compose.activity).documentMetadataDao()
        runBlocking {
            dao.change(app.archive.uri.toString(), app.document("Car policy.pdf").uri.toString()) {
                it.copy(kind = "Versicherungsschein", sender = "Musterversicherung")
            }
        }
        app.reloadArchive()
        val before = app.document("Car policy.pdf")
        openDialog()
        confirmButton().assertIsNotEnabled()
        app.compose.onNode(field("Folder")).performClick()
        // It is there already.
        app.compose.onNode(entry("Insurance")).assertDoesNotExist()
        app.screenshot("move-choice")
        app.compose.onNode(entry("Taxes")).performClick()
        app.screenshot("move")
        confirmButton().performClick()

        app.waitForText("Document moved to 'Taxes'")
        app.screenshot("move-done")
        assertMoved()
        val after = app.document("Car policy.pdf")
        assertEquals(before.metadataId, after.metadataId)
        assertEquals(before.createdAt, after.createdAt)
        assertEquals("Versicherungsschein", after.kind)
        assertEquals("Musterversicherung", after.sender)
    }

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun anOpenDocument_staysOpenWhenItIsMovedToANewFolder_inGermanAndDark() {
        app.openSampleArchive()
        id = app.document("Car policy.pdf").metadataId
        app.compose.onNodeWithText("Car policy").performClick()
        app.waitForText(shown("Car policypdf"))
        app.openDocumentMenu("Car policy")
        app.screenshot("de-dark-move-menu")
        app.compose.onNodeWithText("Verschieben").performClick()
        app.compose.onNode(field("Ordner")).performClick()
        app.compose.onNode(entry("Neuer Ordner")).performClick()
        app.compose.onNodeWithText(app.text(R.string.folder_name)).performTextInput("Auto")
        app.compose.onNodeWithText("Erstellen").performClick()
        app.compose.waitUntil(10_000) { app.archive.file("Auto").isDirectory }
        app.finishSlowListing()

        app.compose.onNode(field("Ordner")).assertTextContains("Auto")
        app.compose.onNodeWithText(app.text(R.string.folder_ready, "Auto")).assertDoesNotExist()
        app.screenshot("de-dark-move-new-folder")
        confirmButton().performClick()
        app.waitForText("Dokument nach „Auto“ verschoben")
        app.compose.onNodeWithText(shown("Car policypdf")).assertExists()
        app.screenshot("de-dark-move-viewer")
        assertMoved("Auto")
    }

    @Test
    fun aTakenName_isReportedAndNothingIsMoved_andAnotherFolderCanBeChosen() {
        app.openSampleArchive()
        app.archive.addDocument("Taxes/CAR policy.pdf")
        move("Taxes")
        app.waitForTextPart("already exists")
        app.screenshot("move-name-taken")
        assertTrue(app.archive.file(CAR_POLICY).exists())

        choose("Medical")
        app.compose.onNodeWithText("already exists", substring = true).assertDoesNotExist()
        confirmButton().performClick()
        app.waitForText("Document moved to 'Medical'")
        assertMoved("Medical")
    }

    @Test
    fun aStorageThatDoesNotMove_isReportedAndTheDocumentStays() {
        app.openSampleArchive()
        app.archive.openOnPc(CAR_POLICY)
        move("Taxes")
        app.waitForTextPart("storage provider did not move it")
        app.screenshot("move-refused")
        app.compose.onNodeWithText("Cancel").performClick()
        app.reloadArchive()
        assertKept()
    }

    @Test
    fun aStorageThatOnlyPretendsToMove_isReportedAndTheDocumentStays() {
        app.openSampleArchive()
        app.archive.storage.pretendsMoving = true
        move("Taxes")
        app.waitForTextPart("storage provider did not move it")
        app.compose.onNodeWithText("Cancel").performClick()
        app.reloadArchive()
        assertKept()
    }

    @Test
    fun aMoveOfWhichOnlyTheAnswerIsLost_isReportedAsDone() {
        app.openSampleArchive()
        app.archive.storage.failsAfterMoving = true
        move("Taxes")
        app.waitForText("Document moved to 'Taxes'")
        assertMoved()
    }

    @Test
    fun aConnectionLostForAMomentAfterMoving_isSettledByTheReload() {
        app.openSampleArchive()
        app.archive.storage.failsAfterMoving = true
        app.archive.loseConnectionBrieflyOnceMoving()
        move("Taxes")
        app.waitForText("Document moved to 'Taxes'")
        assertMoved()
    }

    @Test
    fun aConnectionLostForAMomentBeforeMoving_isSettledByTheReload() {
        app.openSampleArchive()
        app.archive.openOnPc(CAR_POLICY)
        app.archive.loseConnectionBrieflyOnceMoving()
        move("Taxes")
        app.waitForTextPart("storage provider did not move it")
        assertKept()
    }

    /** With and without an answer that says where the document is now. */
    @Test
    fun aConnectionLostAfterMoving_isReportedAndKeepsTheDetails() {
        app.openSampleArchive()
        app.archive.makeUnlistableOnceMoving("Taxes")
        move("Taxes")
        app.waitForTextPart("not certain whether the document was moved")
        app.screenshot("move-unconfirmed")
        app.reloadArchive()
        assertMoved()

        app.archive.storage.failsAfterMoving = true
        app.archive.makeUnlistableOnceMoving("Medical")
        move("Medical")
        app.waitForTextPart("not certain whether the document was moved")
        app.reloadArchive()
        assertMoved("Medical")
    }

    @Test
    fun aMoveWithoutAnAnswerOrAListing_keepsTheDetailsAlsoWhenTheAppIsClosed() {
        app.openSampleArchive()
        app.archive.storage.failsAfterMoving = true
        app.archive.makeUnlistableOnceMoving("Taxes")
        move("Taxes")
        app.waitForTextPart("not certain whether the document was moved")
        app.archive.makeReadable()
        app.restartApp()
        assertMoved()
    }

    /** The archive could be read otherwise, and the details would be taken for those of a deleted document. */
    @Test
    fun aLoadThatCannotSettleTheMove_deletesNoDetails() {
        app.openSampleArchive()
        app.archive.storage.failsAfterMoving = true
        app.archive.makeUnlistableOnceMoving("Insurance")
        move("Taxes")
        app.waitForTextPart("not certain whether the document was moved")
        app.archive.makeReadable()
        app.archive.storage.unlistableOnce += "Insurance"
        app.reloadDisturbedArchive()
        app.reloadArchive()
        assertMoved()
    }

    @Test
    fun aMoveWithoutAnAnswer_isSettledAlsoWhenTheOldFolderIsGone() {
        app.openSampleArchive()
        app.archive.storage.failsAfterMoving = true
        app.archive.makeUnlistableOnceMoving("Taxes")
        move("Taxes")
        app.waitForTextPart("not certain whether the document was moved")
        app.archive.file("Insurance").deleteRecursively()
        app.reloadArchive()
        assertMoved()
    }

    /** The details are still at the old address then, where the new PDF is. */
    @Test
    fun aScanSavedUnderTheOldNameBeforeTheMoveIsSettled_leavesTheDetails() {
        app.openSampleArchive()
        app.archive.storage.failsAfterMoving = true
        app.archive.makeUnlistableOnceMoving("Taxes")
        move("Taxes")
        app.waitForTextPart("not certain whether the document was moved")
        app.archive.makeReadable()
        val repository = ArchiveRepository(app.compose.activity)
        val scan = app.scan.apply { writeBytes(samplePdf("Scan")) }
        runBlocking {
            repository.savePdf(Uri.fromFile(scan), app.archive.uri, ArchiveFolder("Insurance"), "Car policy", DocumentDetails())
        }
        app.reloadArchive()

        val (moved, scanned) = app.documents("Car policy.pdf").partition { it.folderName == "Taxes" }
        assertEquals(LocalDate.of(2026, 3, 1), moved.single().documentDate)
        assertEquals(id, moved.single().metadataId)
        assertNull(scanned.single().documentDate)
    }

    /** As when the app is closed during a move and opened again. */
    @Test
    fun aMoveThatStillGoesOn_isNotSettledByAnotherScreen() {
        app.openSampleArchive()
        val document = app.document("Car policy.pdf")
        id = document.metadataId
        app.archive.storage.failsAfterMoving = true
        // Each screen has one of its own.
        val (first, second) = List(2) { ArchiveRepository(app.compose.activity) }
        val hasBegun = CountDownLatch(1)
        val mayMove = CountDownLatch(1)
        app.archive.storage.beforeMoving = {
            hasBegun.countDown()
            mayMove.await(10, TimeUnit.SECONDS)
            // From now on, only the note says where the document is.
            app.archive.storage.unlistable += "Taxes"
        }
        runBlocking {
            val move = launch(Dispatchers.IO) {
                runCatching {
                    first.moveDocument(app.archive.uri, ArchiveFolder("Insurance"), document, ArchiveFolder("Taxes"))
                }
            }
            withContext(Dispatchers.IO) { assertTrue(hasBegun.await(10, TimeUnit.SECONDS)) }
            val settling = launch(Dispatchers.IO) { runCatching { second.settleMove(app.archive.uri) } }
            // Without waiting, it would forget the note by now.
            delay(500)
            mayMove.countDown()
            move.join()
            settling.join()
        }
        app.archive.makeReadable()
        app.reloadArchive()
        assertMoved()
    }

    /** The details would go to a file that has nothing to do with the document. */
    @Test
    fun anotherFileOfThatName_isNotTakenForADocumentThatWasNotMoved() {
        app.openSampleArchive()
        app.archive.openOnPc(CAR_POLICY)
        app.archive.makeUnlistableOnceMoving("Taxes", "Insurance")
        move("Taxes")
        app.waitForTextPart("not certain whether the document was moved")
        app.archive.addDocument("Taxes/Car policy.pdf")
        app.reloadArchive()

        val (kept, other) = app.documents("Car policy.pdf").partition { it.folderName == "Insurance" }
        assertEquals(LocalDate.of(2026, 3, 1), kept.single().documentDate)
        assertNull(other.single().documentDate)
    }

    @Test
    fun aDocumentThatIsGone_isReportedAndTakenOffTheList() {
        app.openSampleArchive()
        app.archive.file(CAR_POLICY).delete()
        move("Taxes")
        app.waitForTextPart("no longer found under this name")
        assertFalse("Car policy.pdf" in app.documentNames())
    }

    @Test
    fun aFolderThatIsGone_isReportedAndTheDocumentStays() {
        app.openSampleArchive()
        app.archive.file("Taxes").deleteRecursively()
        move("Taxes")
        app.waitForTextPart("Folder 'Taxes' no longer exists")
        app.compose.onNodeWithText("Cancel").performClick()
        app.reloadArchive()
        assertKept()
    }

    @Test
    fun aMovedDocument_isStillFoundByItsTextWithoutReadingItAgain() {
        app.pdfs.put("Car policypdf", "Kabel")
        app.openSampleArchive()
        app.letReadingStart()
        app.compose.waitUntil(10_000) { app.pdfs.read.isNotEmpty() }
        app.archive.storage.changesDateWhenMoving = true
        move("Taxes")
        app.waitForText("Document moved to 'Taxes'")
        app.reloadArchive()
        app.compose.onNodeWithText("Search", substring = true).performTextInput("Kabel")
        app.waitForTextPart("Kabel")
        app.waitForText("Car policy")
        // Otherwise it would be waiting to be read again.
        app.compose.onNodeWithText(app.text(R.string.unread_in_search_one, "1")).assertDoesNotExist()
    }

    /** Of the document before it was moved. Its text belongs to it. */
    private var id: Long? = null

    private fun openDialog() {
        id = app.document("Car policy.pdf").metadataId
        app.openDocumentMenu("Car policy")
        app.compose.onNodeWithText(app.text(R.string.move)).performClick()
    }

    private fun move(folder: String) {
        openDialog()
        choose(folder)
        confirmButton().performClick()
    }

    private fun choose(folder: String) {
        app.compose.onNode(field(app.text(R.string.folder))).performClick()
        app.compose.onNode(entry(folder)).performClick()
    }

    private fun entry(name: String) = hasText(name) and hasAnyAncestor(isPopup())

    private fun confirmButton() = button(R.string.move)

    private fun button(@StringRes text: Int) =
        app.compose.onNode(hasText(app.text(text)) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun assertMoved(folder: String = "Taxes") {
        assertFalse(app.archive.file(CAR_POLICY).exists())
        assertTrue(app.archive.file("$folder/Car policy.pdf").exists())
        assertDetailsIn(folder)
    }

    private fun assertKept() {
        assertTrue(app.archive.file(CAR_POLICY).exists())
        assertDetailsIn("Insurance")
    }

    private fun assertDetailsIn(folder: String) {
        val document = app.document("Car policy.pdf")
        assertEquals(folder, document.folderName)
        assertEquals(LocalDate.of(2026, 3, 1), document.documentDate)
        assertEquals(checkNotNull(id), document.metadataId)
    }

    private companion object {
        const val CAR_POLICY = "Insurance/Car policy.pdf"
    }
}
