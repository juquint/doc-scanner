package com.quint.docscanner.acceptance

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.ColorTheme
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The first page, the one for reconnecting the archive, and an archive that is still empty. */
@RunWith(AndroidJUnit4::class)
class FirstStartWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun bothPages_inEveryTheme() = tour("light")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun bothPages_inEveryTheme_inGermanAndDark() = tour("dark")

    private fun tour(appearance: String) {
        inEveryTheme { theme ->
            assertCentred(SETUP_TEXTS)
            app.screenshot("first-start-$theme-$appearance")
        }
        app.archive.makeUnlistable()
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText(app.text(R.string.reconnect_title))
        inEveryTheme { theme ->
            assertCentred(RECONNECT_TEXTS)
            app.screenshot("reconnect-$theme-$appearance")
        }
    }

    @Test
    @Config(qualifiers = "+de-rDE-w320dp-h480dp")
    fun inASmallWindowWithLargeText_bothPagesCanBeReadCompletely() = readBothPages("small")

    @Test
    @Config(qualifiers = "+de-rDE-w640dp-h320dp-land")
    fun inALowWindowWithLargeText_bothPagesCanBeReadCompletely() = readBothPages("low")

    private fun readBothPages(window: String) {
        RuntimeEnvironment.setFontScale(2f)
        app.compose.activityRule.scenario.recreate()
        app.waitForText(app.text(R.string.setup_choose))
        app.screenshot("first-start-$window")
        assertReadable(SETUP_TEXTS)
        app.screenshot("first-start-$window-end")

        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Insurance")
        // The folder of the next scan is known, so the button for it covers a part of the page.
        app.archive.makeUnlistable()
        app.chooseSameLocation()
        app.waitForText(app.text(R.string.reconnect_title))
        // Until the message in front of the page is gone.
        app.compose.mainClock.advanceTimeBy(15_000)
        app.screenshot("reconnect-$window")
        assertReadable(RECONNECT_TEXTS)
        app.compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        app.screenshot("reconnect-$window-end")
        val scan = app.compose.onNodeWithContentDescription(app.text(R.string.scan))
        assertTrue(
            app.compose.onNodeWithText(app.text(R.string.reconnect_choose)).getUnclippedBoundsInRoot().bottom <
                scan.getUnclippedBoundsInRoot().top
        )
    }

    /** The buttons for scanning and importing are only on the page with the documents. */
    @Test
    fun thePageForReconnecting_isCentredOnTheFolderPage() {
        app.openSampleArchive()
        app.archive.makeUnlistable()
        app.chooseSameLocation()
        app.waitForText(app.text(R.string.reconnect_title))
        fun top() = app.compose.onNodeWithText(app.text(R.string.reconnect_title)).getUnclippedBoundsInRoot().top
        val withButton = top()

        app.compose.onNode(hasText(app.text(R.string.folders)) and hasClickAction()).performClick()

        app.compose.onNodeWithContentDescription(app.text(R.string.scan)).assertDoesNotExist()
        assertEquals(70f, (top() - withButton).value, 1f)
        app.screenshot("reconnect-folders")
    }

    @Test
    fun anArchiveWithoutFolders_leadsToTheFirstFolderAndTheFirstScan() = createFirstFolder("first-folder")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun anArchiveWithoutFolders_inGermanAndDark() = createFirstFolder("de-dark-first-folder")

    private fun createFirstFolder(screenshots: String) {
        app.archive.directory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText(app.text(R.string.create_first_folder))
        app.compose.onNodeWithContentDescription(app.text(R.string.scan)).assertDoesNotExist()
        app.screenshot("$screenshots-offered")

        app.compose.onNodeWithText(app.text(R.string.create_first_folder)).performClick()
        app.compose.onNodeWithText(app.text(R.string.folder_name)).performTextInput("Travel")
        app.archive.storage.beforeCreatingFolder = { app.archive.makeSlow() }
        app.compose.onNodeWithText(app.text(R.string.create)).performClick()

        // The folder is there, but not listed yet.
        app.waitForSlowListing()
        app.compose.onNodeWithText(app.text(R.string.folder_name)).assertDoesNotExist()
        app.compose.onNodeWithText(app.text(R.string.create_first_folder)).assertDoesNotExist()
        app.archive.endSlowListing()
        app.waitForText(app.text(R.string.folder_ready, "Travel"))
        app.compose.onNodeWithText(app.text(R.string.create_first_folder)).assertDoesNotExist()
        app.compose.onNodeWithText(app.text(R.string.no_documents)).assertIsDisplayed()
        app.screenshot("$screenshots-created")

        app.compose.onNodeWithContentDescription(app.text(R.string.scan)).assertIsDisplayed()
        app.finishScan()
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement("Ticket")
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        app.waitForText(app.text(R.string.document_saved, "Ticket.pdf"))
        assertEquals(setOf("Ticket.pdf"), app.archive.fileNames("Travel"))
    }

    @Test
    fun foldersWithoutDocuments_offerNoFirstFolder() {
        app.archive.directory.walkTopDown().filter { it.isFile }.forEach { it.delete() }
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Insurance")
        app.compose.onNodeWithText("No documents here yet.").assertIsDisplayed()
        app.compose.onNodeWithText("Create first folder").assertDoesNotExist()
    }

    /** Only an archive that was listed in full is known to have no folders. */
    @Test
    fun anArchiveNotYetKnownToBeEmpty_offersNoFirstFolder() {
        app.archive.directory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        app.archive.makeSlow()
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForSlowListing()
        app.compose.onNodeWithText("Create first folder").assertDoesNotExist()

        app.archive.makeListingOutdated(SampleArchiveProvider.ROOT_ID)
        app.archive.endSlowListing()
        app.waitForText("Sample archive")
        app.compose.onNodeWithText("Create first folder").assertDoesNotExist()

        app.reloadArchive()
        app.compose.onNodeWithText("Create first folder").assertIsDisplayed()

        app.archive.makeUnlistable()
        app.chooseSameLocation()
        app.waitForText("Reconnect your archive")
        app.compose.onNodeWithText("Create first folder").assertDoesNotExist()
    }

    private fun inEveryTheme(look: (String) -> Unit) = ColorTheme.entries.forEach { theme ->
        app.compose.onNodeWithContentDescription(app.text(R.string.settings)).performClick()
        app.chooseSetting(R.string.color_theme, app.text(theme.label))
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        look(theme.name.lowercase())
    }

    private fun assertCentred(@StringRes texts: List<Int>) {
        val middle = app.compose.onNode(isRoot()).getUnclippedBoundsInRoot().run { (left + right) / 2 }
        texts.forEach { text ->
            val bounds = app.compose.onNodeWithText(app.text(text)).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals(app.text(text), middle.value, ((bounds.left + bounds.right) / 2).value, 1f)
        }
    }

    /** That all of it can be brought into view, by scrolling if it does not fit. */
    private fun assertReadable(@StringRes texts: List<Int>) = texts.forEach { text ->
        app.compose.onNodeWithText(app.text(text)).performScrollTo().assertIsDisplayed()
    }

    private companion object {
        val SETUP_TEXTS =
            listOf(R.string.setup_title, R.string.setup_purpose, R.string.setup_storage, R.string.setup_restore, R.string.setup_choose)
        val RECONNECT_TEXTS =
            listOf(R.string.reconnect_title, R.string.reconnect_text, R.string.reconnect_restore, R.string.reconnect_choose)
    }
}
