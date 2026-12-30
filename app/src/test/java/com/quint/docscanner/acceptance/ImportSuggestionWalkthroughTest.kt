package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** What the app suggests for an imported PDF, and what it shows of it. */
@RunWith(AndroidJUnit4::class)
class ImportSuggestionWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun anImport_getsTheSuggestionsOfAScan_andShowsItsFirstPage() = suggest("suggest")

    @Test
    @Config(qualifiers = "+de-rDE-w448dp-h998dp-xxhdpi", fontScale = 1.3f)
    fun inPortrait_inGerman() = suggest("suggest-de-portrait")

    @Test
    @Config(qualifiers = "+de-rDE-w998dp-h448dp-land-night-xxhdpi", fontScale = 1.3f)
    fun inLandscape_andDark() = suggest("suggest-de-land-dark")

    private fun suggest(screenshots: String) {
        app.drawer.put("Invoice", LETTER)
        import("Invoice")
        waitForName("2026-03-14")
        assertField(app.text(R.string.sender), "Musterfunk")
        assertName("Musterfunk")
        app.screenshot("import-$screenshots-dialog")

        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement("Letter")
        app.compose.onNodeWithContentDescription(app.text(R.string.enlarge_first_page)).performScrollTo().performClick()
        app.compose.onNodeWithContentDescription(app.text(R.string.first_page)).assertIsDisplayed()
        app.screenshot("import-$screenshots-page")
        Espresso.pressBack()
        app.compose.onNodeWithContentDescription(app.text(R.string.first_page)).assertDoesNotExist()
        assertName("Letter")
        app.compose.onNodeWithContentDescription(app.text(R.string.enlarge_first_page)).performClick()
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        assertName("Letter")

        save("Letter.pdf")
        val document = app.document("Letter.pdf")
        assertEquals(LocalDate.of(2026, 3, 14), document.documentDate)
        assertEquals("Musterfunk", document.sender)
        assertEquals(0, app.drawer.open)
        waitUntil { pageImages().isEmpty() }
    }

    @Test
    fun theDate_isTakenFromTheLastPage_ifTheFirstHasNone() {
        app.drawer.put("Contract", listOf("Vertrag"), listOf("Seite 2"), listOf("Berlin, 02.05.2026"))
        import("Contract")
        waitForName("2026-05-02")
        assertEquals(listOf("Contract" to 1, "Contract" to 3), app.drawer.pages.toList())
    }

    @Test
    fun withoutAnythingRecognised_theFileNameStays() {
        app.drawer.put("Invoice", listOf("Hallo"))
        import("Invoice")
        app.compose.waitForIdle()
        assertName("Invoice")
    }

    @Test
    fun whatTheUserHasTyped_isNotOverwritten() {
        app.drawer.put("Invoice", LETTER)
        val gate = CompletableDeferred<Unit>()
        app.drawer.beforeReading = { gate.await() }
        import("Invoice")
        app.compose.onNodeWithText(app.text(R.string.recognizing_sender)).performTextReplacement("Beispiel")
        gate.complete(Unit)
        waitForName("2026-03-14")
        assertField(app.text(R.string.sender), "Beispiel")
        assertName("Beispiel")
    }

    @Test
    fun aCorrectedSender_isLearned_andSuggestedForTheNextImport() {
        app.drawer.put("Invoice", LETTER)
        app.drawer.put("Second", listOf("Musterfunk GmbH", "www.musterfunk.example"))
        import("Invoice")
        waitForName("2026-03-14")
        app.compose.onNode(field(app.text(R.string.sender))).performTextReplacement("Funkhaus")
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement("Letter")
        save("Letter.pdf")

        app.importPdf(app.files.put("Second.pdf", samplePdf("Second")))
        app.waitForTextPart("Learned, recognized by")
        assertField(app.text(R.string.sender), "Funkhaus")
    }

    @Test
    fun aPdfThatCannotBeRead_isSavedUnchanged() = saveUnreadable("unreadable")

    @Test
    @Config(qualifiers = "+de-rDE-w448dp-h998dp-night-xxhdpi", fontScale = 1.3f)
    fun aPdfThatCannotBeRead_inGermanAndDark() = saveUnreadable("unreadable-de-dark")

    private fun saveUnreadable(screenshot: String) {
        app.drawer.unreadable += "Locked"
        import("Locked")
        app.waitForText(app.text(R.string.import_unreadable))
        app.compose.onNodeWithText(app.text(R.string.import_unreadable)).assertIsDisplayed()
        app.compose.onNodeWithContentDescription(app.text(R.string.enlarge_first_page)).assertDoesNotExist()
        assertName("Locked")
        app.screenshot("import-$screenshot")
        save("Locked.pdf")
        assertArrayEquals(samplePdf("Locked"), app.archive.file("Insurance/Locked.pdf").readBytes())

        // Nothing of it is left for the next one.
        app.importPdf(app.files.put("Fine.pdf", samplePdf("Fine")))
        waitForPage()
        app.compose.onNodeWithText(app.text(R.string.import_unreadable)).assertDoesNotExist()
    }

    @Test
    fun ifTheRecognitionFails_thePageIsShownWithoutSuggestions() {
        app.drawer.put("Invoice", LETTER)
        app.drawer.beforeReading = { error("No text recognition") }
        import("Invoice")
        waitForPage()
        assertName("Invoice")
        assertField(app.text(R.string.sender), "")
        app.compose.onNodeWithText(app.text(R.string.import_unreadable)).assertDoesNotExist()
        save("Invoice.pdf")
    }

    @Test
    fun aResultThatArrivesLate_doesNotReachTheNextImport() {
        app.drawer.put("Invoice", LETTER)
        val gate = CompletableDeferred<Unit>()
        app.drawer.beforeReading = { if (it == LETTER) gate.await() }
        import("Invoice")
        waitForPage()
        app.compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        waitUntil { pageImages().isEmpty() && app.importCopies().isEmpty() }

        app.importPdf(app.files.put("Second.pdf", samplePdf("Second")))
        waitForPage()
        gate.complete(Unit)
        app.compose.waitForIdle()
        assertName("Second")
        assertField(app.text(R.string.sender), "")
        assertEquals(0, app.drawer.open)
    }

    @Test
    fun cancelledWhileDrawing_leavesNothingOpen() {
        val gate = CompletableDeferred<Unit>()
        app.drawer.beforeDrawing = { _, _ -> gate.await() }
        import("Invoice")
        app.compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        gate.complete(Unit)
        waitUntil { app.drawer.open == 0 && app.importCopies().isEmpty() }
    }

    @Test
    fun afterAndroidEndedTheApp_pageAndSuggestionsAreThereAgain() {
        app.drawer.put("Invoice", LETTER)
        import("Invoice")
        waitForName("2026-03-14")
        app.returnAfterAndroidEndedTheApp {
            // As if it had ended while the recognition was running.
            pageImageDirectory().apply { mkdirs() }.resolve("0b6f.0.jpg").writeText("left over")
        }
        app.waitForText(app.text(R.string.name_import_title))
        waitForPage()
        waitForName("2026-03-14")
        assertField(app.text(R.string.sender), "Musterfunk")
        waitUntil { pageImages().isEmpty() }
    }

    private fun import(title: String) {
        app.openSampleArchive()
        app.importPdf(app.files.put("$title.pdf", samplePdf(title)))
    }

    private fun pageImageDirectory() = File(RuntimeEnvironment.getApplication().cacheDir, "import-pages")

    private fun pageImages() = pageImageDirectory().listFiles().orEmpty().toList()

    private fun waitForPage() = waitUntil {
        app.compose.onAllNodes(hasContentDescription(app.text(R.string.enlarge_first_page)) and hasAnyAncestor(isDialog()))
            .fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForName(part: String) = app.waitForTextPart(part)

    private fun waitUntil(condition: () -> Boolean) = app.compose.waitUntil(10_000) {
        // The main thread runs only when asked to.
        app.compose.waitForIdle()
        condition()
    }

    private fun assertName(name: String) = assertField(app.text(R.string.pdf_name), name)

    private fun assertField(label: String, value: String) {
        app.compose.onNode(field(label)).assertTextContains(value, substring = true)
    }

    private fun save(expectedName: String) {
        app.compose.onNodeWithText(app.text(R.string.save)).assertIsEnabled().performClick()
        app.waitForText(app.text(R.string.document_saved, expectedName))
    }

    private companion object {
        val LETTER = listOf("Musterfunk GmbH", "Rechnung", "Berlin, 14.03.2026", "www.musterfunk.example")
    }
}
