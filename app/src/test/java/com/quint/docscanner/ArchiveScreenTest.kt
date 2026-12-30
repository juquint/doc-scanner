package com.quint.docscanner

import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.viewer.PdfContent
import com.quint.docscanner.acceptance.field
import com.quint.docscanner.acceptance.option
import com.quint.docscanner.backup.BackupStatus
import com.quint.docscanner.backup.OtherBackup
import com.quint.docscanner.backup.OutstandingChange
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.LearnedSender
import com.quint.docscanner.recognition.RecognizedDocument
import com.quint.docscanner.recognition.SenderMark
import com.quint.docscanner.recognition.SenderMarkType
import com.quint.docscanner.ui.theme.DocScannerTheme
import com.quint.docscanner.ui.theme.PaperLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class ArchiveScreenTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<TestActivity>()

    @Test
    fun emptyArchive_promptsForRootDirectory() {
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(state = ArchiveUiState(isLoading = false))
            }
        }

        composeRule.onNodeWithText("Set up your archive").assertIsDisplayed()
        composeRule.onNodeWithText("Choose archive directory").assertIsDisplayed()
        composeRule.onNodeWithText(
            "DocScanner scans your papers, imports PDFs you already have, files them all in your folders and helps you find them again quickly."
        ).assertIsDisplayed()
    }

    @Test
    fun untilItIsKnownWhetherThereIsAnArchive_thePageIsEmpty() {
        var state by mutableStateOf(ArchiveUiState(isFindingArchive = true))
        composeRule.setContent { DocScannerTheme { TestArchiveScreen(state = state) } }
        composeRule.onAllNodes(hasText("", substring = true)).assertCountEquals(0)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        assertEquals(PaperLight.background, pixels[pixels.width / 2, pixels.height / 2])

        state = ArchiveUiState(isLoading = false)
        composeRule.onNodeWithText("Set up your archive").assertIsDisplayed()
    }

    @Test
    fun pendingScan_showsSuggestedNameAndSubmitsEditedName() {
        var submittedName: String? = null
        val state = populatedState().copy(
            pendingScanUri = Uri.parse("content://scanner/new-document"),
            scannedAt = scanTime
        )

        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = state,
                    onSavePendingScan = { name, _, _ -> submittedName = name }
                )
            }
        }

        composeRule.onNodeWithText("Name scanned document").assertIsDisplayed()
        composeRule.onNodeWithText("PDF name")
            .assertTextContains("2026-08-30_123456_document.pdf")
            .performTextReplacement("Car insurance 2026")
        composeRule.onNodeWithText("Save").performClick()

        assertEquals("Car insurance 2026", submittedName)
    }

    @Test
    fun recognisedDate_isAddedToTheOpenDialogAndSaved() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Recognizing date…").assertIsDisplayed()

        dialog.recognise(LocalDate.of(2026, 8, 20))
        composeRule.onNodeWithText("20 Aug 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf(LocalDate.of(2026, 8, 20)), dialog.savedDates)
    }

    @Test
    fun withoutARecognisedDate_theDateStaysEmpty() {
        val dialog = openScanDialog()

        dialog.recognise(null)
        composeRule.onNodeWithText("Set document date").assertIsDisplayed()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf(null), dialog.savedDates)
    }

    @Test
    fun pickedDate_isNotOverwrittenByTheRecognisedOne() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Recognizing date…").performClick()
        // The picker opens on today.
        composeRule.onNodeWithText("OK").performClick()

        dialog.recognise(LocalDate.of(2020, 8, 20))
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf(LocalDate.now()), dialog.savedDates)
    }

    @Test
    fun clearedDate_isNotOverwrittenByTheRecognisedOne() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Recognizing date…").performClick()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithText("No date").performClick()

        dialog.recognise(LocalDate.of(2020, 8, 20))
        composeRule.onNodeWithText("Set document date").assertIsDisplayed()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf(null), dialog.savedDates)
    }

    @Test
    fun suggestedName_replacesTheScanTimeAndIsSaved() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("2026-08-30_123456_document.pdf").assertIsDisplayed()
        composeRule.onNodeWithText("Recognizing name…").assertIsDisplayed()

        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNodeWithText("Recognizing name…").assertDoesNotExist()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("2026-08-20 Invoice Stadtwerke Berlin"), dialog.savedNames)
    }

    @Test
    fun savingBeforeTheSuggestion_usesTheScanTime() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("2026-08-30_123456_document.pdf"), dialog.savedNames)
    }

    @Test
    fun typedName_isNotOverwrittenByTheSuggestion() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("PDF name").performTextReplacement("Mine")
        composeRule.onNodeWithText("Recognizing name…").assertDoesNotExist()

        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung")
        composeRule.onNodeWithText("No date").performClick()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("Mine"), dialog.savedNames)
    }

    @Test
    fun suggestedName_followsTheDateInTheDialog() {
        val dialog = openScanDialog()
        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung")
        composeRule.onNodeWithText("No date").performClick()
        composeRule.onNodeWithText("PDF name").assertTextContains("Invoice")

        composeRule.onNodeWithText("Set document date").performClick()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithText("${LocalDate.now()} Invoice").assertIsDisplayed()
    }

    @Test
    fun withNothingRecognised_aPickedDateNamesTheDocument() {
        val dialog = openScanDialog()
        dialog.recognise(null)
        composeRule.onNodeWithText("Set document date").performClick()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithText("${LocalDate.now()} Document").assertIsDisplayed()

        composeRule.onNodeWithText("No date").performClick()
        composeRule.onNodeWithText("2026-08-30_123456_document.pdf").assertIsDisplayed()
    }

    @Test
    fun recognisedKindAndSender_fillTheirFieldsAndAreSaved() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Recognizing kind…").assertIsDisplayed()
        composeRule.onNodeWithText("Recognizing sender…").assertIsDisplayed()

        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNode(field("Kind")).assertTextContains("Invoice")
        composeRule.onNode(field("Sender")).assertTextContains("Stadtwerke Berlin")
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(
            listOf(DocumentDetails(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")),
            dialog.savedDetails
        )
    }

    @Test
    fun changedOrClearedFields_areNotOverwrittenByTheRecognisedOnes() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Recognizing kind…").performTextInput("x")
        composeRule.onNode(field("Kind")).performTextClearance()
        composeRule.onNodeWithText("Recognizing sender…").performTextInput("Vodafone")

        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNode(field("Kind")).assertTextEquals("Kind", "")
        composeRule.onNode(field("Sender")).assertTextContains("Vodafone")
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Vodafone")
    }

    @Test
    fun suggestedName_followsKindAndSender() {
        val dialog = openScanDialog()
        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")

        composeRule.onNode(field("Kind")).performTextReplacement("Zahlung / Mahnung")
        composeRule.onNode(field("Sender")).performTextReplacement("Müller: Partner ")
        composeRule.onNodeWithText("PDF name")
            .assertTextContains("2026-08-20 Zahlung-Mahnung Müller-Partner")
        composeRule.onNodeWithText("Save").performClick()
        // The fields are stored as entered, only the name leaves characters out.
        assertEquals(
            listOf(DocumentDetails(LocalDate.of(2026, 8, 20), "Zahlung / Mahnung", "Müller: Partner")),
            dialog.savedDetails
        )

        composeRule.onNode(field("Kind")).performTextClearance()
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Müller-Partner")
        composeRule.onNode(field("Sender")).performTextReplacement(" ")
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Document")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(DocumentDetails(LocalDate.of(2026, 8, 20)), dialog.savedDetails.last())
    }

    @Test
    fun ownName_staysWhenAFieldChangesUntilItIsReset() {
        val dialog = openScanDialog()
        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNodeWithText("Reset name").assertDoesNotExist()

        composeRule.onNodeWithText("PDF name").performTextReplacement("Mine")
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        composeRule.onNodeWithText("PDF name").assertTextContains("Mine")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(listOf("Mine"), dialog.savedNames)
        assertEquals("Vodafone", dialog.savedDetails.single().sender)

        composeRule.onNodeWithText("Reset name").performScrollTo().performClick()
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Invoice Vodafone")
        composeRule.onNodeWithText("Reset name").assertDoesNotExist()
        composeRule.onNode(field("Kind")).performTextClearance()
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Vodafone")
    }

    @Test
    fun renamingADocument_offersOnlyTheName() {
        val document = ArchiveDocument("Policy.pdf", Uri.parse("content://archive/policy"), 1L)
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    populatedState().copy(documentBeingRenamed = document, suggestedDocumentName = document.name)
                )
            }
        }

        composeRule.onNodeWithText("PDF name").performTextReplacement("Mine")
        listOf("Kind", "Sender").forEach { composeRule.onNode(field(it)).assertDoesNotExist() }
        listOf("Reset name", "Set document date").forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
    }

    private class ScanDialog(initial: ArchiveUiState) {
        var state by mutableStateOf(initial)
        var cancelled = 0
        val savedNames = mutableListOf<String>()
        val savedDetails = mutableListOf<DocumentDetails>()
        val savedDates get() = savedDetails.map { it.date }

        fun recognise(
            date: LocalDate?,
            kind: String? = null,
            sender: String? = null,
            marks: List<SenderMark> = emptyList()
        ) {
            state = state.copy(
                recognizedDocument = RecognizedDocument(date, kind, sender, marks),
                isRecognizing = false
            )
        }
    }

    @Test
    fun kindField_offersTheFixedListAndTheKindsInTheArchive() {
        openScanDialog(filed("a", kind = "Übergabeprotokoll"), filed("b", kind = "Rechnung"), filed("c", kind = null))

        composeRule.onNodeWithText("Recognizing kind…").performClick()

        val kinds = offered()
        assertEquals(listOf("Account statement", "Certificate", "Contract"), kinds.take(3))
        // As in a dictionary, so not after Z.
        assertEquals(listOf("Termination notice", "Übergabeprotokoll", "Utility bill"), kinds.slice(25..27))
        assertEquals(29, kinds.size)
        assertEquals(kinds.distinct(), kinds)
    }

    @Test
    fun senderField_offersTheSendersInTheArchiveAlphabetically() {
        openScanDialog(
            filed("a", sender = "Vodafone"), filed("b", sender = "apotheke am Markt"),
            filed("c", sender = "Ärztehaus Nord"), filed("d", sender = "Vodafone"),
            filed("e", sender = "vodafone"), filed("f", sender = "Bauamt"), filed("g", sender = null)
        )

        composeRule.onNodeWithText("Recognizing sender…").performClick()

        assertEquals(listOf("apotheke am Markt", "Ärztehaus Nord", "Bauamt", "Vodafone"), offered())
    }

    @Test
    fun selection_narrowsDownWhileTypingAndFillsTheField() {
        val dialog = openScanDialog(
            filed("a", sender = "Stadtwerke Berlin"), filed("b", sender = "Vodafone"), filed("c", sender = "Stadt Bonn")
        )
        dialog.recognise(LocalDate.of(2026, 8, 20), sender = "Vodafone")

        // Opened on a filled field, it still shows what else there is.
        composeRule.onNode(field("Sender")).performClick()
        assertEquals(listOf("Stadt Bonn", "Stadtwerke Berlin", "Vodafone"), offered())
        composeRule.onNode(field("Sender")).performTextReplacement(" STADT")
        assertEquals(listOf("Stadt Bonn", "Stadtwerke Berlin"), offered())
        composeRule.onNode(field("Sender")).performTextReplacement("berlin")
        assertEquals(listOf("Stadtwerke Berlin"), offered())

        // Nothing left to choose, so the list does not cover the fields below.
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        assertEquals(emptyList<String>(), offered())

        composeRule.onNode(field("Sender")).performTextReplacement("berlin")
        composeRule.onNode(hasText("Stadtwerke Berlin") and hasAnyAncestor(isPopup())).performClick()
        assertEquals(emptyList<String>(), offered())
        composeRule.onNode(field("Sender")).assertTextContains("Stadtwerke Berlin")
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Stadtwerke Berlin")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals("Stadtwerke Berlin", dialog.savedDetails.single().sender)
    }

    @Test
    fun selection_closesWhenAnotherFieldGetsTheFocus() {
        openScanDialog(filed("a", sender = "Vodafone"))
        composeRule.onNodeWithText("Recognizing sender…").performClick()
        assertEquals(listOf("Vodafone"), offered())

        composeRule.onNodeWithText("PDF name").performTextReplacement("Mine")

        assertEquals(emptyList<String>(), offered())
    }

    @Test
    fun back_closesTheSelectionBeforeItAsksToDiscard() {
        val dialog = openScanDialog(filed("a", sender = "Vodafone"))
        composeRule.onNodeWithText("Recognizing sender…").performClick()
        assertEquals(listOf("Vodafone"), offered())

        Espresso.pressBack()
        assertEquals(emptyList<String>(), offered())
        assertEquals(0, dialog.cancelled)

        Espresso.pressBack()
        composeRule.onNodeWithText("Discard scan?").assertIsDisplayed()
        assertEquals(0, dialog.cancelled)
    }

    @Test
    fun input_takesTheSpellingOfAnEntry() {
        val dialog = openScanDialog(filed("a", kind = "Spendenbrief", sender = "Vodafone"))

        // The same for what was recognised, or both spellings would end up in the archive.
        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "VODAFONE")
        composeRule.onNode(field("Sender")).assertTextContains("Vodafone")

        dialog.recognise(LocalDate.of(2026, 8, 20), "Mahnung", "Shop")
        composeRule.onNode(field("Kind")).performTextReplacement(" spendenBRIEF ")
        composeRule.onNode(field("Sender")).performTextReplacement(" vodafone")
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Spendenbrief Vodafone")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNode(field("Kind")).performTextReplacement("rechnung")
        composeRule.onNode(field("Sender")).performTextReplacement("vodafone Shop")
        composeRule.onNodeWithText("Save").performClick()

        val date = LocalDate.of(2026, 8, 20)
        assertEquals(
            listOf(
                DocumentDetails(date, "Spendenbrief", "Vodafone"),
                DocumentDetails(date, "Rechnung", "vodafone Shop")
            ),
            dialog.savedDetails
        )
    }

    @Test
    fun changingOnlyTheCaseOfWhatTheFieldShowed_counts() {
        val dialog = openScanDialog(
            filed("a", kind = "spendenbrief", sender = "vodafone"), filed("b", kind = "spendenbrief", sender = "vodafone")
        )
        dialog.recognise(LocalDate.of(2026, 8, 20), "SPENDENBRIEF", "VODAFONE")
        composeRule.onNode(field("Kind")).assertTextContains("spendenbrief")
        composeRule.onNode(field("Sender")).assertTextContains("vodafone")

        // What was typed in between does not matter.
        listOf("", "Vod", "Vodafone").forEach { composeRule.onNode(field("Sender")).performTextReplacement(it) }
        listOf("", "Spenden", "Spendenbrief").forEach { composeRule.onNode(field("Kind")).performTextReplacement(it) }
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Spendenbrief Vodafone")
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(
            DocumentDetails(LocalDate.of(2026, 8, 20), "Spendenbrief", "Vodafone"),
            dialog.savedDetails.single()
        )
    }

    @Test
    fun aNewScan_startsWithoutWhatWasTypedForTheLastOne() {
        val dialog = openScanDialog(filed("a", kind = "Spendenbrief", sender = "Vodafone"))
        dialog.recognise(null, "Spendenbrief", "Vodafone")
        composeRule.onNode(field("Kind")).performTextReplacement("SPENDENBRIEF")
        composeRule.onNode(field("Sender")).performTextReplacement("VODAFONE")

        dialog.state = dialog.state.copy(pendingScanUri = Uri.parse("content://scanner/next-document"))
        composeRule.onNode(field("Kind")).assertTextContains("Spendenbrief")
        composeRule.onNode(field("Sender")).assertTextContains("Vodafone")

        // Typed into fields that show nothing yet, so it corrects nothing.
        dialog.recognise(null)
        composeRule.onNode(field("Kind")).performTextReplacement("SPENDENBRIEF")
        composeRule.onNode(field("Sender")).performTextReplacement("VODAFONE")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(DocumentDetails(null, "Spendenbrief", "Vodafone"), dialog.savedDetails.single())
    }

    @Test
    fun afterAndroidEndedTheApp_theNextScanShowsNothingTypedForTheLastOne() {
        val app = restorableScreen(scan("first", RecognizedDocument(LocalDate.of(2026, 7, 14), "Rechnung", "Musterfunk")))
        composeRule.onNodeWithText("No date").performClick()
        composeRule.onNode(field("Kind")).performTextReplacement("Mahnung")
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        composeRule.onNodeWithText("PDF name").performTextReplacement("My own name")

        app.endAndRestart()
        app.state = scan("next", RecognizedDocument(LocalDate.of(2026, 3, 12), "Vertrag", "Stadtwerke"))

        composeRule.onNodeWithText("12 Mar 2026").assertIsDisplayed()
        composeRule.onNode(field("Kind")).assertTextContains("Contract")
        composeRule.onNode(field("Sender")).assertTextContains("Stadtwerke")
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-03-12 Contract Stadtwerke")
    }

    @Test
    fun afterAndroidEndedTheApp_theLastSuggestionDoesNotCountAsSeenForTheNextScan() {
        val app = restorableScreen(scan("first", RecognizedDocument(sender = "Musterfunk")))
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")

        app.endAndRestart()
        app.state = scan("next").copy(isRecognizing = true)
        composeRule.onNode(hasSetTextAction() and hasText("sender", substring = true, ignoreCase = true))
            .performTextReplacement("Stadtwerke")
        app.state = scan("next", RecognizedDocument(sender = "STADTWERKE"))
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf(false), app.suggestionsSeen)
    }

    @Test
    fun afterAndroidEndedTheApp_theDatePickerOfTheLastScanIsGone() {
        val app = restorableScreen(scan("first", RecognizedDocument(LocalDate.of(2026, 7, 14))))
        composeRule.onNodeWithText("14 Jul 2026").performClick()
        composeRule.onNodeWithText("July 20, 2026", substring = true).performClick()

        app.endAndRestart()
        app.state = scan("next", RecognizedDocument(LocalDate.of(2026, 3, 12)))

        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("12 Mar 2026").performClick()
        composeRule.onNodeWithText("March 2026").assertIsDisplayed()
    }

    @Test
    fun afterAndroidEndedTheApp_renamingAnotherDocumentStartsWithItsName() {
        val app = restorableScreen(renaming("first"))
        composeRule.onNodeWithText("PDF name").performTextReplacement("My own name")

        app.endAndRestart()
        app.state = renaming("next")

        composeRule.onNodeWithText("PDF name").assertTextContains("next.pdf")
    }

    @Test
    fun afterAndroidEndedTheApp_editingAnotherDocumentShowsWhatIsStoredForIt() {
        val app = restorableScreen(
            editing(filed("first", "Rechnung", "Musterfunk").copy(documentDate = LocalDate.of(2026, 7, 14)))
        )
        composeRule.onNode(field("Kind")).performTextReplacement("Mahnung")
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        composeRule.onNodeWithText("14 Jul 2026").performClick()

        app.endAndRestart()
        app.state = editing(filed("next", "Vertrag", "Stadtwerke").copy(documentDate = LocalDate.of(2026, 3, 12)))

        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(
            listOf(DocumentDetails(LocalDate.of(2026, 3, 12), "Vertrag", "Stadtwerke")),
            app.editedDetails
        )
    }

    @Test
    fun rotating_keepsWhatWasTypedForAScan() {
        val app = restorableScreen(scan("first", RecognizedDocument(LocalDate.of(2026, 7, 14), "Rechnung", "Musterfunk")))
        composeRule.onNodeWithText("No date").performClick()
        composeRule.onNode(field("Kind")).performTextReplacement("Mahnung")
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        composeRule.onNodeWithText("PDF name").performTextReplacement("My own name")
        composeRule.onNodeWithText("Set document date").performClick()

        app.rotate()

        composeRule.onNodeWithText("OK").assertIsDisplayed()
        composeRule.onNode(hasText("Cancel") and hasAnyAncestor(isDialog()) and hasAnySibling(hasText("OK")))
            .performClick()
        composeRule.onNodeWithText("Set document date").assertIsDisplayed()
        composeRule.onNode(field("Kind")).assertTextContains("Mahnung")
        composeRule.onNode(field("Sender")).assertTextContains("Vodafone")
        composeRule.onNodeWithText("PDF name").assertTextContains("My own name")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(listOf(true), app.suggestionsSeen)
    }

    @Test
    fun rotating_keepsWhatWasTypedWhileRenamingAndEditing() {
        val app = restorableScreen(renaming("first"))
        composeRule.onNodeWithText("PDF name").performTextReplacement("My own name")
        app.rotate()
        composeRule.onNodeWithText("PDF name").assertTextContains("My own name")

        app.state = editing(filed("first", "Rechnung", "Musterfunk").copy(documentDate = LocalDate.of(2026, 7, 14)))
        composeRule.onNodeWithText("Clear document date").performClick()
        composeRule.onNode(field("Kind")).performTextReplacement("Mahnung")
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        app.rotate()
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(listOf(DocumentDetails(null, "Mahnung", "Vodafone")), app.editedDetails)
    }

    private fun scan(name: String, recognized: RecognizedDocument = RecognizedDocument()) = populatedState().copy(
        pendingScanUri = Uri.parse("content://scanner/$name"),
        scannedAt = scanTime,
        recognizedDocument = recognized
    )

    private fun renaming(name: String) =
        populatedState().copy(documentBeingRenamed = filed(name), suggestedDocumentName = "$name.pdf")

    private fun editing(document: ArchiveDocument) = populatedState().copy(documentBeingEdited = document)

    private fun restorableScreen(initialState: ArchiveUiState) = RestorableScreen().apply { show(initialState) }

    /** The screen with what Android saves of it. What the view model keeps itself is not part of that. */
    private inner class RestorableScreen {
        private val tester = StateRestorationTester(composeRule)
        private var stateAtStart = ArchiveUiState()
        private lateinit var shown: MutableState<ArchiveUiState>
        val suggestionsSeen = mutableListOf<Boolean>()
        val editedDetails = mutableListOf<DocumentDetails>()

        var state: ArchiveUiState
            get() = shown.value
            set(value) {
                shown.value = value
            }

        fun show(initialState: ArchiveUiState) {
            stateAtStart = initialState
            tester.setContent {
                shown = remember { mutableStateOf(stateAtStart) }
                DocScannerTheme {
                    TestArchiveScreen(
                        state = shown.value,
                        onSavePendingScan = { _, _, seen -> suggestionsSeen += seen },
                        onUpdateDocumentDetails = { editedDetails += it }
                    )
                }
            }
        }

        /** Android ends the process in the background. The view model starts anew, without any dialog. */
        fun endAndRestart() = restore(populatedState())

        fun rotate() = restore(state)

        private fun restore(newState: ArchiveUiState) {
            stateAtStart = newState
            tester.emulateSavedInstanceStateRestore()
        }
    }

    @Test
    fun whatWasTypedBeforeTheResult_correctsNothing() {
        val dialog = openScanDialog(filed("a", kind = "Spendenbrief", sender = "Vodafone"))
        composeRule.onNodeWithText("Recognizing kind…").performTextReplacement("spendenbrief")
        composeRule.onNodeWithText("Recognizing sender…").performTextReplacement("vodafone")

        dialog.recognise(null, "Spendenbrief", "VODAFONE")
        // Changed again, now that there is a result. The fields never showed it.
        composeRule.onNode(field("Kind")).performTextReplacement("SPENDENBRIEF")
        composeRule.onNode(field("Sender")).performTextReplacement("VODAFONE")
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(DocumentDetails(null, "Spendenbrief", "Vodafone"), dialog.savedDetails.single())
    }

    @Test
    fun senderHint_saysWhereTheSuggestionComesFromUntilTheFieldIsChanged() {
        val dialog = openScanDialog()
        val byDomain = "Learned, recognized by musterfunk.de"
        val byApp = "Recognized automatically, please check"
        dialog.state = dialog.state.copy(
            learnedSenders = listOf(LearnedSender(1, "Musterfunk Mobil", listOf(domain, iban)))
        )

        dialog.recognise(null, sender = "Shop", marks = listOf(iban, domain))
        composeRule.onNode(field("Sender")).assertTextContains("Musterfunk Mobil")
        composeRule.onNodeWithText("Learned, recognized by DE89 3704 0044 0532 0130 00").assertIsDisplayed()

        dialog.recognise(null, sender = "Shop", marks = listOf(domain))
        composeRule.onNodeWithText(byDomain).assertIsDisplayed()
        composeRule.onNodeWithText(byApp).assertDoesNotExist()

        dialog.recognise(null, kind = "Rechnung", sender = "Shop")
        composeRule.onNode(field("Sender")).assertTextContains("Shop")
        composeRule.onNodeWithText(byApp).assertIsDisplayed()

        dialog.recognise(null, kind = "Rechnung")
        composeRule.onNodeWithText(byApp).assertDoesNotExist()

        dialog.recognise(null, sender = "Shop")
        composeRule.onNode(field("Sender")).performTextReplacement("Shop 2")
        composeRule.onNodeWithText(byApp).assertDoesNotExist()
        composeRule.onNode(field("Sender")).performTextClearance()
        composeRule.onNodeWithText(byApp).assertDoesNotExist()
    }

    @Test
    fun senderField_offersLearnedSendersNoDocumentHas() {
        val dialog = openScanDialog(filed("a", sender = "Vodafone"))
        dialog.state = dialog.state.copy(
            learnedSenders = listOf(LearnedSender(1, "Musterfunk", listOf(domain)), LearnedSender(2, "VODAFONE", listOf(iban)))
        )

        composeRule.onNodeWithText("Recognizing sender…").performClick()

        // Their spelling counts, not the one of the document.
        assertEquals(listOf("Musterfunk", "VODAFONE"), offered())
    }

    @Test
    fun editingDetails_canChangeTheSpellingOnlyThisDocumentHas() {
        val edited = filed("a", kind = "spendenbrief", sender = "vodafone")
        val saved = mutableListOf<DocumentDetails>()
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    populatedState().copy(
                        documents = listOf(edited, filed("b", sender = "Musterfunk")),
                        // Learned when this document was scanned.
                        learnedSenders = listOf(LearnedSender(1, "vodafone", listOf(domain))),
                        documentBeingEdited = edited
                    ),
                    onUpdateDocumentDetails = { saved += it }
                )
            }
        }

        composeRule.onNode(field("Kind")).performTextReplacement("Spendenbrief")
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNode(field("Sender")).performTextReplacement("MUSTERfunk")
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("Spendenbrief", "Spendenbrief"), saved.map { it.kind })
        assertEquals(listOf("Vodafone", "Musterfunk"), saved.map { it.sender })
    }

    @Test
    fun editingDetails_keepsTheSpellingOfWhatWasNotTouched() {
        val edited = filed("a", kind = "Spendenbrief", sender = "Vodafone")
        val saved = mutableListOf<DocumentDetails>()
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    populatedState().copy(
                        documents = listOf(filed("b", kind = "spendenbrief", sender = "VODAFONE"), edited),
                        learnedSenders = listOf(LearnedSender(1, "vodafone", listOf(domain))),
                        documentBeingEdited = edited
                    ),
                    onUpdateDocumentDetails = { saved += it }
                )
            }
        }

        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNode(field("Sender")).performTextReplacement("Musterfunk")
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNode(field("Kind")).performTextReplacement("Rechnung")
        composeRule.onNode(field("Sender")).performTextReplacement("Vodafone")
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("Spendenbrief", "Spendenbrief", "Rechnung"), saved.map { it.kind })
        assertEquals(listOf("Vodafone", "Musterfunk", "Vodafone"), saved.map { it.sender })
    }

    private val scanTime = LocalDateTime.of(2026, 8, 30, 12, 34, 56)
    private val domain = SenderMark(SenderMarkType.DOMAIN, "musterfunk.de")
    private val iban = SenderMark(SenderMarkType.IBAN, "DE89370400440532013000")

    /** What the open selection lists, from top to bottom. */
    private fun offered(): List<String> = composeRule
        .onAllNodes(hasAnyAncestor(isPopup()) and hasClickAction())
        .fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.Text].single().text }

    private fun filed(name: String, kind: String? = null, sender: String? = null) = ArchiveDocument(
        "$name.pdf", Uri.parse("content://archive/$name"), 1L, "Insurance", kind = kind, sender = sender
    )

    private fun openScanDialog(vararg documents: ArchiveDocument): ScanDialog {
        val dialog = ScanDialog(
            populatedState().copy(
                documents = documents.toList(),
                pendingScanUri = Uri.parse("content://scanner/new-document"),
                scannedAt = scanTime,
                isRecognizing = true
            )
        )
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = dialog.state,
                    onCancelPendingScan = { dialog.cancelled++ },
                    onSavePendingScan = { name, details, _ ->
                        dialog.savedNames += name
                        dialog.savedDetails += details
                    }
                )
            }
        }
        return dialog
    }

    @Test
    fun blankDocumentName_disablesSave() {
        val state = populatedState().copy(
            pendingScanUri = Uri.parse("content://scanner/new-document"),
            scannedAt = scanTime
        )
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(state = state)
            }
        }

        composeRule.onNodeWithText("PDF name").performTextClearance()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun renameAction_targetsTheCorrectDocument() {
        val document = ArchiveDocument(
            name = "Policy.pdf",
            uri = Uri.parse("content://archive/policy"),
            lastModified = 1L
        )
        var selectedDocument: ArchiveDocument? = null
        val state = populatedState().copy(documents = listOf(document))

        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = state,
                    onBeginRename = { selectedDocument = it }
                )
            }
        }

        composeRule.onNodeWithContentDescription("More options for Policy.pdf").performClick()
        composeRule.onNodeWithText("Rename").performClick()

        assertSame(document, selectedDocument)
    }

    @Test
    fun deleteAction_targetsTheCorrectDocument() {
        val document = ArchiveDocument(
            name = "Policy.pdf",
            uri = Uri.parse("content://archive/policy"),
            lastModified = 1L
        )
        var selectedDocument: ArchiveDocument? = null
        val state = populatedState().copy(documents = listOf(document))

        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = state,
                    onRequestDelete = { selectedDocument = it }
                )
            }
        }

        composeRule.onNodeWithContentDescription("More options for Policy.pdf").performClick()
        composeRule.onNodeWithText("Delete").performClick()

        assertSame(document, selectedDocument)
    }

    @Test
    fun pendingDeletion_requiresConfirmation() {
        val document = ArchiveDocument(
            name = "Policy.pdf",
            uri = Uri.parse("content://archive/policy"),
            lastModified = 1L
        )
        var confirmed = false

        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = populatedState().copy(documentPendingDeletion = document),
                    onConfirmDelete = { confirmed = true }
                )
            }
        }

        composeRule.onNodeWithText("Delete document?").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Delete 'Policy.pdf' permanently? This cannot be undone."
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()

        assertTrue(confirmed)
    }

    @Test
    fun search_filtersDocumentsByTitleAndFolder() {
        val insuranceDocument = ArchiveDocument(
            name = "Car policy.pdf",
            uri = Uri.parse("content://archive/policy"),
            lastModified = 2L,
            folderName = "Insurance"
        )
        val taxDocument = ArchiveDocument(
            name = "Assessment.pdf",
            uri = Uri.parse("content://archive/tax"),
            lastModified = 1L,
            folderName = "Taxes"
        )
        val state = populatedState().copy(
            folders = listOf(ArchiveFolder("Insurance"), ArchiveFolder("Taxes")),
            documents = listOf(insuranceDocument, taxDocument)
        )

        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(state = state)
            }
        }

        composeRule.onNodeWithText("Search documents").performTextInput("Taxes")

        composeRule.onNodeWithText("Assessment").assertIsDisplayed()
        composeRule.onNodeWithText("Car policy").assertDoesNotExist()
    }

    @Test
    fun sortMenu_offersAndSelectsDocumentOrdering() {
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(state = populatedState())
            }
        }

        openFilterSheet()
        composeRule.onNodeWithText("File: newest").performClick()
        composeRule.onNodeWithText("Name A–Z").performClick()

        composeRule.onNodeWithText("Name A–Z").assertIsDisplayed()
    }

    @Test
    fun activeMonthFilter_isShownAndCanBeCleared() {
        val state = populatedState().copy(
            searchFilter = DocumentSearchFilter(
                dateFilter = DocumentDateFilter(
                    DocumentDateField.DOCUMENT_DATE,
                    LocalDate.of(2025, 6, 1),
                    LocalDate.of(2025, 7, 1)
                )
            )
        )
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(state = state)
            }
        }

        composeRule.onNodeWithText("Document date:", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithText("Clear selection").performClick()
        openFilterSheet()
        composeRule.onNodeWithText("Date").assertIsDisplayed().performClick()
        // Nothing to clear without a filter.
        composeRule.onNodeWithText("Clear selection").assertDoesNotExist()
        composeRule.onNodeWithText("Month").performClick()
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.waitForIdle()
        Espresso.pressBack()
        composeRule.onNodeWithText("Document date:", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Reset filters").performClick()
        composeRule.onNodeWithText("Document date:", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Reset filters").assertDoesNotExist()
    }

    @Test
    fun cancellingTheDateFilter_closesItAndChangesNothing() {
        val june = DocumentDateFilter(
            DocumentDateField.DOCUMENT_DATE, LocalDate.of(2025, 6, 1), LocalDate.of(2025, 7, 1)
        )
        val state = populatedState().copy(searchFilter = DocumentSearchFilter(dateFilter = june))
        composeRule.setContent { DocScannerTheme { TestArchiveScreen(state = state) } }
        composeRule.onNodeWithText("Document date: Jun 2025").performClick()
        composeRule.onNodeWithText("Previous").performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithText("Filter by date").assertDoesNotExist()
        composeRule.onNodeWithText("Document date: Jun 2025").assertIsDisplayed()
    }

    @Test
    fun aRemovedTick_staysRemovedWhenThePhoneIsTurned() {
        val state = populatedState().copy(
            documents = listOf(filed("a", kind = "Rechnung")),
            searchFilter = DocumentSearchFilter(kinds = DetailFilter("Rechnung"))
        )
        val tester = StateRestorationTester(composeRule)
        tester.setContent { DocScannerTheme { TestArchiveScreen(state = state) } }
        composeRule.onNode(hasText("Invoice") and hasClickAction() and isSelectable()).performClick()
        composeRule.onNode(hasText("Invoice") and isToggleable()).performClick().assertIsOff()

        tester.emulateSavedInstanceStateRestore()

        composeRule.onNode(hasText("Invoice") and isToggleable()).assertIsOff()
    }

    @Test
    fun searchingForASender_startsAtTheFirstMatch() {
        val senders = (10..60).map { "Muster $it" }
        val state = populatedState().copy(documents = senders.map { filed(it, sender = it) })
        composeRule.setContent { DocScannerTheme { TestArchiveScreen(state = state) } }
        openFilterSheet()
        composeRule.onNodeWithText("Sender").performClick()
        composeRule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog()))
            .performScrollToNode(hasText("Muster 60"))

        composeRule.onNodeWithText("Search senders").performTextInput("muster")

        composeRule.onNode(hasText("Muster 10") and isToggleable()).assertIsDisplayed()
        composeRule.onNode(hasText("muster") and hasSetTextAction()).performTextReplacement("nobody")
        composeRule.onNodeWithText("Nothing found.").assertIsDisplayed()
    }

    @Test
    fun switchingTheArchive_closesAnOpenFilter() {
        var state by mutableStateOf(populatedState().copy(documents = listOf(filed("a", sender = "Vodafone"))))
        composeRule.setContent { DocScannerTheme { TestArchiveScreen(state = state) } }
        openFilterSheet()
        composeRule.onNodeWithText("Sender").performClick()
        composeRule.onNode(hasText("Vodafone") and isToggleable()).performClick()

        state = state.copy(rootUri = Uri.parse("content://archive/other"), documents = emptyList())

        composeRule.onNodeWithText("Filter by sender").assertDoesNotExist()
        composeRule.onNodeWithText("Filter and sort").assertDoesNotExist()
    }

    @Test
    fun folderColor_canBeSelectedFromFolderMenu() {
        var selectedColor: FolderColor? = null
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = populatedState(),
                    onUpdateFolderColor = { _, color -> selectedColor = color }
                )
            }
        }

        composeRule.onNodeWithText("Folders").performClick()
        composeRule.onNodeWithContentDescription(
            "More options for folder Insurance"
        ).performClick()
        composeRule.onNodeWithText("Change color").performClick()
        composeRule.onNodeWithContentDescription("Purple").performClick()
        composeRule.onNodeWithText("Apply").performClick()

        assertEquals(FolderColor.PURPLE, selectedColor)
    }

    @Test
    fun settings_offerTheLanguagesAndClose() {
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = ArchiveUiState(isLoading = false)) }
        }
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithText("Language").performClick()
        composeRule.onNode(option("System")).assertIsSelected()
        composeRule.onNode(option("Deutsch")).performClick()
        composeRule.onNodeWithText("Language").assertTextEquals("Language", "Deutsch").performClick()
        composeRule.onNode(option("Deutsch")).assertIsSelected()
        composeRule.onNode(option("English")).assertIsNotSelected()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Set up your archive").assertIsDisplayed()
    }

    @Test
    fun settings_showAMessageThatArrivesWhileTheyAreOpen() {
        var state by mutableStateOf(populatedState())
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = state) }
        }
        composeRule.onNodeWithContentDescription("Settings").performClick()

        state = state.copy(message = UiText(R.string.failed_delete_learned_sender))

        composeRule.onNodeWithText("Could not delete learned sender").assertIsDisplayed()
    }

    @Test
    fun whatsNew_showsAMessageThatArrivesWhileItIsOpen() {
        var state by mutableStateOf(populatedState())
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = state, isUpdateUnseen = true) }
        }
        composeRule.onNodeWithText("What's new").performClick()

        state = state.copy(message = UiText(R.string.failed_delete_learned_sender))

        composeRule.onNodeWithText("Could not delete learned sender").assertIsDisplayed()
    }

    @Test
    fun theStalledBackup_isNoticedAboveTheUpdate() {
        val waiting = BackupStatus(
            locationName = "FRITZ!Box",
            allowsMobileData = false,
            lastSuccessAt = null,
            problem = null,
            problemDetail = null,
            outstanding = setOf(OutstandingChange.Document(1, "v1")),
            waitingSince = 0,
            hasLeftovers = false
        )
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(state = populatedState(), backup = BackupUiState(status = waiting), isUpdateUnseen = true)
            }
        }

        val backup = composeRule.onNodeWithText("No backup for at least 7 days").getUnclippedBoundsInRoot()
        val update = composeRule.onNodeWithText("The app has been updated to version 1.0.0").getUnclippedBoundsInRoot()
        assertTrue(backup.bottom < update.top)
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_documentsAndDatesAreGerman() {
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = stateWithDates()) }
        }
        composeRule.onNodeWithText("Meine Dokumente").assertIsDisplayed()
        composeRule.onNodeWithText("Insurance · 3. Dez. 2026", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Dokumentdatum: Dez. 2026").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Filtern und sortieren, aktive Filter: 1").performClick()
        composeRule.onNodeWithText("Datei: neueste").assertIsDisplayed()
        Espresso.pressBack()

        composeRule.onNodeWithText("Ordner").performClick()
        composeRule.onNodeWithText("1 Dokument").assertIsDisplayed()
        composeRule.onNodeWithText("0 Dokumente").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_theDateFilterNamesTheMonthsInGerman() {
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = populatedState()) }
        }
        composeRule.onNodeWithContentDescription("Filtern und sortieren").performClick()
        composeRule.onNodeWithText("Datum").performClick()
        composeRule.onNodeWithText("Monat").performClick()
        listOf("Jan", "Mär", "Mai", "Okt", "Dez").forEach {
            composeRule.onNodeWithText(it).assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "+fr-rFR")
    fun onAFrenchPhone_textsAndDatesAreEnglish() {
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = stateWithDates().let { it.copy(documentBeingEdited = it.documents.first()) }
                )
            }
        }
        composeRule.onNodeWithText("My documents").assertIsDisplayed()
        composeRule.onNodeWithText("Insurance · 3 Dec 2026", substring = true).assertIsDisplayed()

        composeRule.onNodeWithText("3 Dec 2026").performClick()
        composeRule.onNodeWithText("December 2026").assertIsDisplayed()
        // On the button and as the headline of the calendar.
        composeRule.onAllNodesWithText("3 Dec 2026").assertCountEquals(2)
    }

    @Test
    @Config(qualifiers = "+fr-rFR")
    fun onAFrenchPhone_countsUseTheEnglishPlural() {
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = stateWithDates()) }
        }
        composeRule.onNodeWithText("Folders").performClick()
        composeRule.onNodeWithText("1 document").assertIsDisplayed()
        // French uses the singular for 0.
        composeRule.onNodeWithText("0 documents").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+ar-rEG")
    fun onAnArabicPhone_countsUseTheDigitsOfTheEnglishTexts() {
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = stateWithDates()) }
        }
        composeRule.onNodeWithText("Folders").performClick()
        composeRule.onNodeWithText("1 document").assertIsDisplayed()
    }

    private fun openFilterSheet() = composeRule.onNodeWithContentDescription("Filter and sort").performClick()

    private fun stateWithDates() = populatedState().copy(
        folders = listOf(ArchiveFolder("Insurance"), ArchiveFolder("Taxes")),
        documents = listOf(
            ArchiveDocument(
                name = "Policy.pdf",
                uri = Uri.parse("content://archive/policy"),
                lastModified = 1L,
                folderName = "Insurance",
                documentDate = LocalDate.of(2026, 12, 3)
            )
        ),
        searchFilter = DocumentSearchFilter(
            dateFilter = DocumentDateFilter(
                DocumentDateField.DOCUMENT_DATE,
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2027, 1, 1)
            )
        )
    )

    @Test
    fun anotherPhonesBackup_isOfferedOutsideTheSettingsToo() {
        val uri = Uri.parse("content://nas/tree/backup")
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = populatedState(),
                    backup = BackupUiState(otherBackup = OtherBackup(uri, 5, Uri.parse("content://archive/root")))
                )
            }
        }

        composeRule.onNodeWithText("Restore this backup?").assertExists()
        composeRule.onNodeWithText("Documents in the backup: 5").assertExists()
    }

    /** The settings could not be read, so the app does not know the archive the scan was meant for. */
    @Test
    fun setupPage_saysThatAScanWaits() {
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(ArchiveUiState(pendingScanUri = Uri.parse("content://scanner/new"), isLoading = false))
            }
        }

        composeRule.onNodeWithText("Set up your archive").assertIsDisplayed()
        composeRule.onNodeWithText("Your unsaved scan is still here", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Name scanned document").assertDoesNotExist()
    }

    private fun populatedState() = ArchiveUiState(
        rootUri = Uri.parse("content://archive/root"),
        rootName = "My archive",
        folders = listOf(ArchiveFolder("Insurance")),
        hasLoadedArchive = true,
        isLoading = false
    )
}

@androidx.compose.runtime.Composable
private fun TestArchiveScreen(
    state: ArchiveUiState,
    backup: BackupUiState = BackupUiState(),
    isUpdateUnseen: Boolean = false,
    onBeginRename: (ArchiveDocument) -> Unit = {},
    onBeginEditDetails: (ArchiveDocument) -> Unit = {},
    onUpdateFolderColor: (ArchiveFolder, FolderColor) -> Unit = { _, _ -> },
    onRequestDelete: (ArchiveDocument) -> Unit = {},
    onConfirmDelete: () -> Unit = {},
    onSavePendingScan: (name: String, details: DocumentDetails, suggestionSeen: Boolean) -> Unit = { _, _, _ -> },
    onCancelPendingScan: () -> Unit = {},
    onUpdateDocumentDetails: (DocumentDetails) -> Unit = {}
) {
    var screenState by androidx.compose.runtime.remember(state) {
        androidx.compose.runtime.mutableStateOf(state)
    }
    var language by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(AppLanguage.SYSTEM)
    }
    ArchiveScreen(
        state = screenState,
        onChooseRoot = {},
        newFolderActions = NewFolderActions({}, { _, _ -> }, {}, {}),
        onSelectFolder = {},
        onUpdateFolderColor = onUpdateFolderColor,
        onScan = {},
        onImport = {},
        documentActions = DocumentActions({}, { _, _ -> }, {}, {}, onBeginRename, {}, onBeginEditDetails, onRequestDelete),
        selectionActions = SelectionActions({}, {}, {}, {}, {}, {}, {}, {}),
        pdfContent = PdfContent.Loading,
        onRetryOpening = {},
        onCloseDocument = {},
        onChooseScanFolder = {},
        onSavePendingScan = onSavePendingScan,
        onCancelPendingScan = onCancelPendingScan,
        onSkipImport = {},
        onCancelAllImports = {},
        onRenameDocument = {},
        onCancelRename = {},
        moveActions = MoveActions({}, {}, {}),
        onUpdateDocumentDetails = onUpdateDocumentDetails,
        onCancelEditDetails = {},
        onConfirmDelete = onConfirmDelete,
        onCancelDelete = {},
        onSearchQueryChange = { query ->
            screenState = screenState.copy(
                searchFilter = screenState.searchFilter.copy(query = query)
            )
        },
        onFolderFilterChange = { folder ->
            screenState = screenState.copy(
                searchFilter = screenState.searchFilter.copy(folderName = folder)
            )
        },
        onSortOrderChange = { order ->
            screenState = screenState.copy(
                searchFilter = screenState.searchFilter.copy(sortOrder = order)
            )
        },
        onDateFilterChange = { dateFilter ->
            screenState = screenState.copy(
                searchFilter = screenState.searchFilter.copy(dateFilter = dateFilter)
            )
        },
        onKindFilterChange = {
            screenState = screenState.copy(searchFilter = screenState.searchFilter.copy(kinds = it))
        },
        onSenderFilterChange = {
            screenState = screenState.copy(searchFilter = screenState.searchFilter.copy(senders = it))
        },
        onResetFilters = { screenState = screenState.copy(searchFilter = screenState.searchFilter.reset()) },
        language = language,
        onLanguageChange = { language = it },
        appearance = Appearance.SYSTEM,
        onAppearanceChange = {},
        colorTheme = ColorTheme.PAPER,
        onColorThemeChange = {},
        onDeleteLearnedSender = {},
        installedVersion = "1.0.0",
        isUpdateUnseen = isUpdateUnseen,
        onUpdateSeen = {},
        backup = backup,
        backupActions = BackupActions({}, {}, {}, {}, {}, {}, {}, {}),
        onMessageShown = { screenState = screenState.copy(message = null) },
        onDismissLostScan = {}
    )
}
