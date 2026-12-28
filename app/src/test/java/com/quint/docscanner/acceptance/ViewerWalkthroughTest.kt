package com.quint.docscanner.acceptance

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ViewerWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aTapOnADocument_showsItInTheApp_andGoingBackLetsGoOfIt() {
        app.openSampleArchive()
        open("Car policy")

        app.waitForText(shown("Car policypdf"))
        // The picker for the archive is the last thing the app was left for.
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, shadowOf(app.compose.activity).nextStartedActivity.action)
        assertEquals(1, app.viewer.open)
        assertNoCopyIsLeft()
        app.screenshot("viewer")

        Espresso.pressBack()
        app.waitForText("Home contents")
        assertClosed()
    }

    @Test
    fun whileThePdfIsLoading_theViewerSaysSo_andGoingBackStopsIt() {
        app.openSampleArchive()
        val arrives = CountDownLatch(1)
        val isAsked = CountDownLatch(1)
        app.archive.storage.onRead = {
            isAsked.countDown()
            arrives.await(10, TimeUnit.SECONDS)
        }
        open("Car policy")
        app.waitForText(app.text(R.string.pdf_loading))
        app.compose.onNodeWithText("Car policy").assertIsDisplayed()
        app.screenshot("viewer-loading")
        assertTrue(isAsked.await(5, TimeUnit.SECONDS))

        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        app.waitForText("Home contents")
        // Another one does not wait for the first, nor is it mixed up with it.
        app.archive.storage.onRead = {}
        open("Home contents")
        app.waitForText(shown("Home contentspdf"))
        arrives.countDown()
        app.compose.waitForIdle()

        app.compose.onNodeWithText(shown("Home contentspdf")).assertIsDisplayed()
        assertEquals(1, app.viewer.open)
        assertNoCopyIsLeft()
    }

    @Test
    fun ifTheArchiveCannotBeReached_theUserCanTryAgain() {
        app.openSampleArchive()
        app.archive.storage.isUnreachable = true
        app.archive.storage.fails = { true }
        open("Car policy")
        app.waitForText(app.text(R.string.pdf_not_loaded))
        app.screenshot("viewer-not-loaded")

        app.archive.storage.isUnreachable = false
        app.archive.storage.fails = { false }
        app.compose.onNodeWithText(app.text(R.string.retry)).performClick()
        app.waitForText(shown("Car policypdf"))
        assertNoCopyIsLeft()
    }

    @Test
    fun aPdfThatArrivesOnlyInPart_isNotTakenForADamagedOne() {
        app.openSampleArchive()
        app.archive.storage.isStillArriving = true
        open("Car policy")

        app.waitForText(app.text(R.string.pdf_not_loaded))
        assertEquals(0, app.viewer.openings)
    }

    @Test
    fun aPdfThatCannotBeShown_canBeOpenedInAnotherApp() {
        app.archive.file("Insurance/Car policy.pdf").writeBytes(ByteArray(0))
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(app.text(R.string.pdf_unreadable))
        app.screenshot("viewer-unreadable")

        app.compose.onNodeWithText(app.text(R.string.open_elsewhere)).performClick()
        assertOpenedElsewhere("Car policy")
    }

    @Test
    fun aDocumentFoundByItsText_opensOnThePageOfTheMatch() {
        app.pdfs.put("Scan", "Musterfunk GmbH", "Zählernummer 12 345 6")
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Letter")
        app.letReadingStart()
        app.compose.onNode(hasSetTextAction()).performTextReplacement("zahlernummer")
        app.waitForText("Found in the text (1)")
        open("Letter")
        app.waitForText(shown("Scan", firstPage = 2))

        // The search is as it was.
        Espresso.pressBack()
        app.waitForText("Found in the text (1)")
        app.compose.onNode(hasSetTextAction() and hasText("zahlernummer")).assertIsDisplayed()
    }

    @Test
    fun theDocumentStaysOpen_whenTheScreenOrTheAppIsStartedAnew() {
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(shown("Car policypdf"))

        // As when the phone is turned.
        app.compose.activityRule.scenario.recreate()
        app.waitForText(shown("Car policypdf"))
        assertEquals("It is not loaded again", 1, app.viewer.openings)

        // As when Android has ended the app while the user was in another one.
        app.returnAfterAndroidEndedTheApp()
        app.waitForText(shown("Car policypdf"))
        assertEquals(1, app.viewer.open)
        // Its details have come from the archive again.
        app.compose.waitUntil(10_000) { "Car policy.pdf" in app.documentNames() }
        chooseInViewer("Car policy", R.string.edit_details)
        app.compose.onNodeWithText("1 Mar 2026").assertExists()
    }

    @Test
    fun aRenamedDocument_staysOpenUnderItsNewName() {
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(shown("Car policypdf"))
        renameInViewer("Car policy", "Car insurance")

        app.waitForText("Car insurance")
        app.compose.onNodeWithText(shown("Car policypdf")).assertIsDisplayed()
        assertEquals(1, app.viewer.openings)
        app.screenshot("viewer-renamed")

        // Everything else goes on with the renamed file.
        renameInViewer("Car insurance", "Car")
        app.waitForText("Car")
        assertTrue("Car.pdf" in app.archive.fileNames("Insurance"))
        app.compose.onNodeWithContentDescription(app.text(R.string.share)).performClick()
        assertShared("Car")
    }

    @Test
    fun aRenamedDocument_hasItsNewName_evenIfTheArchiveCannotBeReadAfterwards() {
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(shown("Car policypdf"))
        app.archive.makeUnlistableOnceRenaming(SampleArchiveProvider.ROOT_ID)
        renameInViewer("Car policy", "Car insurance")

        app.waitForText("Car insurance")
        app.compose.onNodeWithText(shown("Car policypdf")).assertIsDisplayed()
    }

    @Test
    fun aDeletedDocument_leadsBackToTheList() {
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(shown("Car policypdf"))
        chooseInViewer("Car policy", R.string.delete)
        app.screenshot("viewer-delete")
        app.compose.onNode(hasText(app.text(R.string.delete)) and hasClickAction() and hasAnyAncestor(isDialog()))
            .performClick()

        app.waitForText("Home contents")
        app.compose.onNodeWithText("Car policy").assertDoesNotExist()
        assertFalse(app.archive.file("Insurance/Car policy.pdf").exists())
        assertClosed()
    }

    @Test
    @Config(qualifiers = "h400dp")
    fun goingBack_leadsToTheSamePlaceInTheList() {
        app.openSampleArchive()
        val list = app.compose.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Vaccination record"))
        val before = app.compose.onNodeWithText("Vaccination record").fetchSemanticsNode().positionInRoot
        open("Vaccination record")
        app.waitForText(shown("Vaccination recordpdf"))
        Espresso.pressBack()
        app.waitForText("Vaccination record")

        assertEquals(before, app.compose.onNodeWithText("Vaccination record").fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun theMenuInTheList_sharesADocumentAndOpensItInAnotherApp() {
        app.openSampleArchive()
        app.openDocumentMenu("Car policy")
        app.compose.onNodeWithText("Open").assertDoesNotExist()
        app.screenshot("viewer-list-menu")
        app.compose.onNodeWithText(app.text(R.string.share)).performClick()
        assertShared("Car policy")

        app.openDocumentMenu("Car policy")
        app.compose.onNodeWithText(app.text(R.string.open_elsewhere)).performClick()
        assertOpenedElsewhere("Car policy")
        assertEquals(0, app.viewer.openings)
    }

    @Test
    fun theMenuInTheViewer_changesDeletesAndHandsOverTheDocument_inGermanAndDark() {
        app.openSampleArchive()
        open("Assessment with a deliberately long name to check wrapping")
        app.waitForText(shown("Assessment with a deliberately long name to check wrappingpdf"))
        app.switchLanguage("de")
        app.deliverAppearanceChange(phoneIsDark = true)
        app.compose.onNodeWithContentDescription("Weitere Optionen", substring = true).performClick()
        listOf("Umbenennen", "Details bearbeiten", "In anderer App öffnen", "Löschen").forEach {
            app.compose.onNodeWithText(it).assertIsDisplayed()
        }
        app.screenshot("viewer-de-dark-menu")
    }

    @Test
    fun theSearch_isStillThere_ifAndroidEndsTheAppWhileADocumentIsOpen() {
        app.openSampleArchive()
        app.compose.onNode(hasSetTextAction()).performTextReplacement("policy")
        open("Car policy")
        app.waitForText(shown("Car policypdf"))
        app.returnAfterAndroidEndedTheApp()
        Espresso.pressBack()

        app.waitForText("Car policy")
        app.compose.onNode(hasSetTextAction() and hasText("policy")).assertIsDisplayed()
        app.compose.onNodeWithText("Home contents").assertDoesNotExist()
    }

    @Test
    fun aLoadThatFailsAfterItWasStopped_leavesTheNextDocumentAlone() {
        app.openSampleArchive()
        val connectionIsLost = CountDownLatch(1)
        val hasFailed = CountDownLatch(1)
        app.archive.storage.onRead = {
            connectionIsLost.await(10, TimeUnit.SECONDS)
            app.archive.storage.unreadable += it
            hasFailed.countDown()
        }
        open("Car policy")
        app.waitForText(app.text(R.string.pdf_loading))
        Espresso.pressBack()
        app.waitForText("Home contents")
        app.archive.storage.onRead = {}
        open("Home contents")
        app.waitForText(shown("Home contentspdf"))
        connectionIsLost.countDown()
        assertTrue(hasFailed.await(5, TimeUnit.SECONDS))
        letFailuresArrive()

        app.compose.onNodeWithText(shown("Home contentspdf")).assertIsDisplayed()
    }

    @Test
    fun aDocumentRenamedJustBeforeTheConnectionIsLost_canStillBeSharedAndChanged() {
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(shown("Car policypdf"))
        app.archive.makeUnlistableOnceRenaming(SampleArchiveProvider.ROOT_ID)
        renameInViewer("Car policy", "Car insurance")
        app.waitForText("Car insurance")
        app.archive.makeReadable()

        app.compose.onNodeWithContentDescription(app.text(R.string.share)).performClick()
        assertShared("Car insurance", app.archive.documentUri("Insurance/Car insurance.pdf"))
        renameInViewer("Car insurance", "Car")
        app.waitForText("Car")
        assertTrue("Car.pdf" in app.archive.fileNames("Insurance"))
    }

    @Test
    fun changedDetails_areShown_evenIfTheArchiveCannotBeReadAfterwards() {
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(shown("Car policypdf"))
        app.archive.makeUnlistable()
        chooseInViewer("Car policy", R.string.edit_details)
        app.compose.onNodeWithText(app.text(R.string.sender)).performTextReplacement("Musterfunk")
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodesWithText(app.text(R.string.save)).fetchSemanticsNodes().isEmpty()
        }

        chooseInViewer("Car policy", R.string.edit_details)
        app.compose.onNodeWithText("Musterfunk").assertExists()
    }

    @Test
    fun aDocumentDeletedOnAPc_isReportedAsGone() {
        app.openSampleArchive()
        assertTrue(app.archive.file("Insurance/Car policy.pdf").delete())
        open("Car policy")
        app.waitForText(app.text(R.string.pdf_gone))
        app.screenshot("viewer-gone")

        app.compose.onNodeWithText(app.text(R.string.back_to_documents)).performClick()
        app.waitForText("Home contents")
        app.compose.onNodeWithText("Car policy").assertDoesNotExist()
    }

    @Test
    fun theMatch_isFoundInTheNextDocument_ifTheRestoredOneCouldNotBeLoaded() {
        app.pdfs.put("Scan", "Musterfunk GmbH", "Zählernummer 12 345 6")
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Letter")
        app.letReadingStart()
        open("Home contents")
        app.waitForText(shown("Home contentspdf"))
        app.archive.storage.isStillArriving = true
        app.returnAfterAndroidEndedTheApp()
        app.waitForText(app.text(R.string.pdf_not_loaded))
        Espresso.pressBack()
        app.archive.storage.isStillArriving = false
        app.waitForText("Car policy")
        app.compose.onNode(hasSetTextAction()).performTextReplacement("zahlernummer")
        app.waitForText("Found in the text (1)")
        open("Letter")

        app.waitForText(shown("Scan", firstPage = 2))
    }

    @Test
    fun tryingAgain_alsoLoadsTheArchive_ifItCouldNotBeReached() {
        app.openSampleArchive()
        open("Car policy")
        app.waitForText(shown("Car policypdf"))
        app.archive.storage.isUnreachable = true
        app.returnAfterAndroidEndedTheApp()
        app.waitForText(app.text(R.string.pdf_not_loaded))
        // Loading the archive fails too, more than once.
        letFailuresArrive()
        app.archive.storage.isUnreachable = false
        app.compose.onNodeWithText(app.text(R.string.retry)).performClick()
        app.waitForText(shown("Car policypdf"))

        app.compose.waitUntil(10_000) { "Car policy.pdf" in app.documentNames() }
        renameInViewer("Car policy", "Car")
        app.waitForText("Car")
    }

    @Test
    fun aPdfThatIsReplacedWhileItIsCopied_isNotShown() {
        app.openSampleArchive()
        app.archive.storage.onRead = { app.archive.file(it).setLastModified(1_000_000L) }
        open("Car policy")

        app.waitForText(app.text(R.string.pdf_not_loaded))
        assertEquals(0, app.viewer.openings)
    }

    /** From the storage provider to the screen, where they need not show. */
    private fun letFailuresArrive() = repeat(20) {
        Thread.sleep(20)
        app.compose.waitForIdle()
    }

    /** Taps the card of the document in the list. */
    private fun open(document: String) = app.compose.onNodeWithText(document).performClick()

    private fun chooseInViewer(document: String, item: Int) {
        app.openDocumentMenu(document)
        app.compose.onNodeWithText(app.text(item)).performClick()
    }

    private fun renameInViewer(from: String, to: String) {
        app.renameDocument(from, to)
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodesWithText("PDF name").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun assertOpenedElsewhere(document: String) {
        val intent = shadowOf(app.compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(app.document("$document.pdf").uri, intent.data)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    private fun assertShared(document: String, uri: Uri = app.document("$document.pdf").uri) {
        val chooser = shadowOf(app.compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val intent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/pdf", intent.type)
        assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    private fun assertNoCopyIsLeft() {
        val files = RuntimeEnvironment.getApplication().run { cacheDir.walk() + filesDir.walk() }
        assertEquals(emptyList<File>(), files.filter { it.extension == "pdf" }.toList())
    }

    private fun assertClosed() {
        app.compose.waitForIdle()
        assertEquals(0, app.viewer.open)
        assertNoCopyIsLeft()
    }
}
