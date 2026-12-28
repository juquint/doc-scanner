package com.quint.docscanner.acceptance

import android.graphics.Color as AndroidColor
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.DateFormats
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.FolderColor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The list with its search field, the button for filters and order, and the chips of the active filters. */
@RunWith(AndroidJUnit4::class)
class DocumentListWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun filteringAndSorting() = filterAndSort("list-en-light")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun filteringAndSorting_inGermanAndDark() = filterAndSort("list-de-dark")

    private fun filterAndSort(screenshots: String) {
        app.openSampleArchive()
        fun screenshot(name: String) = app.screenshot("$screenshots-$name")
        screenshot("plain")
        assertActiveFilters(0)
        listOf(R.string.filter_date, R.string.kind, R.string.sender, R.string.sort_file_newest, R.string.filters_reset)
            .forEach { app.compose.onNodeWithText(app.text(it)).assertDoesNotExist() }

        app.openFilterSheet()
        screenshot("sheet")
        assertRow(R.string.filter_date, app.text(R.string.filter_all))
        assertRow(R.string.kind, app.text(R.string.filter_all))
        assertRow(R.string.sender, app.text(R.string.filter_all))
        assertRow(R.string.sort_order, app.text(R.string.sort_file_newest))

        row(R.string.sort_order).performClick()
        screenshot("sort-menu")
        click(R.string.sort_name_ascending)
        assertRow(R.string.sort_order, app.text(R.string.sort_name_ascending))
        row(R.string.sender).performClick()
        click(R.string.without_sender)
        click(R.string.apply)
        assertRow(R.string.sender, app.text(R.string.without_sender))
        row(R.string.kind).performClick()
        click(R.string.without_kind)
        click(R.string.apply)
        row(R.string.filter_date).performClick()
        click(R.string.apply)
        screenshot("sheet-with-filters")
        app.closeFilterSheet()
        assertActiveFilters(3)
        screenshot("all-filters")

        // A tap on the chip opens the choice, the ✕ in it removes the filter.
        chip(app.text(R.string.without_sender)).performClick()
        app.compose.onNodeWithText(app.text(R.string.sender_filter_title)).assertIsDisplayed()
        click(R.string.cancel)
        removeFilter(app.text(R.string.without_sender))
        chip(app.text(R.string.without_sender)).assertDoesNotExist()
        assertActiveFilters(2)

        // The folder does not count, but goes too.
        app.compose.onNode(hasText("Medical") and isSelectable()).performClick()
        assertActiveFilters(2)
        app.compose.onNodeWithText(app.text(R.string.filters_reset)).performClick()
        assertActiveFilters(0)
        app.compose.onNodeWithText(app.text(R.string.filters_reset)).assertDoesNotExist()
        app.compose.onNodeWithText("Car policy").assertIsDisplayed()
        app.openFilterSheet()
        assertRow(R.string.sort_order, app.text(R.string.sort_name_ascending))
    }

    @Test
    fun theFirstDocument_startsRightBelowTheFolders() {
        app.openSampleArchive()
        val folders = app.compose.onNode(hasText("Insurance") and isSelectable()).getUnclippedBoundsInRoot()
        val firstDocument = document("Car policy").getUnclippedBoundsInRoot()
        assertTrue("$folders $firstDocument", firstDocument.top - folders.bottom < 24.dp)
        app.compose.onNodeWithText("Insurance · 1 Mar 2026").assertIsDisplayed()
        app.compose.onNodeWithText("Insurance · File: 2 Nov 2025").assertIsDisplayed()
    }

    @Test
    fun typingInTheSearch_keepsTheFocusAndTheTextCanBeCleared() {
        app.openSampleArchive()
        chooseWithoutSender()
        app.closeFilterSheet()
        val search = app.compose.onNode(hasSetTextAction())
        search.performClick()
        "car policy".forEach {
            search.performTextInput(it.toString())
            search.assertIsFocused()
        }
        search.assertTextContains("car policy")
        app.compose.onNodeWithText("Home contents").assertDoesNotExist()
        app.screenshot("list-search")

        app.compose.onNodeWithContentDescription("Clear search").performClick()
        search.assertIsFocused()
        app.compose.onNodeWithText("Home contents").assertIsDisplayed()
        app.compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        assertActiveFilters(1)
    }

    @Test
    fun turningThePhone_keepsTheSheetAndWhatIsOpenInFrontOfIt() {
        app.openSampleArchive()
        chooseWithoutSender()
        row(R.string.kind).performClick()
        app.compose.onNode(hasText("No kind") and isToggleable()).performClick()

        recreate("+w891dp-h411dp-land")
        app.compose.onNode(hasText("No kind") and isToggleable()).assertIsDisplayed().assertIsOn()
        app.screenshot("list-landscape-kinds")
        // In front of the sheet, or it would take the back gesture and the taps.
        click(R.string.apply)
        assertRow(R.string.kind, "No kind")
        assertRow(R.string.sort_order, "File: newest")
        app.screenshot("list-landscape-sheet")

        recreate("+w411dp-h891dp-port")
        assertRow(R.string.sender, "No sender")
        app.closeFilterSheet()
        assertActiveFilters(2)
        recreate("+w891dp-h411dp-land")
        app.compose.onNodeWithText("Filter and sort").assertDoesNotExist()
        listOf("No kind", "No sender").forEach { chip(it).assertIsDisplayed() }
        app.screenshot("list-landscape-chips")
    }

    @Test
    fun theSelectedFolder_isInViewWheneverTheListOpens() = selectTheLastFolder("list-many-folders")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun theSelectedFolder_isInView_inGermanAndDark() = selectTheLastFolder("list-de-dark-many-folders")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun theSelectedFolder_isInView_fromRightToLeft() = selectTheLastFolder("list-rtl-many-folders")

    private fun selectTheLastFolder(screenshot: String) {
        openManyFolders()
        chip("Folder 9").assertIsNotDisplayed()

        click(R.string.folders)
        app.compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Folder 9"))
        app.compose.onNode(hasText("Folder 9") and hasClickAction()).performClick()
        assertInView("Folder 9")
        app.screenshot(screenshot)

        click(R.string.folders)
        click(R.string.documents)
        assertInView("Folder 9")

        recreate("+w891dp-h411dp-land")
        assertInView("Folder 9")
        recreate("+w411dp-h891dp-port")
        assertInView("Folder 9")

        chooseWithoutSender()
        app.closeFilterSheet()
        click(R.string.filters_reset)
        assertInView(app.text(R.string.filter_all))
    }

    @Test
    fun aFolderAddedOutsideTheApp_leavesTheSelectedOneInView() {
        openManyFolders()
        chip("Folder 9").performScrollTo().performClick()
        assertInView("Folder 9")
        app.archive.file("Another folder with a long name").mkdir()
        app.reloadArchive()
        assertInView("Folder 9")
    }

    @Test
    fun whereTheUserScrollsTheFolders_theyStay() {
        openManyFolders()
        repeat(12) { app.archive.addDocument("Folder 9/Letter $it.pdf") }
        app.reloadArchive()
        chip("Folder 9").performScrollTo().performClick()
        assertInView("Folder 9")

        chip("Folder 1").performScrollTo()
        // Something else changes, and the row is out of view for a while.
        app.compose.onNode(hasSetTextAction()).performTextInput("Letter")
        val list = app.compose.onAllNodes(hasScrollToNodeAction()).onFirst()
        list.performScrollToNode(hasText("Letter 0"))
        chip("Folder 1").assertDoesNotExist()
        list.performScrollToNode(hasSetTextAction())
        app.compose.waitForIdle()

        chip("Folder 1").assertIsDisplayed()
        chip("Folder 9").assertIsNotDisplayed()
    }

    private fun openManyFolders() {
        app.openSampleArchive()
        (1..9).forEach { app.archive.file("Folder $it").mkdir() }
        app.reloadArchive()
    }

    /** As a whole, not just with an edge. The row has a margin of 20 dp and cuts its chips off there. */
    private fun assertInView(folder: String) {
        app.compose.waitForIdle()
        val chip = chip(folder).assertIsSelected().getUnclippedBoundsInRoot()
        val screen = app.compose.onRoot().getUnclippedBoundsInRoot()
        assertTrue("$chip $screen", chip.left >= 20.dp && chip.right <= screen.right - 20.dp)
    }

    @Test
    fun reloadingTheArchive_keepsTheSheetAndTheChips() {
        app.openSampleArchive()
        app.archive.makeSlow()
        app.chooseSameLocation()
        app.waitForSlowListing()
        chooseWithoutSender()

        app.archive.addDocument("Insurance/Added meanwhile.pdf")
        app.finishSlowListing()
        assertRow(R.string.sender, "No sender")
        app.closeFilterSheet()
        chip("No sender").assertIsDisplayed()
        app.compose.onNodeWithText("Added meanwhile").assertIsDisplayed()
    }

    @Test
    fun anArchiveThatCannotBeRead_closesTheSheet() {
        app.openSampleArchive()
        app.archive.makeSlow()
        app.chooseSameLocation()
        app.waitForSlowListing()
        app.openFilterSheet()

        app.archive.makeUnlistable()
        app.archive.endSlowListing()
        app.waitForText("Reconnect your archive")
        app.compose.onNodeWithText("Sort order").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+w320dp-h480dp")
    fun aSmallWindow_hasRoomForEverything() {
        app.openSampleArchive()
        showAllFilters("list-small")
    }

    @Test
    @Config(qualifiers = "+de-rDE-w320dp-h480dp")
    fun aLargeFontInASmallWindow_leavesEverythingInReach() {
        app.openSampleArchive()
        RuntimeEnvironment.setFontScale(2f)
        recreate("+w320dp-h480dp")
        showAllFilters("list-large-font")
    }

    private fun showAllFilters(screenshots: String) {
        app.screenshot("$screenshots-plain")
        chooseWithoutSender()
        row(R.string.filter_date).performClick()
        click(R.string.apply)
        app.screenshot("$screenshots-sheet")
        // They are reached by scrolling, if not at once.
        listOf(R.string.filter_date, R.string.kind, R.string.sender, R.string.sort_order).forEach { row(it) }
        app.screenshot("$screenshots-sheet-end")
        app.closeFilterSheet()
        app.screenshot("$screenshots-chips")

        val screen = app.compose.onRoot().getUnclippedBoundsInRoot()
        val removeText = app.text(R.string.filter_remove, "|").substringBefore("|")
        val removeButtons = app.compose.onAllNodesWithContentDescription(removeText, substring = true)
        removeButtons.assertCountEquals(2)
        repeat(2) {
            val bounds = removeButtons[it].getUnclippedBoundsInRoot()
            assertTrue("$bounds", bounds.right <= screen.right)
        }
        removeFilter(app.text(R.string.without_sender))
        assertActiveFilters(1)
    }

    @Test
    @Config(qualifiers = "+w800dp-h360dp-land")
    fun theDateFilterInLandscape_leavesEverythingInReach() {
        app.openSampleArchive()
        chooseDates("list-landscape-date")
    }

    @Test
    @Config(qualifiers = "+de-rDE-w360dp-h640dp")
    fun theDateFilterInALargeFont_leavesEverythingInReach() {
        app.openSampleArchive()
        RuntimeEnvironment.setFontScale(2f)
        recreate("+w360dp-h640dp")
        chooseDates("list-large-font-date")
    }

    /** Filters by the last month, then by a range with a new start and end. */
    private fun chooseDates(screenshots: String) {
        val dates = DateFormats(app.compose.activity.resources)
        app.openFilterSheet()
        row(R.string.filter_date).performClick()
        row(R.string.date_filter_month).performClick()
        app.screenshot("$screenshots-months")
        Month.entries.forEach { row(dates.format(it)) }
        row(dates.format(Month.DECEMBER)).performClick()
        app.screenshot("$screenshots-months-end")
        button(R.string.cancel).assertIsDisplayed()
        button(R.string.apply).assertIsDisplayed().performClick()

        row(R.string.filter_date).performClick()
        row(R.string.date_filter_custom_range).performClick()
        val december = YearMonth.of(LocalDate.now().year, Month.DECEMBER)
        val (first, last) = december.atDay(1) to december.atEndOfMonth()
        // The range is the whole month. It shrinks to the last day, and then, by both dates, to the first.
        row(dates.format(first)).performClick()
        pickDay(last, dates, "$screenshots-last-day")
        app.compose.onAllNodesWithText(dates.format(last))[1].performScrollTo().performClick()
        // The years have a list of their own that scrolls.
        val month = DateTimeFormatter.ofPattern("LLLL yyyy", dates.locale).format(december)
        app.compose.onNodeWithText(month).performClick()
        app.compose.onNodeWithText((december.year + 1).toString(), substring = true).assertExists()
        app.screenshot("$screenshots-years")
        app.compose.onNodeWithText(month).performClick()
        pickDay(first, dates, "$screenshots-first-day")
        app.compose.onNodeWithText(app.text(R.string.date_range_invalid)).performScrollTo().assertIsDisplayed()
        app.screenshot("$screenshots-range-end")
        row(dates.format(last)).performClick()
        pickDay(first, dates, "$screenshots-first-day")
        button(R.string.apply).assertIsDisplayed().performClick()
        row(R.string.filter_date).assertTextContains(dates.format(first), substring = true)
    }

    /** In the open calendar, which shows the month of the [day]. */
    private fun pickDay(day: LocalDate, dates: DateFormats, screenshot: String) {
        val name = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(dates.locale).format(day)
        val node = app.compose.onNode(hasText(name, substring = true) and hasClickAction())
        val ok = button(R.string.ok).assertIsDisplayed().getUnclippedBoundsInRoot()
        fun isAboveTheButtons() = node.getUnclippedBoundsInRoot().bottom <= ok.top
        if (!isAboveTheButtons()) {
            // By touch: scrolling to the day would turn to its month and not move the calendar up.
            app.compose.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                    hasAnyDescendant(hasText(name, substring = true))
            ).performTouchInput { swipeUp() }
        }
        app.screenshot(screenshot)
        node.assertIsDisplayed()
        assertTrue(name, isAboveTheButtons())
        node.performClick()
        button(R.string.ok).performClick()
    }

    @Test
    fun theSymbolOfADocument_hasTheColourOfItsFolder() = assertSymbols("light", dark = false)

    @Test
    @Config(qualifiers = "+night")
    fun theSymbolOfADocument_hasTheColourOfItsFolder_inTheDark() = assertSymbols("dark", dark = true)

    private fun assertSymbols(screenshots: String, dark: Boolean) {
        app.openSampleArchive()
        FolderColor.entries.forEach { color ->
            val folder = color.name.lowercase()
            app.archive.file(folder).mkdir()
            app.archive.addDocument("$folder/In $folder.pdf")
            runBlocking {
                ArchiveRepository(app.compose.activity).updateFolderColor(app.archive.uri, ArchiveFolder(folder), color)
            }
        }
        app.reloadArchive()
        app.screenshot("list-symbols-$screenshots")
        FolderColor.entries.forEach { color ->
            val name = "In ${color.name.lowercase()}"
            app.compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))
            val (inLight, inDark) = TILE_COLORS.getValue(color)
            assertSameColor(name, (if (dark) inDark else inLight).toInt(), tileColor(name))
        }
    }

    /** Drawing can round each part of a colour differently. */
    private fun assertSameColor(name: String, expected: Int, actual: Int) =
        listOf(AndroidColor::red, AndroidColor::green, AndroidColor::blue).forEach { part ->
            assertEquals("$name: ${Integer.toHexString(actual)}", part(expected).toFloat(), part(actual).toFloat(), 1f)
        }

    /** Taken near the left edge of the tile, next to its symbol. */
    private fun tileColor(name: String): Int {
        val image = document(name).captureToImage().asAndroidBitmap()
        return image.getPixel((19 * app.compose.density.density).toInt(), image.height / 2)
    }

    private fun document(name: String) = app.compose.onNode(hasText(name) and hasClickAction())

    private fun chooseWithoutSender() {
        app.openFilterSheet()
        row(R.string.sender).performClick()
        click(R.string.without_sender)
        click(R.string.apply)
    }

    private fun recreate(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        app.compose.activityRule.scenario.recreate()
        app.compose.waitForIdle()
    }

    private fun assertActiveFilters(count: Int) {
        val description = if (count == 0) {
            app.text(R.string.filter_and_sort)
        } else {
            app.text(R.string.filter_and_sort_active, count.toString())
        }
        app.compose.onNodeWithContentDescription(description).assertIsDisplayed()
    }

    private fun assertRow(@StringRes name: Int, value: String) {
        row(name).assertTextEquals(app.text(name), value)
    }

    private fun row(@StringRes name: Int): SemanticsNodeInteraction = row(app.text(name))

    private fun row(name: String): SemanticsNodeInteraction =
        app.compose.onNode(hasText(name) and hasClickAction() and hasAnyAncestor(isDialog()))
            .performScrollTo().assertIsDisplayed()

    private fun chip(name: String) = app.compose.onNode(hasText(name) and isSelectable())

    private fun removeFilter(name: String) =
        app.compose.onNodeWithContentDescription(app.text(R.string.filter_remove, name)).performClick()

    private fun click(@StringRes name: Int) {
        button(name).performClick()
    }

    private fun button(@StringRes name: Int) = app.compose.onNode(hasText(app.text(name)) and hasClickAction())

    private companion object {
        /** In light and dark: 28 % of the folder's colour on a card in "Paper and ink". */
        val TILE_COLORS = mapOf(
            FolderColor.BLUE to (0xFFB5C7D7 to 0xFF3E4D56),
            FolderColor.TEAL to (0xFFAFCCC0 to 0xFF3A4D47),
            FolderColor.GREEN to (0xFFBCCDB0 to 0xFF44503F),
            FolderColor.YELLOW to (0xFFF4D9AC to 0xFF5D5335),
            FolderColor.ORANGE to (0xFFF1C9A2 to 0xFF5D4D34),
            FolderColor.RED to (0xFFE6B6AD to 0xFF583F3C),
            FolderColor.PURPLE to (0xFFD1B3CF to 0xFF4F3D4D),
            FolderColor.PINK to (0xFFE5B1BB to 0xFF5A3C42)
        )
    }
}
