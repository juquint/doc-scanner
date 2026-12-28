package com.quint.docscanner.acceptance

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.LearnedSenderEntity
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The selection below the fields for kind and sender, with more entries than fit. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "+de-rDE")
class DetailSelectionWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun typingAfterAScan_showsTheFirstMatches() {
        openArchiveWithManySenders()
        app.finishScan()
        app.waitForField(app.text(R.string.sender))

        assertTypingShowsTheFirstMatches("scan")
    }

    @Test
    fun typingInEditDetails_showsTheFirstMatches() {
        openArchiveWithManySenders()
        app.openDocumentMenu("Car policy")
        app.compose.onNodeWithText(app.text(R.string.edit_details)).performClick()

        assertTypingShowsTheFirstMatches("edit")
    }

    private fun assertTypingShowsTheFirstMatches(place: String) {
        scrollToLastAndType(R.string.kind, last = "Vertrag", typed = "e")
        app.screenshot("selection-$place-kind")
        entry("Abrechnung").assertIsDisplayed()
        entry("Abrechnung").performClick()

        scrollToLastAndType(R.string.sender, last = "Musterfirma 50", typed = "muster")
        app.screenshot("selection-$place-sender")
        entry("Musterfirma 01").assertIsDisplayed()

        // Each further input starts at the top again, even if it matches the same entries.
        entry("Musterfirma 50").performScrollTo()
        entry("Musterfirma 01").assertIsNotDisplayed()
        inputOf(R.string.sender).performTextReplacement("musterf")
        entry("Musterfirma 01").assertIsDisplayed()
    }

    private fun scrollToLastAndType(@StringRes label: Int, last: String, typed: String) {
        inputOf(label).performScrollTo().performClick()
        entry(last).performScrollTo().assertIsDisplayed()
        inputOf(label).performTextReplacement(typed)
    }

    private fun inputOf(@StringRes label: Int) = app.compose.onNode(field(app.text(label)) and hasSetTextAction())

    private fun entry(text: String) =
        app.compose.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(isPopup()))

    private fun openArchiveWithManySenders() {
        val senders = ArchiveDatabase.getInstance(RuntimeEnvironment.getApplication()).learnedSenderDao()
        runBlocking {
            senders.insert(LearnedSenderEntity(name = "Beispiel Shop"))
            (1..50).forEach { senders.insert(LearnedSenderEntity(name = "Musterfirma %02d".format(it))) }
        }
        app.openSampleArchive()
    }
}
