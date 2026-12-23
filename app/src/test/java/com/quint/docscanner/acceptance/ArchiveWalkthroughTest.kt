package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchiveWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun choosingAnArchive_listsItsDocuments() {
        app.waitForText("Choose archive directory")
        app.screenshot("setup")
        app.openSampleArchive()
        app.screenshot("library")
    }

    @Test
    fun renamingADocument_renamesTheFile() {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription("More options for Car policy.pdf").performClick()
        app.compose.onNodeWithText("Rename").performClick()
        app.screenshot("rename-dialog")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Car policy 2026")
        app.compose.onNode(hasText("Rename") and hasClickAction()).performClick()
        app.waitForText("Car policy 2026")

        assertEquals(
            setOf("Car policy 2026.pdf", "Home contents.pdf"),
            app.archive.fileNames("Insurance")
        )
    }

    @Test
    fun savingAScan_writesThePdfToTheSelectedFolder() {
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Claim letter")
        app.screenshot("save-scan")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Claim letter")

        assertArrayEquals(samplePdf("Scan"), app.archive.file("Insurance/Claim letter.pdf").readBytes())
    }

    @Test
    fun foldersTab_showsTheInstalledVersion() {
        app.openSampleArchive()
        app.compose.onNodeWithText("Folders").performClick()
        app.screenshot("folders")

        val activity = app.compose.activity
        val installed = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        app.compose.onNodeWithText("Version $installed").assertIsDisplayed()
    }
}
