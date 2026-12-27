package com.quint.docscanner.acceptance

import android.app.LocaleManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class LanguageWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    private val localeManager
        get() = app.compose.activity.getSystemService(LocaleManager::class.java)

    @Test
    fun choosingGermanBeforeAnArchive_translatesTheApp() {
        app.waitForText("Set up your archive")
        clickIcon("Settings")
        app.assertSetting(R.string.language, "System")
        app.openSetting(R.string.language)
        app.compose.onNode(option("System")).assertIsSelected()
        app.compose.onNode(option("Deutsch")).performClick()
        assertEquals("de", localeManager.applicationLocales.toLanguageTags())
        app.deliverLanguageChange()

        // The settings stay open.
        app.compose.onNodeWithText("Einstellungen").assertIsDisplayed()
        app.assertSetting(R.string.language, "Deutsch")
        app.compose.onNode(isDialog()).assertDoesNotExist()
        clickIcon("Zurück")
        app.compose.onNodeWithText("Richte dein Archiv ein").assertIsDisplayed()

        app.openSampleArchive()
        app.compose.onNodeWithText("Meine Dokumente").assertIsDisplayed()

        clickIcon("Einstellungen")
        app.chooseSetting(R.string.language, "System")
        assertTrue(localeManager.applicationLocales.isEmpty)
        app.deliverLanguageChange()
        clickIcon("Back")
        app.compose.onNodeWithText("My documents").assertIsDisplayed()
    }

    @Test
    fun aLanguageChosenInAndroid_isShownInTheSettings() {
        app.openSampleArchive()
        app.switchLanguage("de")

        clickIcon("Einstellungen")
        app.assertSetting(R.string.language, "Deutsch")
    }

    @Test
    fun aMessageOnScreen_followsTheLanguageButDoesNotComeBack() {
        app.openSampleArchive()
        renameCarPolicyTo("Car policy 2026")
        app.waitForText("Document renamed to Car policy 2026.pdf")

        app.switchLanguage("de")
        app.waitForText("Dokument umbenannt in Car policy 2026.pdf")
        app.screenshot("de-message")

        app.compose.mainClock.advanceTimeBy(20_000)
        app.switchLanguage(null)
        app.compose.onNodeWithText("Document renamed", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_errorsAreGermanAndFileNamesStayTheSame() {
        app.openSampleArchive()
        renameCarPolicyTo("Home contents")
        app.waitForText(
            "Das Dokument konnte nicht umbenannt werden: " +
                "Es gibt bereits ein Dokument mit dem Namen „Home contents.pdf“"
        )
        app.screenshot("de-name-taken")
        app.compose.onNodeWithText("Abbrechen").performClick()

        app.finishScan { listOf("Rechnung Nr. 4711", "Rechnungsdatum: 02.03.2026") }
        app.waitForText("2. März 2026")
        app.screenshot("de-scan")
        app.compose.onNodeWithText("Speichern").performClick()
        app.waitForText("Dokument gespeichert als 2026-03-02 Rechnung.pdf")
    }

    @Test
    fun tourInEnglish() = tour("en")

    @Test
    @Config(qualifiers = "+de-rDE")
    fun tourInGerman() = tour("de")

    /** Opens every screen and dialog once, for looking at them. */
    private fun tour(language: String) {
        fun screenshot(name: String) = app.screenshot("$language-$name")
        fun click(id: Int) = app.compose.onNode(hasText(app.text(id)) and hasClickAction()).performClick()

        // Offered twice if nothing matches: next to the filters and in the empty list.
        fun resetFilters() =
            app.compose.onAllNodes(hasText(app.text(R.string.filters_reset)) and hasClickAction()).onFirst().performClick()

        app.waitForText(app.text(R.string.setup_choose))
        screenshot("setup")
        app.openSampleArchive()
        screenshot("documents")
        clickIcon(app.text(R.string.settings))
        screenshot("settings")
        clickIcon(app.text(R.string.back))

        app.openFilterSheet()
        screenshot("filter-sheet")
        click(R.string.sort_file_newest)
        screenshot("sort-menu")
        click(R.string.sort_name_ascending)

        click(R.string.filter_date)
        screenshot("date-filter-range")
        click(R.string.apply)
        app.closeFilterSheet()
        screenshot("date-range-active")
        resetFilters()
        app.openFilterSheet()
        click(R.string.filter_date)
        click(R.string.date_filter_month)
        screenshot("date-filter-month")
        click(R.string.apply)
        app.closeFilterSheet()
        screenshot("date-filter-active")
        resetFilters()
        app.openFilterSheet()

        click(R.string.kind)
        screenshot("kind-filter")
        click(R.string.cancel)
        click(R.string.sender)
        screenshot("sender-filter")
        click(R.string.without_sender)
        click(R.string.apply)
        app.closeFilterSheet()
        screenshot("sender-filter-active")
        click(R.string.without_sender)
        screenshot("sender-filter-clear")
        click(R.string.filter_clear)

        openMenu()
        screenshot("document-menu")
        click(R.string.edit_details)
        screenshot("details")
        click(R.string.clear_document_date)
        click(R.string.set_document_date)
        screenshot("date-picker")
        click(R.string.ok)
        screenshot("details-with-date")
        click(R.string.cancel)

        openMenu()
        click(R.string.delete)
        screenshot("delete")
        click(R.string.cancel)

        click(R.string.folders)
        screenshot("folders")
        clickIcon(app.text(R.string.folder_options, "Insurance"))
        click(R.string.change_color)
        screenshot("folder-color")
        click(R.string.cancel)
    }

    private fun openMenu() = clickIcon(app.text(R.string.document_options, "Car policy.pdf"))

    private fun renameCarPolicyTo(name: String) {
        openMenu()
        app.compose.onNodeWithText(app.text(R.string.rename)).performClick()
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performTextReplacement(name)
        app.compose.onNode(hasText(app.text(R.string.rename)) and hasClickAction()).performClick()
    }

    private fun clickIcon(description: String) =
        app.compose.onNodeWithContentDescription(description).performClick()
}
