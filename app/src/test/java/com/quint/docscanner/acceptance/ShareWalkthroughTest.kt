package com.quint.docscanner.acceptance

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.MainActivity
import com.quint.docscanner.R
import com.quint.docscanner.ShareActivity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The user shares a PDF from another app, such as the one for emails. */
@RunWith(AndroidJUnit4::class)
class ShareWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun theAppIsOfferedForSharingAPdf_andNotForOpeningOne() {
        fun offers(action: String, type: String) = RuntimeEnvironment.getApplication().packageManager
            .queryIntentActivities(Intent(action).setType(type).addCategory(Intent.CATEGORY_DEFAULT), 0)
            .map { it.loadLabel(RuntimeEnvironment.getApplication().packageManager).toString() }
        assertEquals(listOf(app.text(R.string.app_name)), offers(Intent.ACTION_SEND, "application/pdf"))
        assertEquals(emptyList<String>(), offers(Intent.ACTION_SEND, "image/jpeg"))
        assertEquals(listOf(app.text(R.string.app_name)), offers(Intent.ACTION_SEND_MULTIPLE, "application/pdf"))
        // What another app says if the selection holds more than PDFs.
        assertEquals(listOf(app.text(R.string.app_name)), offers(Intent.ACTION_SEND_MULTIPLE, "*/*"))
        assertEquals(emptyList<String>(), offers(Intent.ACTION_SEND_MULTIPLE, "image/jpeg"))
        assertEquals(emptyList<String>(), offers(Intent.ACTION_VIEW, "application/pdf"))
    }

    @Test
    fun aSharedPdf_isFiledLikeAScan() {
        app.openSampleArchive()
        val original = share("Invoice")
        assertName("Invoice")
        app.compose.onNodeWithText("From the file 'Invoice.pdf'").assertIsDisplayed()
        app.screenshot("share-dialog")
        // The other app may take the access back from here on.
        app.files.lose(original)
        save("Invoice.pdf")
        app.screenshot("share-saved")
        assertArrayEquals(samplePdf("Invoice"), app.archive.file("Insurance/Invoice.pdf").readBytes())
        waitUntil { app.importCopies().isEmpty() }
    }

    @Test
    fun aPdfSharedDuringAnImport_waitsUntilThatOneIsSavedOrDiscarded() {
        app.openSampleArchive()
        app.importPdf(app.files.put("Letter.pdf", samplePdf("Letter")))
        enterName("My letter")
        val second = share("Second")
        val third = share("Third")
        waitUntil { app.importCopies().size == 3 }
        listOf(second, third).forEach(app.files::lose)
        assertName("My letter")

        app.compose.onNodeWithText("Save").performClick()
        waitForName("Second")
        assertArrayEquals(samplePdf("Letter"), app.archive.file("Insurance/My letter.pdf").readBytes())
        app.compose.onNodeWithText("Skip").performClick()
        waitForName("Third")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("PDFs saved: 2, skipped: 1")
        assertArrayEquals(samplePdf("Third"), app.archive.file("Insurance/Third.pdf").readBytes())
        assertFalse(app.archive.file("Insurance/Second.pdf").exists())
        waitUntil { app.importCopies().isEmpty() }
    }

    @Test
    fun aPdfSharedDuringAScan_waitsUntilThatOneIsSavedOrDiscarded() {
        app.openSampleArchive()
        app.finishScan()
        enterName("My scan")
        share("Letter")
        waitUntil { app.importCopies().size == 1 }
        app.compose.onNodeWithText(app.text(R.string.name_scan_title)).assertIsDisplayed()
        app.compose.onNodeWithText("Save").performClick()
        waitForName("Letter")
        assertTrue(app.archive.file("Insurance/My scan.pdf").exists())
    }

    @Test
    fun aPdfSharedWhileTheScannerIsOpen_waitsForTheScanAndComesAfterIt() {
        app.openSampleArchive()
        app.openScanner()
        share("Letter")
        waitUntil { app.importCopies().size == 1 }
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        // As by turning the phone in the scanner.
        app.compose.activityRule.scenario.recreate()
        app.compose.waitForIdle()
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()

        app.finishScan()
        app.compose.onNodeWithText("Cancel").performClick()
        waitForName("Letter")
        save("Letter.pdf")
        assertEquals(1, app.archive.fileNames("Insurance").count { it == "Letter.pdf" })
    }

    @Test
    fun ifTheScannerIsLeftWithoutAScan_theSharedPdfAppears() {
        app.openSampleArchive()
        app.openScanner()
        share("Letter")
        waitUntil { app.importCopies().size == 1 }
        app.cancelScan()
        waitForName("Letter")
        app.compose.onNodeWithText("Scan cancelled").assertDoesNotExist()
    }

    /** After Android has ended the app behind the scanner, the app does not know that a scan is coming. */
    @Test
    fun aScanThatReturnsInFrontOfAnImport_comesFirst_andTheImportFollows() {
        app.openSampleArchive()
        share("First")
        waitForName("First")
        share("Second")
        waitUntil { app.importCopies().size == 2 }
        app.finishScan()
        app.compose.onNodeWithText("Cancel").performClick()
        waitForName("First")
        app.compose.onNodeWithText("Save").performClick()
        waitForName("Second")
        assertArrayEquals(samplePdf("First"), app.archive.file("Insurance/First.pdf").readBytes())
    }

    /** Fetching it can take long, for example from a cloud. */
    @Test
    fun whileASharedPdfArrives_theUserGoesOnInTheOpenDialog() {
        app.openSampleArchive()
        app.finishScan()
        enterName("My scan")
        val gate = CountDownLatch(1)
        app.files.onRead = { gate.await(20, TimeUnit.SECONDS) }
        share("Letter")
        waitUntil { app.importCopies().size == 1 }
        save("My scan.pdf")
        gate.countDown()
        waitForName("Letter")
    }

    @Test
    fun aPdfSharedWhileAnotherDialogIsOpen_appearsOnceThatIsClosed() {
        app.openSampleArchive()
        fun open(menuItem: Int): () -> Unit = {
            app.openDocumentMenu("Car policy")
            app.compose.onNodeWithText(app.text(menuItem)).performClick()
        }
        val folders = { app.compose.onNode(hasText("Folders") and hasClickAction()).performClick() }
        val settings = { app.compose.onNodeWithContentDescription("Settings").performClick() }
        assertWaitsBehind(R.string.rename, open(R.string.rename))
        assertWaitsBehind(R.string.cancel, open(R.string.move))
        assertWaitsBehind(R.string.cancel, open(R.string.edit_details))
        assertWaitsBehind(R.string.delete_title, open(R.string.delete))
        assertWaitsBehind(R.string.sort_order, { app.openFilterSheet() }, close = { app.closeFilterSheet() })
        assertWaitsBehind(R.string.folder_name, { app.openNewFolder() })
        assertWaitsBehind(R.string.folder_color, {
            app.compose.onNodeWithContentDescription(app.text(R.string.folder_options, "Insurance")).performClick()
            app.compose.onNodeWithText(app.text(R.string.change_color)).performClick()
        })
        settings()
        assertWaitsBehind(R.string.cancel, { app.openSetting(R.string.appearance) }, close = Espresso::pressBack)
    }

    /** Shares a PDF while the dialog that [open] opens is there. It says [text]. */
    private fun assertWaitsBehind(text: Int, open: () -> Unit, close: () -> Unit = ::tapCancel) {
        val name = "Letter ${++count}"
        open()
        app.waitForText(app.text(text))
        share(name)
        waitUntil { app.importCopies().size == 1 }
        app.compose.waitForIdle()
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        // A filter stays open when the phone is turned, for example.
        app.compose.onAllNodes(hasText(app.text(text))).onFirst().assertExists()
        close()
        waitForName(name)
        tapCancel()
        waitUntil { app.importCopies().isEmpty() }
    }

    private var count = 0

    private fun tapCancel() = app.compose.onNodeWithText("Cancel").performClick().let { }

    @Test
    fun turningThePhone_leavesTheOrderAsItIs() {
        app.openSampleArchive()
        app.openFilterSheet()
        share("Letter")
        waitUntil { app.importCopies().size == 1 }
        repeat(2) {
            app.compose.activityRule.scenario.recreate()
            app.compose.waitForIdle()
            app.waitForText("Sort order")
            app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        }
        app.closeFilterSheet()
        waitForName("Letter")

        app.compose.activityRule.scenario.recreate()
        waitForName("Letter")
        save("Letter.pdf")
        app.compose.activityRule.scenario.recreate()
        app.waitForText("Car policy")
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        assertEquals(emptyList<File>(), app.importCopies())
    }

    @Test
    fun anOpenDocument_isThereAgainAfterwards() {
        app.pdfs.put("Invoice", "Musterfunk GmbH")
        app.openSampleArchive()
        app.compose.onNodeWithText("Car policy").performClick()
        app.compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        share("Letter")
        waitForName("Letter")
        app.screenshot("share-over-document")
        save("Letter.pdf")
        app.compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        app.compose.onNodeWithContentDescription("Settings").assertDoesNotExist()
    }

    @Test
    fun withoutAnArchive_theSetupPageSaysThatThePdfComesAfterwards_andItDoes() = setUpWithSharedPdf("share-setup")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun withoutAnArchive_thePdfComesAfterwards_inGermanAndDark() = setUpWithSharedPdf("share-de-dark-setup")

    private fun setUpWithSharedPdf(screenshot: String) {
        share("Letter")
        app.waitForText(app.text(R.string.unsaved_import_before_setup))
        app.screenshot(screenshot)
        app.compose.onNodeWithText(app.text(R.string.name_import_title)).assertDoesNotExist()
        app.pickSampleArchive(R.string.setup_choose)
        waitForName("Letter")
        save("Letter.pdf")
        assertArrayEquals(samplePdf("Letter"), app.archive.file("Insurance/Letter.pdf").readBytes())
    }

    @Test
    fun withoutAFolder_theDialogOpensAnyway() {
        app.archive.file("").listFiles().orEmpty().forEach { it.deleteRecursively() }
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText(app.text(R.string.create_first_folder))
        share("Letter")
        waitForName("Letter")
    }

    /** It could be read before, so what was loaded is still known. */
    @Test
    fun whileTheArchiveHasToBeReconnected_theSharedPdfWaits() = reconnectWithSharedPdf("share-reconnect")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun whileTheArchiveHasToBeReconnected_inGermanAndDark() = reconnectWithSharedPdf("share-de-dark-reconnect")

    private fun reconnectWithSharedPdf(screenshot: String) {
        app.openSampleArchive()
        app.archive.makeUnlistable("Medical")
        app.chooseSameLocation()
        app.waitForText(app.text(R.string.reconnect_title))
        share("Letter")
        app.waitForText(app.text(R.string.unsaved_import_waiting))
        app.screenshot(screenshot)
        app.compose.onNodeWithText(app.text(R.string.name_import_title)).assertDoesNotExist()

        app.archive.makeReadable()
        app.pickSampleArchive(R.string.reconnect_choose)
        waitForName("Letter")
        save("Letter.pdf")
        app.compose.onNodeWithText(app.text(R.string.unsaved_import_waiting)).assertDoesNotExist()
    }

    @Test
    fun whileTheArchiveIsLoading_theSharedPdfWaits() {
        app.archive.makeSlow()
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForSlowListing()
        share("First")
        app.waitForText(app.text(R.string.unsaved_import_waiting))
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        app.finishSlowListing()
        waitForName("First")
        tapCancel()

        app.archive.makeSlow()
        app.chooseSameLocation()
        app.waitForSlowListing()
        share("Second")
        app.waitForText(app.text(R.string.unsaved_import_waiting))
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        app.finishSlowListing()
        waitForName("Second")
        app.compose.onNodeWithText(app.text(R.string.unsaved_import_waiting)).assertDoesNotExist()
    }

    /** The first share opens the app, whose archive is loaded only after that. */
    @Test
    fun aRefusedPdf_isNamedOnceTheArchiveIsLoaded() {
        app.archive.makeSlow()
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForSlowListing()
        app.share(app.files.put("Empty.pdf", ByteArray(0)))
        app.compose.waitForIdle()
        app.finishSlowListing()
        app.waitForText(app.text(R.string.import_empty, "Empty.pdf"))
        assertEquals(emptyList<File>(), app.importCopies())
    }

    @Test
    fun aRefusedPdf_isNamedOnceNothingIsInFront_oneAfterTheOther() {
        app.openSampleArchive()
        app.finishScan()
        enterName("My scan")
        app.share(app.files.put("Empty.pdf", ByteArray(0)))
        app.share(app.files.put("Page.pdf", "<html></html>".toByteArray()))
        app.compose.waitForIdle()
        assertDialogShows("My scan")
        app.compose.onNodeWithText(app.text(R.string.import_empty, "Empty.pdf")).assertDoesNotExist()
        tapCancel()
        app.waitForText(app.text(R.string.import_empty, "Empty.pdf"))
        app.waitForText(app.text(R.string.import_not_a_pdf, "Page.pdf"))
    }

    private fun assertDialogShows(name: String) =
        app.compose.onNode(field(app.text(R.string.pdf_name))).assertTextContains(name)

    @Test
    fun aRefusedPdf_isNamedOnTheSetupPageToo() {
        app.share(app.files.put("Empty.pdf", ByteArray(0)))
        app.waitForText(app.text(R.string.import_empty, "Empty.pdf"))
    }

    @Test
    fun aShareWithoutAFile_isRefused() {
        app.openSampleArchive()
        app.share(null)
        app.waitForText(app.text(R.string.import_not_fetched, "PDF"))
    }

    /** This app may read those, but the one that shares them may not. */
    @Test
    fun anAddressOfThisAppsOwnFiles_isRefused() {
        app.openSampleArchive()
        val own = File(RuntimeEnvironment.getApplication().filesDir, "Own.pdf").apply { writeBytes(samplePdf("Own")) }
        app.share(Uri.fromFile(own))
        app.waitForText(app.text(R.string.import_not_fetched, "Own.pdf"))
        assertEquals(emptyList<File>(), app.importCopies())
    }

    @Test
    fun aSharedPdf_doesNotHideThatAnotherImportWasLost() {
        app.openSampleArchive()
        share("First")
        waitForName("First")
        app.returnAfterAndroidEndedTheApp { app.importCopies().forEach(File::delete) }
        app.waitForText(app.text(R.string.unsaved_import_gone))
        share("Second")
        waitForName("Second")
        tapCancel()
        app.compose.onNodeWithText(app.text(R.string.unsaved_import_gone)).assertIsDisplayed()
    }

    /** Android starts the app anew for the share, after it was closed. */
    @Test
    fun ifTheAppIsNotRunning_theSharedPdfAppearsOnceItIsOpen() {
        app.openSampleArchive()
        app.compose.activityRule.scenario.close()
        app.shareSeveral(listOf(app.files.put("Letter.pdf", samplePdf("Letter")), app.files.put("Empty.pdf", ByteArray(0))))
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForName("Letter")
            assertEquals(1, app.importCopies().size)
            app.waitForText(refusalOf("Empty.pdf"))
        }
    }

    /** Its message must not be lost while the archive is loaded for the first time. */
    @Test
    fun ifTheAppIsNotRunning_aRefusedPdfIsNamed() {
        app.openSampleArchive()
        app.compose.activityRule.scenario.close()
        app.share(app.files.put("Empty.pdf", ByteArray(0)))
        ActivityScenario.launch(MainActivity::class.java).use { app.waitForText(refusalOf("Empty.pdf")) }
    }

    private fun refusalOf(name: String) =
        RuntimeEnvironment.getApplication().getString(R.string.import_empty, name)

    @Test
    fun whatWasPendingWhenAndroidEndedTheApp_comesBeforeTheSharedPdf() {
        app.openSampleArchive()
        share("First")
        waitForName("First")
        enterName("Changed")
        app.returnAfterAndroidEndedTheApp()
        share("Second")
        waitForName("Changed")
        waitUntil { app.importCopies().size == 2 }
        app.compose.onNodeWithText("Save").performClick()
        waitForName("Second")
        assertArrayEquals(samplePdf("First"), app.archive.file("Insurance/Changed.pdf").readBytes())
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("2 PDFs saved")
        assertTrue(app.archive.file("Insurance/Second.pdf").exists())
        waitUntil { app.importCopies().isEmpty() }
    }

    /** The next start deletes the copies that wait too, not only the open one. */
    @Test
    fun swipingTheAppAway_leavesNoCopyAfterTheNextStart() {
        app.openSampleArchive()
        share("First")
        waitForName("First")
        share("Second")
        waitUntil { app.importCopies().size == 2 }
        app.compose.activityRule.scenario.close()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil { app.importCopies().isEmpty() }
            app.waitForText("Car policy")
            app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
        }
    }

    /** The access to the PDF ends with the screen that Android has opened for it. */
    @Test
    fun theScreenThatTakesTheShare_staysUntilThePdfIsCopied() {
        app.openSampleArchive()
        val gate = CountDownLatch(1)
        app.files.onRead = { gate.await(20, TimeUnit.SECONDS) }
        val screen = app.share(app.files.put("Letter.pdf", samplePdf("Letter"))).get()
        waitUntil { app.importCopies().size == 1 }
        assertFalse(screen.isFinishing)
        gate.countDown()
        waitForName("Letter")
        waitUntil { screen.isFinishing }
    }

    @Test
    fun theScreenThatTakesTheShare_doesNotTakeItAgainWhenItIsRecreated() {
        app.openSampleArchive()
        val first = share("Letter")
        waitForName("Letter")
        val again = Robolectric.buildActivity(ShareActivity::class.java, shareIntent(first)).create(Bundle())
        assertTrue(again.get().isFinishing)
        tapCancel()
        waitUntil { app.importCopies().isEmpty() }
        app.compose.onNodeWithText("Name imported PDF").assertDoesNotExist()
    }

    /** With whatever is in front of it, such as the scanner. */
    @Test
    fun theMainScreenThatIsOpen_comesToTheFront() {
        val task = mock(ActivityManager.AppTask::class.java)
        val info = ActivityManager.RecentTaskInfo().apply {
            baseIntent = Intent(app.compose.activity, MainActivity::class.java)
        }
        `when`(task.taskInfo).thenReturn(info)
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(task))
        shadowOf(application).clearNextStartedActivities()
        share("Letter")
        verify(task).moveToFront()
        assertNull(shadowOf(application).nextStartedActivity)
    }

    @Test
    fun withoutAnOpenMainScreen_oneIsStartedAsTheLauncherDoes() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.getSystemService(ActivityManager::class.java)).setAppTasks(emptyList())
        shadowOf(application).clearNextStartedActivities()
        share("Letter")
        val started = shadowOf(application).nextStartedActivity
        assertEquals(ComponentName(application, MainActivity::class.java), started.component)
        assertEquals(Intent.ACTION_MAIN, started.action)
        assertEquals(setOf(Intent.CATEGORY_LAUNCHER), started.categories)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    private fun shareIntent(uri: Uri) = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)

    /** Another app offers the file called [name] and shares it. */
    private fun share(name: String): Uri {
        val original = app.files.put("$name.pdf", samplePdf(name))
        app.share(original)
        return original
    }

    private fun enterName(name: String) =
        app.compose.onNode(field(app.text(R.string.pdf_name))).performTextReplacement(name)

    /** Until the dialog for the next one is open. Also in a screen that the rule has not started. */
    private fun waitForName(name: String) {
        val nameField = field(RuntimeEnvironment.getApplication().getString(R.string.pdf_name))
        waitUntil { app.compose.onAllNodes(nameField and hasText(name)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertName(name: String) {
        app.waitForText(app.text(R.string.name_import_title))
        app.compose.onNode(field(app.text(R.string.pdf_name))).assertTextContains(name)
    }

    private fun save(expectedName: String) {
        app.compose.onNodeWithText(app.text(R.string.save)).assertIsEnabled().performClick()
        app.waitForText(app.text(R.string.document_saved, expectedName))
    }

    private fun waitUntil(condition: () -> Boolean) = app.compose.waitUntil(10_000) {
        // The main thread runs only when asked to.
        app.compose.waitForIdle()
        condition()
    }
}
