package com.quint.docscanner.acceptance

import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class SelectionWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aLongPressOrTheMenu_beginsASelection_andTheCrossOrBackEndsIt() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        assertBar(1)
        app.compose.onNodeWithContentDescription(app.text(R.string.scan)).assertDoesNotExist()
        app.compose.onNodeWithText(app.text(R.string.my_documents)).assertDoesNotExist()
        tap(HOME_CONTENTS)
        assertBar(2)
        app.compose.onNodeWithText(HOME_CONTENTS).assertIsSelected()
        tap(CAR_POLICY)
        assertBar(1)
        // Nothing to do anything with, but the selection goes on.
        tap(HOME_CONTENTS)
        assertBar(0)
        action(R.string.delete).assertIsNotEnabled()
        action(R.string.select_all).assertIsEnabled()
        action(R.string.end_selection).performClick()
        assertNotSelecting()

        app.openDocumentMenu(CAR_POLICY)
        app.compose.onNodeWithText(app.text(R.string.select)).performClick()
        assertBar(1)
        Espresso.pressBack()
        assertNotSelecting()
        assertEquals(0, app.viewer.openings)
    }

    @Test
    @Config(qualifiers = "+de-rDE-w448dp-h997dp")
    fun searchAndFilters_keepTheSelection_andTheBarCountsWhatTheyHide_inGerman() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(TAX_RETURN)
        tap(VACCINATION)
        app.screenshot("selection-de")
        search("Car")
        assertBar(3, notListed = 2)
        app.screenshot("selection-de-hidden")
        search("")
        assertBar(3)
        app.compose.onNode(hasText("Insurance") and hasClickAction()).performClick()
        assertBar(3, notListed = 2)
        // What is hidden stays selected.
        action(R.string.select_all).performClick()
        assertBar(4, notListed = 2)

        // The page with the folders has its own bar, and the selection is still there afterwards.
        app.compose.onNodeWithText(app.text(R.string.folders)).performClick()
        app.compose.onNodeWithText(app.text(R.string.my_documents)).assertExists()
        app.compose.onNodeWithText(app.text(R.string.documents)).performClick()
        assertBar(4, notListed = 2)
    }

    @Test
    @Config(qualifiers = "+de-rDE-w448dp-h997dp-night")
    fun theBar_fitsWithALargerFont_inDark() {
        RuntimeEnvironment.setFontScale(1.3f)
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        search("Vacc")
        assertBar(2, notListed = 2)
        app.screenshot("selection-de-dark-large-font")
    }

    @Test
    fun selectAll_takesWhatIsShown_alsoWhatIsFoundInTheText() {
        app.pdfs.put("Vaccination recordpdf", "Your policy")
        app.openSampleArchive()
        app.letReadingStart()
        app.compose.waitUntil(10_000) { app.pdfs.read.isNotEmpty() }
        longPress(HOME_CONTENTS)
        search("policy")
        app.waitForText(VACCINATION)
        action(R.string.select_all).performClick()
        assertBar(3, notListed = 1)
        app.screenshot("selection-all")
        search("")
        listOf(CAR_POLICY, HOME_CONTENTS, VACCINATION).forEach { app.compose.onNodeWithText(it).assertIsSelected() }
        app.compose.onNode(hasText(TAX_RETURN) and isSelected()).assertDoesNotExist()
    }

    @Test
    fun sharing_handsOverAllSelectedOnes_andKeepsTheSelection_evenIfAndroidEndsTheApp() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(VACCINATION)
        search("Car")
        action(R.string.share).performClick()

        val chooser = shadowOf(app.compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val intent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        val uris = listOf("Car policy.pdf", "Vaccination record.pdf").map { app.document(it).uri }
        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals("application/pdf", intent.type)
        assertEquals(uris, intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(uris, List(intent.clipData!!.itemCount) { intent.clipData!!.getItemAt(it).uri })
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertBar(2, notListed = 1)

        app.returnAfterAndroidEndedTheApp()
        app.waitForText(CAR_POLICY)
        assertBar(2, notListed = 1)
    }

    /** Until then, it is not known which of the selected documents are still there. */
    @Test
    fun aSelectionThatComesBack_isCountedBeforeTheArchiveHasLoaded() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(VACCINATION)
        app.returnAfterAndroidEndedTheApp { app.archive.makeSlow() }
        app.waitForSlowListing()
        assertBar(2)
        action(R.string.delete).assertIsNotEnabled()
        app.finishSlowListing()
        assertBar(2)
        action(R.string.delete).assertIsEnabled()
    }

    @Test
    fun aSingleSelectedDocument_isSharedAsOne() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        action(R.string.share).performClick()
        val chooser = shadowOf(app.compose.activity).nextStartedActivity
        val intent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertBar(1)
    }

    @Test
    fun severalDocuments_areMovedToOneFolder_andOneThatIsThereAlreadyStays() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(VACCINATION)
        tap(TAX_RETURN)
        val ids = listOf(CAR_POLICY, VACCINATION, TAX_RETURN).map { app.document("$it.pdf").metadataId }
        action(R.string.move).performClick()
        choose("Taxes")
        app.screenshot("selection-move")
        confirm(R.string.move)

        app.waitForText("2 documents moved to 'Taxes'")
        app.compose.onNodeWithText("Documents not moved").assertDoesNotExist()
        assertNotSelecting()
        val moved = listOf(CAR_POLICY, VACCINATION, TAX_RETURN).map { app.document("$it.pdf") }
        assertEquals(listOf("Taxes", "Taxes", "Taxes"), moved.map { it.folderName })
        assertEquals(ids, moved.map { it.metadataId })
        assertEquals(LocalDate.of(2026, 3, 1), moved.first().documentDate)
        assertEquals(setOf("Home contents.pdf"), app.archive.fileNames("Insurance"))
    }

    @Test
    fun severalDocuments_areMovedToANewFolder() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        action(R.string.move).performClick()
        app.compose.onNode(field(app.text(R.string.folder))).performClick()
        // All of them are there already.
        app.compose.onNode(entry("Insurance")).assertDoesNotExist()
        app.compose.onNode(entry(app.text(R.string.new_folder))).performClick()
        app.compose.onNodeWithText(app.text(R.string.folder_name)).performTextInput("House")
        app.compose.onNodeWithText(app.text(R.string.create)).performClick()
        app.compose.waitUntil(10_000) { app.archive.file("House").isDirectory }
        app.finishSlowListing()
        confirm(R.string.move)
        app.waitForText("2 documents moved to 'House'")
        assertEquals(setOf("Car policy.pdf", "Home contents.pdf"), app.archive.fileNames("House"))
    }

    @Test
    @Config(qualifiers = "+de-rDE-w448dp-h997dp")
    fun documentsThatCannotBeMoved_areNamedWithTheReasonAndStaySelected_inGerman() {
        app.openSampleArchive()
        app.archive.addDocument("Medical/Car policy.pdf")
        app.archive.openOnPc("Taxes/Tax return 2024.pdf")
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        tap(TAX_RETURN)
        action(R.string.move).performClick()
        choose("Medical")
        confirm(R.string.move)

        app.waitForText("Nicht verschobene Dokumente")
        app.screenshot("selection-de-move-failed")
        app.compose.onNodeWithText("Dokument nach „Medical“ verschoben").assertExists()
        app.compose.onNodeWithText("Car policy.pdf (Insurance): Es gibt bereits ein Dokument mit dem Namen „Car policy.pdf“").assertExists()
        app.compose.onNodeWithText("Tax return 2024.pdf (Taxes): Der Speicheranbieter hat es nicht", substring = true).assertExists()
        app.compose.onNodeWithText("OK").performClick()
        assertBar(2)
        app.compose.onNodeWithText(TAX_RETURN).assertIsSelected()
        assertEquals("Medical", app.document("Home contents.pdf").folderName)
        assertTrue(app.archive.file("Insurance/Car policy.pdf").exists())
    }

    @Test
    fun ofTwoDocumentsWithTheSameName_theOneThatFailedIsNamedWithItsFolder() {
        app.openSampleArchive()
        // The newest, so it is moved first and takes the name.
        app.archive.addDocument("Medical/Car policy.pdf")
        app.reloadArchive()
        app.openDocumentMenu(HOME_CONTENTS)
        app.compose.onNodeWithText(app.text(R.string.select)).performClick()
        tap(HOME_CONTENTS)
        search("Car")
        action(R.string.select_all).performClick()
        assertBar(2)
        action(R.string.move).performClick()
        choose("Receipts")
        confirm(R.string.move)
        app.waitForTextPart("Car policy.pdf (Insurance): A document named")
        app.compose.onNodeWithText("Car policy.pdf (Medical)", substring = true).assertDoesNotExist()
        app.screenshot("selection-same-name")
    }

    @Test
    fun deletionsThatAreNotConfirmedForAMoment_areSettledByTheReload() {
        app.openSampleArchive()
        app.archive.openOnPc("Insurance/Car policy.pdf")
        app.archive.loseConnectionBrieflyOnceDeleting()
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        action(R.string.delete).performClick()
        confirm(R.string.delete)
        app.waitForTextPart("Car policy.pdf (Insurance): It is still there")
        app.compose.onNodeWithText("Document deleted").assertExists()
        app.compose.onNodeWithText("Home contents.pdf", substring = true).assertDoesNotExist()
    }

    @Test
    fun aMoveThatIsNotConfirmedForAMoment_countsAsDone() {
        app.openSampleArchive()
        app.archive.storage.failsAfterMoving = true
        app.archive.loseConnectionBrieflyOnceMoving()
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        action(R.string.move).performClick()
        choose("Medical")
        confirm(R.string.move)
        app.waitForText("2 documents moved to 'Medical'")
        assertNotSelecting()
        assertEquals(LocalDate.of(2026, 3, 1), app.document("Car policy.pdf").documentDate)
    }

    @Test
    fun anArchiveThatGetsLostWhileMoving_stopsAtOnce_andWhatIsLeftIsSelectedOnceItIsBack() {
        app.openSampleArchive()
        app.archive.makeUnlistableOnceMoving(SampleArchiveProvider.ROOT_ID)
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        tap(TAX_RETURN)
        action(R.string.move).performClick()
        choose("Medical")
        confirm(R.string.move)

        app.waitForText("Documents not moved")
        app.screenshot("selection-move-stopped")
        // Only the first one was tried, and nobody knows yet how that went.
        app.compose.onNodeWithText("Car policy.pdf (Insurance): The folders could not be checked", substring = true).assertExists()
        app.compose.onNodeWithText("Documents left unchanged: 2", substring = true).assertExists()
        app.compose.onNodeWithText("Home contents.pdf", substring = true).assertDoesNotExist()
        assertTrue(app.archive.file("Insurance/Home contents.pdf").exists())
        app.compose.onNodeWithText("OK").performClick()
        app.waitForText(app.text(R.string.reconnect_title))
        app.compose.onNodeWithContentDescription(app.text(R.string.end_selection)).assertDoesNotExist()
        app.reloadArchive()
        assertBar(3)
        assertEquals("Medical", app.document("Car policy.pdf").folderName)
        assertEquals(LocalDate.of(2026, 3, 1), app.document("Car policy.pdf").documentDate)
    }

    @Test
    @Config(qualifiers = "+de-rDE-w448dp-h997dp")
    fun severalDocuments_areDeletedAfterOneQuestionThatNamesAll_inGerman() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(VACCINATION)
        search("Car")
        action(R.string.delete).performClick()
        app.compose.onNodeWithText("2 Dokumente löschen?").assertExists()
        listOf("Car policy.pdf", "Vaccination record.pdf").forEach {
            app.compose.onNode(hasText(it) and hasAnyAncestor(isDialog())).assertExists()
        }
        app.screenshot("selection-de-delete")
        app.compose.onNodeWithText("Abbrechen").performClick()
        assertBar(2, notListed = 1)
        assertTrue(app.archive.file("Insurance/Car policy.pdf").exists())

        action(R.string.delete).performClick()
        confirm(R.string.delete)
        app.waitForText("2 Dokumente gelöscht")
        assertNotSelecting()
        assertEquals(setOf("Home contents.pdf"), app.archive.fileNames("Insurance"))
        assertEquals(emptySet<String>(), app.archive.fileNames("Medical"))
        assertEquals(3, app.documentNames().size)
    }

    @Test
    @Config(qualifiers = "+w891dp-h411dp-land")
    fun theQuestionBeforeDeletingAll_fitsInLandscape() {
        app.openSampleArchive()
        app.openDocumentMenu(CAR_POLICY)
        app.compose.onNodeWithText(app.text(R.string.select)).performClick()
        action(R.string.select_all).performClick()
        assertBar(5)
        action(R.string.delete).performClick()
        app.compose.onNode(button(R.string.delete)).assertIsEnabled()
        app.screenshot("selection-delete-landscape")
    }

    @Test
    fun aDocumentThatCannotBeDeleted_isNamedAndStaysSelected() {
        app.openSampleArchive()
        app.archive.openOnPc("Insurance/Car policy.pdf")
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        tap(VACCINATION)
        action(R.string.delete).performClick()
        confirm(R.string.delete)
        app.waitForText("Documents not deleted")
        app.compose.onNodeWithText("2 documents deleted").assertExists()
        app.compose.onNodeWithText("Car policy.pdf (Insurance): It is still there", substring = true).assertExists()
        app.compose.onNodeWithText("OK").performClick()
        assertBar(1)
        app.compose.onNodeWithText(CAR_POLICY).assertIsSelected()
        assertFalse(app.archive.file("Insurance/Home contents.pdf").exists())
    }

    @Test
    fun anArchiveThatGetsLostWhileDeleting_blamesNoOtherDocument() {
        app.openSampleArchive()
        app.archive.storage.beforeDeleting = { app.archive.makeUnlistable() }
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        action(R.string.delete).performClick()
        confirm(R.string.delete)
        app.waitForText("Documents not deleted")
        app.compose.onNodeWithText("Document deleted").assertExists()
        app.compose.onNodeWithText("Documents left unchanged: 1", substring = true).assertExists()
        app.compose.onNodeWithText("Home contents.pdf", substring = true).assertDoesNotExist()
        app.compose.onNodeWithText("OK").performClick()
        app.reloadArchive()
        assertBar(1)
        app.compose.onNodeWithText(HOME_CONTENTS).assertIsSelected()
    }

    @Test
    fun aDocumentThatIsGoneAfterAReload_leavesTheSelection() {
        app.openSampleArchive()
        longPress(CAR_POLICY)
        tap(HOME_CONTENTS)
        app.archive.file("Insurance/Car policy.pdf").delete()
        action(R.string.delete).performClick()
        confirm(R.string.delete)
        app.waitForTextPart("Car policy.pdf (Insurance): The document no longer exists")
        app.compose.onNodeWithText("OK").performClick()
        assertBar(0)
    }

    private fun longPress(document: String) {
        app.compose.onNodeWithText(document).performTouchInput { longClick() }
    }

    private fun tap(document: String) {
        app.compose.onNodeWithText(document).performClick()
    }

    private fun search(query: String) {
        app.compose.onNode(hasSetTextAction()).performTextReplacement(query)
        app.compose.waitForIdle()
    }

    private fun action(@StringRes description: Int) =
        app.compose.onNode(hasContentDescription(app.text(description)) and hasClickAction())

    private fun choose(folder: String) {
        app.compose.onNode(field(app.text(R.string.folder))).performClick()
        app.compose.onNode(entry(folder)).performClick()
    }

    private fun entry(name: String) = hasText(name) and hasAnyAncestor(isPopup())

    private fun button(@StringRes text: Int) =
        hasText(app.text(text)) and hasClickAction() and hasAnyAncestor(isDialog())

    private fun confirm(@StringRes text: Int) = app.compose.onNode(button(text)).performClick()

    private fun assertBar(count: Int, notListed: Int = 0) {
        app.waitForText(app.text(R.string.selected_count, count.toString()))
        val hidden = app.compose.onNodeWithText(app.text(R.string.selected_not_listed, notListed.toString()))
        if (notListed > 0) hidden.assertExists() else hidden.assertDoesNotExist()
    }

    private fun assertNotSelecting() {
        app.waitForText(app.text(R.string.my_documents))
        app.compose.onNodeWithContentDescription(app.text(R.string.end_selection)).assertDoesNotExist()
        app.compose.onNodeWithContentDescription(app.text(R.string.scan)).assertExists()
    }

    private companion object {
        const val CAR_POLICY = "Car policy"
        const val HOME_CONTENTS = "Home contents"
        const val TAX_RETURN = "Tax return 2024"
        const val VACCINATION = "Vaccination record"
    }
}
