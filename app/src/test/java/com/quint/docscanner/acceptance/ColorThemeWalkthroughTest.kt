package com.quint.docscanner.acceptance

import android.content.Context
import android.util.TypedValue
import android.view.ContextThemeWrapper
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.ColorTheme
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboSplashScreen

/** The colour themes and the rows of the settings. */
@RunWith(AndroidJUnit4::class)
class ColorThemeWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aChosenTheme_appliesAtOnceAndIsKept() {
        app.openSampleArchive()
        assertBackground(0xFFFBF7EF)
        clickIcon(R.string.settings)
        app.assertSetting(R.string.color_theme, "Paper and ink")

        app.openSetting(R.string.color_theme)
        app.compose.onNode(option("Paper and ink")).assertIsSelected()
        app.compose.onNode(option("Plum")).performClick()
        // The settings stay open.
        app.compose.onNode(isDialog()).assertDoesNotExist()
        app.assertSetting(R.string.color_theme, "Plum")
        assertBackground(0xFFFCF8FA)

        clickIcon(R.string.back)
        app.restartApp()
        assertBackground(0xFFFCF8FA)
        assertEquals("Window behind the app", 0xFFFCF8FA.toInt(), windowBackground(app.compose.activity))

        clickIcon(R.string.settings)
        app.chooseSetting(R.string.color_theme, "Like the phone")
        assertBackground(dynamicLightColorScheme(app.compose.activity).background)
        app.assertSetting(R.string.color_theme, "Like the phone")
        app.chooseSetting(R.string.color_theme, "Paper and ink")
        assertBackground(0xFFFBF7EF)
    }

    @Test
    fun theStartWindow_hasTheBackgroundOfTheTheme() {
        assertStartWindows(paper = 0xFFFBF7EF, plum = 0xFFFCF8FA, phone = dynamicLightColorScheme(app.compose.activity).background)
    }

    @Test
    @Config(qualifiers = "+night")
    fun theStartWindow_hasTheBackgroundOfTheTheme_inDark() {
        assertStartWindows(paper = 0xFF14130F, plum = 0xFF151114, phone = dynamicDarkColorScheme(app.compose.activity).background)
    }

    @Test
    fun onANewPhone_theTransferredThemeIsHandedToAndroid() {
        clickIcon(R.string.settings)
        app.chooseSetting(R.string.color_theme, "Plum")
        // The transfer brings the app's data, but not what Android stored about the app.
        app.compose.activityRule.scenario.recreate()
        assertEquals(ColorTheme.PLUM.windowTheme, themeKnownToAndroid().splashScreenTheme)

        // Android ignores it as long as it does not count the activity as running, which can last until onCreate is over.
        app.compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        themeKnownToAndroid().setSplashScreenTheme(0)
        app.compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(ColorTheme.PLUM.windowTheme, themeKnownToAndroid().splashScreenTheme)
    }

    private fun themeKnownToAndroid() = app.compose.activity.splashScreen as RoboSplashScreen

    @Test
    fun theArchiveLocation_isChangedInTheSettings() {
        clickIcon(R.string.settings)
        app.compose.onNodeWithText("Archive").assertDoesNotExist()
        clickIcon(R.string.back)

        app.openSampleArchive()
        app.compose.onNode(hasContentDescription("Change archive location")).assertDoesNotExist()
        clickIcon(R.string.settings)
        val row = app.compose.onNode(hasText("Archive") and hasClickAction())
        app.assertSetting(R.string.archive, "Sample archive")
        row.assertIsEnabled()

        app.backupLocation.file("Letters").mkdir()
        app.archive.makeSlow()
        app.pickSampleArchive(R.string.archive)
        app.waitForSlowListing()
        row.assertIsNotEnabled()
        app.screenshot("settings-archive-loading")
        app.finishSlowListing()
        row.assertIsEnabled()

        app.pickDirectory(R.string.archive, app.backupLocation.uri)
        app.waitForText("Backup of my phone")
        row.assertTextEquals("Archive", "Backup of my phone")
        clickIcon(R.string.back)
        app.compose.onNodeWithText("Backup of my phone").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun theSettings_areInTheAgreedOrder() {
        app.openSampleArchive()
        clickIcon(R.string.settings)
        val titles = listOf("Archiv", "Backup", "Sprache", "Darstellung", "Farben", "Suche im Text", "Gelernte Absender", "Was ist neu")
        val tops = titles.map { app.compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        app.openSetting(R.string.color_theme)
        listOf("Papier und Tinte", "Pflaume", "Wie das Handy").forEach { app.compose.onNode(option(it)).assertIsDisplayed() }
        app.compose.onNodeWithText("Abbrechen").performClick()
        app.assertSetting(R.string.color_theme, "Papier und Tinte")
    }

    @Test
    fun tourInLight() = tour("light")

    @Test
    @Config(qualifiers = "+de-rDE-night")
    fun tourInDark() = tour("dark")

    /** Opens the screens and some dialogs in every theme, for looking at them. */
    private fun tour(appearance: String) {
        app.openSampleArchive()
        for (theme in ColorTheme.entries) {
            fun screenshot(name: String) = app.screenshot("theme-${theme.name.lowercase()}-$appearance-$name")
            clickIcon(R.string.settings)
            app.chooseSetting(R.string.color_theme, app.text(theme.label))
            app.compose.onNodeWithText(app.text(R.string.language)).performScrollTo()
            screenshot("settings")
            app.openSetting(R.string.color_theme)
            screenshot("options")
            click(R.string.cancel)
            clickIcon(R.string.back)
            screenshot("documents")
            app.openFilterSheet()
            screenshot("filters")
            click(R.string.kind)
            screenshot("kinds")
            click(R.string.cancel)
            app.closeFilterSheet()
            clickIcon(R.string.document_options, "Car policy.pdf")
            screenshot("menu")
            click(R.string.edit_details)
            screenshot("details")
            click(R.string.cancel)
            click(R.string.folders)
            screenshot("folders")
            clickIcon(R.string.new_folder)
            screenshot("new-folder")
            click(R.string.cancel)
            clickIcon(R.string.folder_options, "Insurance")
            click(R.string.change_color)
            screenshot("folder-colors")
            click(R.string.cancel)
            click(R.string.documents)
        }
    }

    private fun assertStartWindows(paper: Long, plum: Long, phone: Color) {
        assertEquals(Color(paper).toArgb(), startWindow(ColorTheme.PAPER))
        assertEquals(Color(plum).toArgb(), startWindow(ColorTheme.PLUM))
        assertEquals(phone.toArgb(), startWindow(ColorTheme.PHONE))
        // Until the app has run once, Android takes the theme from the manifest.
        val activity = app.compose.activity
        val manifestTheme = activity.packageManager.getActivityInfo(activity.componentName, 0).themeResource
        assertEquals(ColorTheme.PAPER.windowTheme, manifestTheme)
    }

    private fun startWindow(theme: ColorTheme): Int {
        val context = ContextThemeWrapper(app.compose.activity.applicationContext, theme.windowTheme)
        assertEquals(colorOf(context, android.R.attr.windowSplashScreenBackground), windowBackground(context))
        return windowBackground(context)
    }

    private fun windowBackground(context: Context): Int = colorOf(context, android.R.attr.windowBackground)

    private fun colorOf(context: Context, attribute: Int): Int {
        val value = TypedValue()
        assertTrue(context.theme.resolveAttribute(attribute, value, true))
        return value.data
    }

    private fun assertBackground(color: Long) = assertBackground(Color(color))

    private fun assertBackground(color: Color) = assertEquals(color.toArgb(), app.screenBackground())

    private fun click(id: Int) = app.compose.onNode(hasText(app.text(id)) and hasClickAction()).performClick()

    private fun clickIcon(description: Int, vararg args: Any) =
        app.compose.onNodeWithContentDescription(app.text(description, *args)).performClick()
}
