package com.quint.docscanner.acceptance

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The section "Gelernte Absender" of the settings. */
@RunWith(AndroidJUnit4::class)
class LearnedSendersWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aLearnedSender_isListedWithItsMarksAndCanBeDeleted() {
        app.openSampleArchive()
        clickIcon(R.string.settings)
        app.compose.onNodeWithText("Learned senders").performScrollTo().assertIsDisplayed()
        app.compose.onNodeWithText("None yet.", substring = true).performScrollTo().assertIsDisplayed()
        app.screenshot("learned-senders-empty")
        clickIcon(R.string.back)

        saveScan("Musterfunk", MUSTERFUNK_PAGE, fileName = "Phone bill")
        saveScan("Beispiel Shop", listOf("Rechnung", "www.beispielshop.example"))
        clickIcon(R.string.settings)
        app.compose.onNodeWithText("None yet.", substring = true).assertDoesNotExist()
        listOf("DE123456789", "DE89 3704 0044 0532 0130 00", "musterfunk.example", "beispielshop.example").forEach {
            app.compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
        assertTrue("In alphabetical order", topOf("Beispiel Shop") < topOf("Musterfunk"))
        app.compose.onNode(hasSetTextAction()).assertDoesNotExist()
        app.compose.onNode(hasText("Musterfunk") and hasClickAction()).assertDoesNotExist()
        app.screenshot("learned-senders")

        deleteIcon("Musterfunk").performScrollTo().performClick()
        app.compose.onNodeWithText("Delete learned sender?").assertIsDisplayed()
        app.screenshot("learned-senders-delete")
        app.compose.onNodeWithText("Cancel").performClick()
        app.compose.onNodeWithText("Musterfunk").assertExists()
        deleteIcon("Musterfunk").performScrollTo().performClick()
        app.compose.onNodeWithText("Delete").performClick()
        waitUntilGone("Musterfunk")
        app.compose.onNodeWithText("DE89 3704 0044 0532 0130 00").assertDoesNotExist()
        app.compose.onNodeWithText("beispielshop.example").assertExists()

        // The document still has the sender, so it is still offered, but no longer suggested.
        clickIcon(R.string.back)
        assertEquals("Musterfunk", app.document("Phone bill.pdf").sender)
        app.finishScan { MUSTERFUNK_PAGE }
        app.waitForText("Recognized automatically, please check")
        app.compose.onNodeWithText("Sender").assertTextContains("Musterfunk Service")
        app.compose.onNodeWithText("Sender").performTextReplacement("must")
        app.screenshot("learned-senders-after-deleting")
        app.compose.onNodeWithText("Musterfunk").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_longNamesAndManyMarksFit() {
        app.openSampleArchive()
        clickIcon(R.string.settings)
        app.compose.onNodeWithText("Noch keine.", substring = true).performScrollTo()
        app.screenshot("learned-senders-empty-german")
        clickIcon(R.string.back)

        val longName = "Bundesversicherungsanstalt für Musterangelegenheiten, Regionaldirektion Beispielstadt-Nord"
        saveScan("Musterfunk", MUSTERFUNK_PAGE)
        saveScan("Ärztehaus am Musterplatz", listOf("Rechnung", "www.aerztehaus-musterplatz.example"))
        saveScan(
            longName,
            listOf(
                "Bescheid", "service@regionaldirektion-beispielstadt-nord.bundesversicherungsanstalt-muster.example",
                "IBAN DE02 1203 0000 0000 2020 51", "IBAN DE89 3704 0044 0532 0130 00", "USt-IdNr. DE987654321"
            ),
            fileName = "Bescheid"
        )
        clickIcon(R.string.settings)
        app.compose.onNodeWithText("Version", substring = true).performScrollTo()
        app.screenshot("learned-senders-german")
        assertTrue(topOf("Ärztehaus am Musterplatz") < topOf(longName) && topOf(longName) < topOf("Musterfunk"))

        app.compose.onNodeWithText("Dunkel").performScrollTo().performClick()
        app.deliverAppearanceChange()
        app.waitForText("Musterfunk")
        app.compose.onNodeWithText("Version", substring = true).performScrollTo()
        app.screenshot("learned-senders-german-dark")
        deleteIcon(longName).performScrollTo().performClick()
        app.compose.onNodeWithText("Gelernten Absender löschen?").assertIsDisplayed()
        app.screenshot("learned-senders-delete-german-dark")
        app.compose.onNodeWithText("Löschen").performClick()
        waitUntilGone(longName)
    }

    private fun saveScan(sender: String, page: List<String>, fileName: String = sender) {
        app.finishScan { page }
        app.waitForText(app.text(R.string.sender))
        app.compose.onNodeWithText(app.text(R.string.sender)).performTextReplacement(sender)
        app.compose.onNodeWithText(app.text(R.string.pdf_name)).performScrollTo().performTextReplacement(fileName)
        app.compose.onNodeWithText(app.text(R.string.save)).performClick()
        app.waitForText(app.text(R.string.document_saved, "$fileName.pdf"))
        // Until the message is gone, which would cover part of the settings.
        app.compose.mainClock.advanceTimeBy(5_000)
    }

    private fun deleteIcon(sender: String) =
        app.compose.onNodeWithContentDescription(app.text(R.string.learned_sender_delete, sender))

    private fun clickIcon(@StringRes description: Int) =
        app.compose.onNodeWithContentDescription(app.text(description)).performClick()

    private fun topOf(text: String) = app.compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    private fun waitUntilGone(text: String) = app.compose.waitUntil(10_000) {
        app.compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
    }

    private companion object {
        val MUSTERFUNK_PAGE = listOf(
            "Musterfunk Service GmbH", "Rechnung Nr. 4711", "www.musterfunk.example",
            "USt-IdNr. DE123456789", "IBAN DE89 3704 0044 0532 0130 00"
        )
    }
}
