package com.quint.docscanner.acceptance

import android.R.attr.isLightTheme
import android.app.UiModeManager
import android.util.TypedValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class AppearanceWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun choosingDark_appliesAtOnceAndIsKept() {
        app.openSampleArchive()
        clickIcon(R.string.settings)
        app.assertSetting(R.string.appearance, "System")
        assertLight()
        app.screenshot("light-settings")

        app.openSetting(R.string.appearance)
        app.compose.onNode(option("System")).assertIsSelected()
        app.screenshot("light-appearance-options")
        app.compose.onNode(option("Dark")).performClick()
        app.deliverAppearanceChange()

        // The settings stay open. The new activity has only what was stored to go by.
        app.compose.onNodeWithText("Settings").assertIsDisplayed()
        app.assertSetting(R.string.appearance, "Dark")
        assertDark()
        app.screenshot("dark-settings")

        clickIcon(R.string.back)
        app.screenshot("dark-documents")
        app.compose.onNode(hasText("Folders") and hasClickAction()).performClick()
        app.screenshot("dark-folders")

        clickIcon(R.string.settings)
        app.chooseSetting(R.string.appearance, "System")
        app.deliverAppearanceChange()
        assertLight()
    }

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun onADarkPhone_theAppIsDarkUntilLightIsChosen() {
        app.waitForText("Richte dein Archiv ein")
        assertDark()
        clickIcon(R.string.settings)
        app.assertSetting(R.string.appearance, "System")
        app.screenshot("de-dark-settings")

        app.chooseSetting(R.string.appearance, "Hell")
        app.deliverAppearanceChange(phoneIsDark = true)
        app.assertSetting(R.string.appearance, "Hell")
        assertLight()
        app.screenshot("de-light-settings")
    }

    @Test
    fun onANewPhone_theTransferredChoiceIsHandedToAndroid() {
        app.waitForText("Set up your archive")
        clickIcon(R.string.settings)
        app.chooseSetting(R.string.appearance, "Dark")
        // The transfer brings the app's data, but not what Android stored about the app.
        app.compose.activity.getSystemService(UiModeManager::class.java)
            .setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO)
        app.compose.activityRule.scenario.recreate()

        app.deliverAppearanceChange()
        app.assertSetting(R.string.appearance, "Dark")
        assertDark()
    }

    private fun assertLight() = assertAppearance(light = true)

    private fun assertDark() = assertAppearance(light = false)

    /** Looks at the start window's theme, the system bars and what the app has drawn. */
    private fun assertAppearance(light: Boolean) {
        app.compose.waitForIdle()
        val activity = app.compose.activity
        val value = TypedValue()
        assertTrue(activity.theme.resolveAttribute(isLightTheme, value, true))
        assertEquals("Start window is light", light, value.data != 0)
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        assertEquals("Status bar has dark icons", light, bars.isAppearanceLightStatusBars)
        assertEquals("Screen is light", light, app.isScreenLight())
    }

    private fun clickIcon(description: Int) =
        app.compose.onNodeWithContentDescription(app.text(description)).performClick()
}
