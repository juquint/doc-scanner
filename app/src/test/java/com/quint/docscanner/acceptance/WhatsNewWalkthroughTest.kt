package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.InstalledVersion
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The page "What's new" and the card that points it out after an update. */
@RunWith(AndroidJUnit4::class)
class WhatsNewWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun thePage_opensFromTheSettingsBeforeAnArchiveIsChosen() {
        app.waitForText("Set up your archive")
        clickIcon("Settings")
        openFromSettings("What's new")

        app.compose.onNodeWithText("These entries are only available in German.").assertIsDisplayed()
        app.screenshot("whats-new")
        scrollTo("1.3.0 · 24 Dec 2026").assertIsDisplayed()
        scrollTo("Der Tab „Library“ heißt jetzt „Dokumente“").assertIsDisplayed()
        app.screenshot("whats-new-older")
        scrollTo("1.0.0 · 23 Dec 2026").assertIsDisplayed()

        // Back where the user was: at the end of the settings.
        clickIcon("Back")
        app.compose.onNodeWithText("What's new").assertIsDisplayed()
        app.screenshot("whats-new-row")
        app.compose.onNodeWithText("What's new").performClick()
        app.compose.onNodeWithText("These entries are only available in German.").assertIsDisplayed()
        Espresso.pressBack()
        app.compose.onNodeWithText("Settings").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun thePageInGerman_needsNoNoteAboutTheLanguage() {
        app.waitForText("Richte dein Archiv ein")
        clickIcon("Einstellungen")
        openFromSettings("Was ist neu")

        app.compose.onNodeWithText("only available in German", substring = true).assertDoesNotExist()
        app.screenshot("de-whats-new")
        scrollTo("1.3.0 · 24. Dez. 2026").assertIsDisplayed()
    }

    @Test
    fun theFirstUpdateWithThisFeature_showsACardUntilItIsClosed() {
        app.openSampleArchive()
        assertNoCard()

        app.installUpdate("1.6.0")
        app.restartApp()
        card("1.6.0").assertIsDisplayed()
        app.screenshot("update-card")
        app.restartApp()
        card("1.6.0").assertIsDisplayed()

        clickIcon("Dismiss")
        assertNoCard()
        app.restartApp()
        assertNoCard()

        app.installUpdate("1.6.1")
        app.restartApp()
        card("1.6.1").assertIsDisplayed()
    }

    @Test
    fun openingThePageThroughTheCard_removesTheCard() {
        app.openSampleArchive()
        app.installUpdate("1.6.0")
        app.restartApp()

        app.compose.onNode(hasText("What's new") and hasClickAction()).performClick()
        scrollTo("1.3.0 · 24 Dec 2026").assertIsDisplayed()
        clickIcon("Back")
        app.compose.onNodeWithText("My documents").assertIsDisplayed()
        assertNoCard()
        app.restartApp()
        assertNoCard()
    }

    @Test
    fun openingThePageThroughTheSettings_removesTheCard() {
        app.openSampleArchive()
        app.installUpdate("1.6.0")
        app.restartApp()

        clickIcon("Settings")
        openFromSettings("What's new")
        clickIcon("Back")
        clickIcon("Back")
        assertNoCard()
        app.restartApp()
        assertNoCard()
    }

    @Test
    fun aNewInstallation_showsTheCardOnlyAfterItsFirstUpdate() {
        app.openSampleArchive()
        app.installNew("1.6.0")
        app.restartApp()
        assertNoCard()

        app.installUpdate("1.7.0")
        app.restartApp()
        card("1.7.0").assertIsDisplayed()
    }

    @Test
    fun theSameVersionInstalledOnceMore_showsNoCard() {
        app.openSampleArchive()
        app.installNew("1.6.0")
        app.restartApp()

        app.installUpdate("1.6.0")
        app.restartApp()
        assertNoCard()
    }

    @Test
    fun aNewPhoneWithTransferredSettings_showsNoCard() {
        app.openSampleArchive()
        app.installUpdate("1.6.0")
        app.restartApp()
        clickIcon("Dismiss")

        // The settings came along from the old phone, but here the app is installed for the first time.
        app.installNew("1.7.0")
        app.restartApp()
        assertNoCard()
    }

    @Test
    fun theAppAddedForAnotherUser_countsAsNew() {
        app.openSampleArchive()
        app.installForAnotherUser("1.6.0")
        app.restartApp()
        assertNoCard()
    }

    @Test
    fun aCardClosedInAnotherWindowOfTheApp_isGoneOnReturn() {
        app.openSampleArchive()
        app.installUpdate("1.6.0")
        app.restartApp()
        card("1.6.0").assertIsDisplayed()

        app.compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        InstalledVersion(app.compose.activity).markSeen()
        app.compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertNoCard()
    }

    @Test
    fun aDebugBuild_showsNoCard() {
        app.openSampleArchive()
        app.installUpdate("1.6.0")
        app.restartApp()
        clickIcon("Dismiss")
        app.installUpdate("dev")
        app.restartApp()
        assertNoCard()
    }

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun theCardInGerman() {
        app.openSampleArchive()
        app.installUpdate("1.6.0")
        app.restartApp()

        app.compose.onNodeWithText("Die App wurde auf Version 1.6.0 aktualisiert").assertIsDisplayed()
        app.compose.onNode(hasText("Was ist neu") and hasClickAction()).assertIsDisplayed()
        app.screenshot("de-update-card")
        clickIcon("Schließen")
        app.compose.onNodeWithText("aktualisiert", substring = true).assertDoesNotExist()
    }

    private fun card(version: String) = app.compose.onNodeWithText("The app has been updated to version $version")

    private fun assertNoCard() {
        app.compose.onNodeWithText("Car policy").assertIsDisplayed()
        app.compose.onNodeWithText("The app has been updated", substring = true).assertDoesNotExist()
    }

    private fun openFromSettings(row: String) =
        app.compose.onNodeWithText(row).performScrollTo().performClick()

    private fun scrollTo(text: String) = app.compose.run {
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
        onNodeWithText(text)
    }

    private fun clickIcon(description: String) =
        app.compose.onNodeWithContentDescription(description).performClick()
}
