package com.quint.docscanner

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.ui.theme.DocScannerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The page with a fixed changelog, because the real one has unreleased entries only between releases. */
@RunWith(AndroidJUnit4::class)
class WhatsNewScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun inEnglish_onlyTheAppsOwnTextsAreEnglish() {
        show("## Unreleased\n\n$ENTRIES\n$RELEASED")

        assertShown("These entries are only available in German.", "Not released yet", "1.0.0 · 3 Dec 2026")
        assertShown("Neu", "Etwas Neues", "Geändert", "Etwas anderes", "Behoben", "Ein Fehler")
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_everythingIsGerman() {
        show("## Unreleased\n\n$ENTRIES\n$RELEASED")

        assertShown("Was ist neu", "Noch nicht veröffentlicht", "1.0.0 · 3. Dez. 2026", "Neu", "Etwas Neues")
        composeRule.onNodeWithText("These entries are only available in German.").assertDoesNotExist()
    }

    @Test
    fun withoutUnreleasedEntries_theSectionIsNotShown() {
        show("## Unreleased\n\n$RELEASED")

        assertShown("1.0.0 · 3 Dec 2026")
        composeRule.onNodeWithText("Not released yet").assertDoesNotExist()
    }

    private fun show(changelog: String) = composeRule.setContent {
        DocScannerTheme { WhatsNewScreen(SnackbarHostState(), onClose = {}, versions = parseChangelog(changelog)) }
    }

    private fun assertShown(vararg texts: String) =
        texts.forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }

    private companion object {
        const val ENTRIES = "### Neu\n\n- Etwas Neues\n\n### Geändert\n\n- Etwas anderes\n"
        const val RELEASED = "## 1.0.0 - 2026-12-03\n\n### Behoben\n\n- Ein Fehler\n"
    }
}
