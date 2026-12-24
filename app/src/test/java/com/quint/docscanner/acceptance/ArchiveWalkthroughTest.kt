package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ArchiveWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun choosingAnArchive_listsItsDocuments() {
        app.waitForText("Choose archive directory")
        app.screenshot("setup")
        app.openSampleArchive()
        app.screenshot("documents")
    }

    @Test
    fun renamingADocument_renamesTheFile() {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription("More options for Car policy.pdf").performClick()
        app.compose.onNodeWithText("Rename").performClick()
        app.screenshot("rename-dialog")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Car policy 2026")
        app.compose.onNode(hasText("Rename") and hasClickAction()).performClick()
        app.waitForText("Document renamed to Car policy 2026.pdf")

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
        app.waitForText("Document saved as Claim letter.pdf")

        assertArrayEquals(samplePdf("Scan"), app.archive.file("Insurance/Claim letter.pdf").readBytes())
    }

    @Test
    fun scanningAnInvoice_filesItUnderItsInvoiceDate() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.waitForText("Recognizing date…")
        app.screenshot("recognizing-date")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Electricity bill")

        page.complete(
            listOf(
                "Stadtwerke Musterstadt",
                "Fällig am 15.03.2026",
                "Rechnungsdatum: 02.03.2026",
                "Lieferzeitraum 01.01.2026 - 31.01.2026"
            )
        )
        app.waitForText("2 Mar 2026")
        app.screenshot("recognized-date")
        app.compose.onNodeWithText("Save").performClick()

        app.waitForText("Document saved as Electricity bill.pdf")
        app.compose.onNodeWithText("Document: 2 Mar 2026", substring = true).assertExists()
        app.screenshot("saved-with-recognized-date")
    }

    @Test
    fun scanningAnInvoice_suggestsItsName() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        val invoice = listOf(
            "Stadtwerke Musterstadt GmbH",
            "Rechnung Nr. 4711",
            "Rechnungsdatum: 02.03.2026",
            "Fällig am 15.03.2026"
        )
        app.finishScan { page.await() }
        app.waitForText("Recognizing name…")
        app.screenshot("recognizing-name")
        page.complete(invoice)
        app.waitForText("2026-03-02 Rechnung Stadtwerke Musterstadt")
        app.screenshot("suggested-name")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as 2026-03-02 Rechnung Stadtwerke Musterstadt.pdf")
        app.screenshot("saved-with-suggested-name")

        app.finishScan { invoice }
        app.waitForText("2026-03-02 Rechnung Stadtwerke Musterstadt (2)")
        app.screenshot("suggested-name-taken")

        // A taken name the user typed is still refused.
        app.compose.onNodeWithText("PDF name")
            .performTextReplacement("2026-03-02 Rechnung Stadtwerke Musterstadt")
        app.compose.onNodeWithText("Save").performClick()
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodesWithText("already exists", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        app.screenshot("typed-name-taken")

        assertEquals(
            setOf(
                "Car policy.pdf", "Home contents.pdf",
                "2026-03-02 Rechnung Stadtwerke Musterstadt.pdf"
            ),
            app.archive.fileNames("Insurance")
        )
    }

    @Test
    fun scanningALetter_keepsDateKindAndSenderWithTheDocument() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.screenshot("fields-recognizing")
        page.complete(
            listOf("Stadtwerke Musterstadt GmbH", "Rechnung Nr. 4711", "Rechnungsdatum: 02.03.2026")
        )
        app.waitForText("2026-03-02 Rechnung Stadtwerke Musterstadt")
        app.screenshot("fields-recognized")

        app.compose.onNodeWithText("Kind").performTextReplacement("Brief/Info")
        app.compose.onNodeWithText("Sender").performTextReplacement("Musterwerke")
        app.compose.onNodeWithText("PDF name").assertTextContains("2026-03-02 Brief-Info Musterwerke")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Heating")
        app.screenshot("fields-own-name")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Heating.pdf")
        assertDetails("Heating.pdf")

        app.compose.onNodeWithContentDescription("More options for Heating.pdf").performClick()
        app.compose.onNodeWithText("Rename").performClick()
        app.screenshot("fields-not-when-renaming")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Heating 2026")
        app.compose.onNode(hasText("Rename") and hasClickAction()).performClick()
        app.waitForText("Document renamed to Heating 2026.pdf")
        assertDetails("Heating 2026.pdf")
        assertEquals(null, app.document("Car policy.pdf").sender)

        // The next scan starts from its own page, not from what was typed for this one.
        app.finishScan { listOf("Quittung") }
        app.waitForText("Quittung")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "")
        app.compose.onNodeWithText("PDF name").assertTextContains("Quittung")
        app.screenshot("fields-next-scan")
    }

    private fun assertDetails(name: String) {
        val document = app.document(name)
        assertEquals(LocalDate.of(2026, 3, 2), document.documentDate)
        assertEquals("Brief/Info", document.kind)
        assertEquals("Musterwerke", document.sender)
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_theFieldsAfterAScanAreGerman() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.waitForText("Absender wird erkannt …")
        app.screenshot("fields-recognizing-german")
        page.complete(listOf("Kündigung"))
        app.waitForText("Absender")
        app.compose.onNodeWithText("Art").assertTextContains("Kündigung")
        app.compose.onNodeWithText("PDF-Name").performTextReplacement("Vertrag beendet")
        app.compose.onNodeWithText("Namen zurücksetzen").assertIsDisplayed()
        app.screenshot("fields-own-name-german")
    }

    @Test
    fun scanningWithoutADate_leavesTheDateEmpty() {
        app.openSampleArchive()
        app.finishScan { listOf("Handwritten note") }
        app.waitForText("Set document date")
        app.screenshot("no-date-recognized")
    }

    @Test
    fun settings_showTheInstalledVersion() {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription("Settings").performClick()
        app.screenshot("settings")

        val activity = app.compose.activity
        val installed = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        app.compose.onNodeWithText("Version $installed").assertIsDisplayed()
    }
}
