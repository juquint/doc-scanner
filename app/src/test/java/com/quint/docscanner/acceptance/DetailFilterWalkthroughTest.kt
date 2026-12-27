package com.quint.docscanner.acceptance

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class DetailFilterWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun filteringByKindAndSender_showsOnlyWhatMatchesBoth() {
        openArchiveWithDetails()
        app.screenshot("filter-details-in-list")
        app.compose.onNodeWithText("Insurance policy · Musterschutz").assertExists()

        openFilter(R.string.sender)
        app.screenshot("filter-sender-options")
        app.compose.onNodeWithText("Search senders").performTextInput("muster")
        option("No sender").assertDoesNotExist()
        option("Musterschutz", "2").performClick()
        app.screenshot("filter-sender-search")
        applyFilter()
        assertOnlyShown("Car policy", "Home contents")
        app.screenshot("filter-one-sender")

        openFilter(R.string.kind)
        option("Invoice", "1").performClick()
        option("Tax assessment", "1").performClick()
        app.screenshot("filter-two-kinds-chosen")
        applyFilter()
        app.compose.onNodeWithText("Kind: 2").assertExists()
        assertOnlyShown("Home contents")
        app.screenshot("filter-kinds-and-sender")

        app.compose.onNodeWithText("Reset filters").performClick()
        assertShown("Car policy", "Home contents", "Vaccination record", "Tax return 2024")
    }

    @Test
    fun documentsWithoutASender_canBeCompletedOneAfterTheOther() {
        openArchiveWithDetails()
        openFilter(R.string.sender)
        option("No sender", "2").performClick()
        applyFilter()
        assertOnlyShown("Vaccination record", "Assessment with a deliberately long name to check wrapping")

        edit("Vaccination record", sender = "Dr. Muster")
        assertOnlyShown("Assessment with a deliberately long name to check wrapping")
        edit("Assessment with a deliberately long name to check wrapping", sender = "Finanzamt")
        app.waitForText("No documents match your filters.")
        app.screenshot("filter-nothing-left")
        // Only next to the chip, not in the empty list too.
        app.compose.onNodeWithText("Reset filters").assertIsDisplayed()

        // The entry stays until the user removes it.
        app.compose.onNode(hasText("No sender") and hasClickAction()).performClick()
        option("No sender", "0").performClick()
        option("No sender", "0").assertIsOff()
        click(R.string.cancel)
        app.compose.onNodeWithText("No documents match your filters.").assertExists()

        app.compose.onNode(hasText("No sender") and hasClickAction()).performClick()
        click(R.string.filter_clear)
        assertShown("Car policy", "Vaccination record")
    }

    @Test
    fun searching_findsWordsInAnyOrderAndField() {
        openArchiveWithDetails()
        app.compose.onNodeWithText("Search documents").performTextInput("musterschutz rechnung")
        assertOnlyShown("Home contents")
        app.screenshot("filter-search-words")

        app.compose.onNodeWithText("musterschutz rechnung").performTextReplacement("nothing like this")
        // Only once the texts have been searched too, which happens in the background.
        app.waitForText("Reset filters")
        app.compose.onNodeWithText("Reset filters").performClick()
        assertShown("Car policy", "Home contents")
    }

    @Test
    fun anEmptyFolder_leadsBackToAllDocuments() {
        app.archive.file("Travel").mkdir()
        app.openSampleArchive()
        app.compose.onNode(hasText("Travel") and hasClickAction()).performScrollTo().performClick()
        app.compose.onNodeWithText("No documents here yet.").assertIsDisplayed()
        app.screenshot("filter-empty-folder")
        app.compose.onNodeWithText("Reset filters").performClick()
        assertShown("Car policy", "Home contents")
        app.compose.onNodeWithText("Reset filters").assertDoesNotExist()
    }

    @Test
    fun searching_forgivesOtherSpellings() {
        app.archive.addDocument("Taxes/Account DE02 1203 0000 0000 2020 51.pdf")
        app.openSampleArchive()
        edit("Car policy", sender = "Müller Straßenbau")
        app.compose.onNodeWithText("Search documents").performTextInput("strassenbau muller")
        assertOnlyShown("Car policy")
        app.screenshot("search-other-spelling")

        app.compose.onNodeWithText("strassenbau muller").performTextReplacement("DE02120300000000202051")
        assertOnlyShown("Account DE02 1203 0000 0000 2020 51")
        app.screenshot("search-number-without-spaces")
    }

    @Test
    fun aScanThatDoesNotMatch_isSavedButStaysHidden() {
        openArchiveWithDetails()
        openFilter(R.string.sender)
        option("Musterschutz", "2").performClick()
        applyFilter()

        app.finishScan()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Letter")
        app.compose.onNodeWithText("Save").performClick()

        app.waitForText("Document saved as Letter.pdf")
        app.compose.onNodeWithText("Letter").assertDoesNotExist()
        assertOnlyShown("Car policy", "Home contents")
    }

    @Test
    fun cancelling_leavesTheFilterAsItWas() {
        openArchiveWithDetails()
        openFilter(R.string.kind)
        option("Invoice", "1").performClick()
        click(R.string.cancel)
        app.closeFilterSheet()
        assertShown("Car policy", "Home contents")
        openFilter(R.string.kind)
        option("Invoice", "1").assertIsOff()
    }

    @Test
    @Config(qualifiers = "+w320dp-h480dp")
    fun aSmallWindow_hasRoomForTheFilters() {
        openArchiveWithDetails()
        openFilter(R.string.sender)
        option("Musterschutz", "2").performClick()
        listOf("Apply", "Cancel").forEach { app.compose.onNodeWithText(it).assertIsDisplayed() }
        app.screenshot("filter-small-options")
        applyFilter()
        app.screenshot("filter-small-active")
        app.compose.onNode(hasText("Musterschutz") and hasClickAction()).performClick()
        app.screenshot("filter-small-clear")
        listOf("Apply", "Cancel", "Clear selection").forEach { app.compose.onNodeWithText(it).assertIsDisplayed() }
    }

    /** Leaves "Vaccination record" and "Assessment with …" without a sender. */
    private fun openArchiveWithDetails() {
        app.openSampleArchive()
        edit("Car policy", "Versicherungsschein", "Musterschutz")
        edit("Home contents", "Rechnung", "Musterschutz")
        edit("Tax return 2024", "Steuerbescheid", "Finanzamt")
    }

    private fun edit(document: String, kind: String? = null, sender: String? = null) {
        val menu = hasContentDescription("More options for $document.pdf")
        // In a small window, documents further down exist only once the list is scrolled to them.
        app.compose.onNode(hasScrollToNodeAction()).performScrollToNode(menu)
        // Not by touch, because the button for scanning may lie above it.
        app.compose.onNode(menu).performSemanticsAction(SemanticsActions.OnClick)
        app.compose.onNodeWithText("Edit details").performClick()
        kind?.let { app.compose.onNode(field("Kind")).performTextReplacement(it) }
        sender?.let { app.compose.onNode(field("Sender")).performTextReplacement(it) }
        app.compose.onNodeWithText("Save").performClick()
        app.compose.waitUntil(10_000) {
            app.document("$document.pdf").let { (kind == null || it.kind == kind) && it.sender == sender }
        }
        app.compose.waitForIdle()
    }

    private fun openFilter(@StringRes name: Int) {
        app.compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        app.openFilterSheet()
        click(name)
    }

    /** Applies what is chosen and closes the sheet behind it. */
    private fun applyFilter() {
        click(R.string.apply)
        app.closeFilterSheet()
    }

    private fun click(@StringRes name: Int) {
        app.compose.onNode(hasText(app.text(name)) and hasClickAction()).performClick()
    }

    private fun option(name: String, count: String? = null) = app.compose.onNode(
        listOfNotNull(hasText(name), count?.let { hasText(it) }, isToggleable(), inDialog).reduce { a, b -> a and b }
    )

    private fun assertShown(vararg names: String) {
        app.compose.waitForIdle()
        names.forEach { app.compose.onNodeWithText(it).assertExists() }
    }

    private fun assertOnlyShown(vararg names: String) {
        assertShown(*names)
        (DOCUMENTS - names.toSet()).forEach { app.compose.onNodeWithText(it).assertDoesNotExist() }
    }

    private companion object {
        val DOCUMENTS = listOf(
            "Car policy", "Home contents", "Vaccination record", "Tax return 2024",
            "Assessment with a deliberately long name to check wrapping"
        )
        val inDialog = hasAnyAncestor(isDialog())
    }
}
