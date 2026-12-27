package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderUnconfirmedException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class NewFolderWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aNewFolder_getsTheChosenColourAndScans() = createTravel("new-folder")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun aNewFolder_inGermanAndDark() = createTravel("de-dark-new-folder")

    private fun createTravel(screenshots: String) {
        app.openSampleArchive()
        app.compose.onNode(hasText(app.text(R.string.folders)) and hasClickAction()).performClick()
        app.compose.onNodeWithText(app.text(R.string.folder_name)).assertDoesNotExist()
        app.screenshot("$screenshots-page")

        app.openNewFolder()
        app.compose.onNodeWithContentDescription(app.text(R.string.color_blue)).assertIsSelected()
        app.compose.onNodeWithText(app.text(R.string.create)).assertIsNotEnabled()
        app.compose.onNodeWithText(app.text(R.string.folder_name)).performTextInput("Travel")
        app.compose.onNodeWithContentDescription(app.text(R.string.color_pink)).performClick()
        app.screenshot("$screenshots-dialog")
        app.compose.onNodeWithText(app.text(R.string.create)).performClick()

        app.waitForText(app.text(R.string.folder_ready, "Travel"))
        app.compose.onNodeWithText(app.text(R.string.folder_name)).assertDoesNotExist()
        app.screenshot("$screenshots-created")
        assertEquals(FolderColor.PINK, app.folderColor("Travel"))
        assertTrue(app.archive.file("Travel").isDirectory)

        app.compose.onNodeWithText("Travel").performClick()
        app.finishScan()
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement("Ticket")
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        app.waitForText(app.text(R.string.document_saved, "Ticket.pdf"))
        assertEquals(setOf("Ticket.pdf"), app.archive.fileNames("Travel"))
    }

    @Test
    fun aFolderThatExists_keepsItsColourAndTheDialogSaysSo() {
        app.openSampleArchive()
        // It does not matter how it is written: on a phone or a network drive it is the same folder.
        app.createFolder("medical", R.string.color_pink)

        app.waitForText("There is already a folder 'Medical'")
        app.screenshot("new-folder-exists")
        app.compose.onNodeWithText("Folder name").assertTextContains("medical")
        app.compose.onNodeWithContentDescription("Pink").assertIsSelected()
        assertEquals(FolderColor.GREEN, app.folderColor("Medical"))
        assertFalse(app.archive.file("medical").exists())

        app.compose.onNodeWithText("Folder name").performTextReplacement("Travel")
        app.compose.onNodeWithText("Create").performClick()
        app.waitForText("Folder 'Travel' ready")
        assertEquals(FolderColor.PINK, app.folderColor("Travel"))
        assertEquals(FolderColor.GREEN, app.folderColor("Medical"))
    }

    @Test
    fun aFolderCreatedOnThePcMeanwhile_isReportedAndAppears() {
        app.openSampleArchive()
        app.archive.file("Travel").mkdir()
        app.createFolder("Travel", R.string.color_pink)

        app.waitForText("There is already a folder 'Travel'")
        app.waitForText("Travel")
        app.compose.onNodeWithText("Cancel").performClick()
        app.compose.onNode(hasText("Travel") and hasClickAction()).assertIsDisplayed()
        assertEquals(FolderColor.BLUE, app.folderColor("Travel"))
    }

    @Test
    fun anErrorAndWhatWasEntered_surviveTurningThePhone() {
        app.openSampleArchive()
        app.createFolder("Car/House", R.string.color_pink)
        app.waitForText("Folder name cannot contain / or \\")

        app.compose.activityRule.scenario.recreate()

        app.compose.onNodeWithText("Folder name cannot contain / or \\").assertIsDisplayed()
        app.compose.onNodeWithText("Folder name").assertTextContains("Car/House")
        app.compose.onNodeWithContentDescription("Pink").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "+de-rDE-w640dp-h320dp-land")
    fun inASmallWindow_theErrorAndTheButtonsStayInView() {
        // No document fits below the filters here.
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Insurance")
        app.createFolder("Auto/Haus", R.string.color_teal)
        app.waitForText(app.text(R.string.cause_folder_name_slash))
        app.screenshot("de-small-new-folder-error")
        app.compose.onNodeWithText(app.text(R.string.cause_folder_name_slash)).assertIsDisplayed()
        app.compose.onNodeWithText("Erstellen").assertIsDisplayed()
    }

    @Test
    fun whileTheArchiveIsSlow_theDialogWaits() {
        app.openSampleArchive()
        app.archive.makeSlow()
        app.createFolder("Travel")
        app.waitForSlowListing()
        app.screenshot("new-folder-creating")
        app.compose.onNodeWithText("Create").assertIsNotEnabled()
        app.compose.onNodeWithText("Cancel").assertIsNotEnabled()

        app.finishSlowListing()
        app.compose.onNodeWithText("Folder name").assertDoesNotExist()
        assertTrue(app.archive.file("Travel").isDirectory)
    }

    /** The app looks for the folder and finds it. */
    @Test
    fun aLostAnswer_isNoError() {
        app.openSampleArchive()
        app.archive.loseNextFolderAnswer(isGone = false)
        app.createFolder("Travel: 2026", R.string.color_pink)

        app.waitForText("Folder 'Travel_ 2026' ready")
        assertEquals(FolderColor.PINK, app.folderColor("Travel_ 2026"))
    }

    @Test
    fun aLostConnection_canBeTriedAgainWithoutASecondFolder() {
        app.openSampleArchive()
        app.archive.loseNextFolderAnswer(isGone = true)
        app.createFolder("Travel: 2026", R.string.color_pink)
        app.waitForText(app.text(R.string.cause_folder_unconfirmed))
        app.screenshot("new-folder-unconfirmed")

        app.archive.makeReadable()
        app.compose.onNodeWithText("Create").assertIsEnabled().performClick()

        app.waitForText("Folder 'Travel_ 2026' ready")
        assertEquals(FolderColor.PINK, app.folderColor("Travel_ 2026"))
        assertFalse(app.archive.file("Travel_ 2026 (1)").exists())
    }

    @Test
    fun aLostConnectionAndCancel_leaveTheFolderInTheDefaultColour() {
        app.openSampleArchive()
        app.archive.loseNextFolderAnswer(isGone = true)
        app.createFolder("Travel", R.string.color_pink)
        app.waitForText(app.text(R.string.cause_folder_unconfirmed))

        app.archive.makeReadable()
        app.compose.onNodeWithText("Cancel").performClick()

        app.waitForText("Travel")
        assertEquals(FolderColor.BLUE, app.folderColor("Travel"))
    }

    /** It must not get the colour of an attempt that never created it. */
    @Test
    fun aFolderCreatedOnThePcAfterAFailedAttempt_hasTheDefaultColour() {
        app.openSampleArchive()
        app.archive.storage.beforeCreatingFolder = {
            app.archive.makeUnlistable()
            throw IllegalStateException("Connection lost")
        }
        app.createFolder("Travel", R.string.color_pink)
        app.waitForText(app.text(R.string.cause_folder_unconfirmed))
        app.archive.makeReadable()
        app.compose.onNodeWithText("Cancel").performClick()

        app.archive.file("Travel").mkdir()
        app.reloadArchive()

        app.waitForText("Travel")
        assertEquals(FolderColor.BLUE, app.folderColor("Travel"))
    }

    /** One that is there now but was created by someone else is not taken for the app's own. */
    @Test
    fun afterAnUnconfirmedAttempt_anotherNameIsANewRequest() = runBlocking {
        app.openSampleArchive()
        val repository = ArchiveRepository(app.compose.activity)
        app.archive.loseNextFolderAnswer(isGone = true)
        val attempt = try {
            repository.createFolder(app.archive.uri, "Travel", FolderColor.PINK)
            return@runBlocking fail("Should not be confirmed")
        } catch (error: FolderUnconfirmedException) {
            error.attempt
        }
        app.archive.makeReadable()

        assertEquals(
            ArchiveFolder("Phone", FolderColor.RED),
            repository.createFolder(app.archive.uri, "Phone", FolderColor.RED, attempt)
        )
        val colors = repository.listFolders(app.archive.uri).entries.associate { it.name to it.color }
        assertEquals(FolderColor.BLUE, colors["Travel"])
        assertEquals(FolderColor.RED, colors["Phone"])
    }
}
