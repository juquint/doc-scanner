package com.quint.docscanner

import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.acceptance.option
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.recognition.RecognizedDocument
import com.quint.docscanner.ui.theme.DocScannerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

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
            "Choose a directory that will contain all archive folders and PDFs."
        ).assertIsDisplayed()
    }

    @Test
    fun pendingScan_showsSuggestedNameAndSubmitsEditedName() {
        var submittedName: String? = null
        val state = populatedState().copy(
            pendingScanUri = Uri.parse("content://scanner/new-document"),
            suggestedDocumentName = "2026-08-30_document.pdf"
        )

        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = state,
                    onSavePendingScan = { name, _ -> submittedName = name }
                )
            }
        }

        composeRule.onNodeWithText("Name scanned document").assertIsDisplayed()
        composeRule.onNodeWithText("PDF name")
            .assertTextContains("2026-08-30_document.pdf")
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
        composeRule.onNodeWithText("Scan.pdf").assertIsDisplayed()
        composeRule.onNodeWithText("Recognizing name…").assertIsDisplayed()

        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNodeWithText("Recognizing name…").assertDoesNotExist()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("2026-08-20 Rechnung Stadtwerke Berlin"), dialog.savedNames)
    }

    @Test
    fun savingBeforeTheSuggestion_usesTheScanTime() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Save").performClick()

        assertEquals(listOf("Scan.pdf"), dialog.savedNames)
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
        composeRule.onNodeWithText("PDF name").assertTextContains("Rechnung")

        composeRule.onNodeWithText("Set document date").performClick()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithText("${LocalDate.now()} Rechnung").assertIsDisplayed()
    }

    @Test
    fun withNothingRecognised_aPickedDateNamesTheDocument() {
        val dialog = openScanDialog()
        dialog.recognise(null)
        composeRule.onNodeWithText("Set document date").performClick()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithText("${LocalDate.now()} Dokument").assertIsDisplayed()

        composeRule.onNodeWithText("No date").performClick()
        composeRule.onNodeWithText("Scan.pdf").assertIsDisplayed()
    }

    @Test
    fun recognisedKindAndSender_fillTheirFieldsAndAreSaved() {
        val dialog = openScanDialog()
        composeRule.onNodeWithText("Recognizing kind…").assertIsDisplayed()
        composeRule.onNodeWithText("Recognizing sender…").assertIsDisplayed()

        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNodeWithText("Kind").assertTextContains("Rechnung")
        composeRule.onNodeWithText("Sender").assertTextContains("Stadtwerke Berlin")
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
        composeRule.onNodeWithText("Kind").performTextClearance()
        composeRule.onNodeWithText("Recognizing sender…").performTextInput("Vodafone")

        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNodeWithText("Kind").assertTextEquals("Kind", "")
        composeRule.onNodeWithText("Sender").assertTextContains("Vodafone")
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Vodafone")
    }

    @Test
    fun suggestedName_followsKindAndSender() {
        val dialog = openScanDialog()
        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")

        composeRule.onNodeWithText("Kind").performTextReplacement("Zahlung / Mahnung")
        composeRule.onNodeWithText("Sender").performTextReplacement("Müller: Partner ")
        composeRule.onNodeWithText("PDF name")
            .assertTextContains("2026-08-20 Zahlung-Mahnung Müller-Partner")
        composeRule.onNodeWithText("Save").performClick()
        // The fields are stored as entered, only the name leaves characters out.
        assertEquals(
            listOf(DocumentDetails(LocalDate.of(2026, 8, 20), "Zahlung / Mahnung", "Müller: Partner")),
            dialog.savedDetails
        )

        composeRule.onNodeWithText("Kind").performTextClearance()
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Müller-Partner")
        composeRule.onNodeWithText("Sender").performTextReplacement(" ")
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Dokument")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(DocumentDetails(LocalDate.of(2026, 8, 20)), dialog.savedDetails.last())
    }

    @Test
    fun ownName_staysWhenAFieldChangesUntilItIsReset() {
        val dialog = openScanDialog()
        dialog.recognise(LocalDate.of(2026, 8, 20), "Rechnung", "Stadtwerke Berlin")
        composeRule.onNodeWithText("Reset name").assertDoesNotExist()

        composeRule.onNodeWithText("PDF name").performTextReplacement("Mine")
        composeRule.onNodeWithText("Sender").performTextReplacement("Vodafone")
        composeRule.onNodeWithText("PDF name").assertTextContains("Mine")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(listOf("Mine"), dialog.savedNames)
        assertEquals("Vodafone", dialog.savedDetails.single().sender)

        composeRule.onNodeWithText("Reset name").performScrollTo().performClick()
        composeRule.onNodeWithText("PDF name").assertTextContains("2026-08-20 Rechnung Vodafone")
        composeRule.onNodeWithText("Reset name").assertDoesNotExist()
        composeRule.onNodeWithText("Kind").performTextClearance()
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
        listOf("Kind", "Sender", "Reset name", "Set document date").forEach {
            composeRule.onNodeWithText(it).assertDoesNotExist()
        }
    }

    private class ScanDialog(initial: ArchiveUiState) {
        var state by mutableStateOf(initial)
        val savedNames = mutableListOf<String>()
        val savedDetails = mutableListOf<DocumentDetails>()
        val savedDates get() = savedDetails.map { it.date }

        fun recognise(date: LocalDate?, kind: String? = null, sender: String? = null) {
            state = state.copy(
                recognizedDocument = RecognizedDocument(date, kind, sender),
                isRecognizing = false
            )
        }
    }

    private fun openScanDialog(): ScanDialog {
        val dialog = ScanDialog(
            populatedState().copy(
                pendingScanUri = Uri.parse("content://scanner/new-document"),
                suggestedDocumentName = "Scan.pdf",
                isRecognizing = true
            )
        )
        composeRule.setContent {
            DocScannerTheme {
                TestArchiveScreen(
                    state = dialog.state,
                    onSavePendingScan = { name, details ->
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
            suggestedDocumentName = "Suggested.pdf"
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

        composeRule.onNodeWithText("Search titles and folders").performTextInput("Taxes")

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
        composeRule.onNodeWithText("Clear date").performClick()
        composeRule.onNodeWithText("Date").assertIsDisplayed()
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
        composeRule.onNode(option("System", R.string.language)).assertIsSelected()
        composeRule.onNodeWithText("Deutsch").performClick()
        composeRule.onNodeWithText("Deutsch").assertIsSelected()
        composeRule.onNodeWithText("English").assertIsNotSelected()

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Set up your archive").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_documentsAndDatesAreGerman() {
        composeRule.setContent {
            DocScannerTheme { TestArchiveScreen(state = stateWithDates()) }
        }
        composeRule.onNodeWithText("Meine Dokumente").assertIsDisplayed()
        composeRule.onNodeWithText("Dokument: 3. Dez. 2026", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Dokumentdatum: Dez. 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Datei: neueste").assertIsDisplayed()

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
        composeRule.onNodeWithText("Document: 3 Dec 2026", substring = true).assertIsDisplayed()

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

    private fun populatedState() = ArchiveUiState(
        rootUri = Uri.parse("content://archive/root"),
        rootName = "My archive",
        folders = listOf(ArchiveFolder("Insurance")),
        selectedFolder = ArchiveFolder("Insurance"),
        isLoading = false
    )
}

@androidx.compose.runtime.Composable
private fun TestArchiveScreen(
    state: ArchiveUiState,
    onBeginRename: (ArchiveDocument) -> Unit = {},
    onBeginEditDetails: (ArchiveDocument) -> Unit = {},
    onUpdateFolderColor: (ArchiveFolder, FolderColor) -> Unit = { _, _ -> },
    onRequestDelete: (ArchiveDocument) -> Unit = {},
    onConfirmDelete: () -> Unit = {},
    onSavePendingScan: (String, DocumentDetails) -> Unit = { _, _ -> }
) {
    var screenState by androidx.compose.runtime.remember(state) {
        androidx.compose.runtime.mutableStateOf(state)
    }
    var language by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(AppLanguage.SYSTEM)
    }
    ArchiveScreen(
        state = screenState,
        isScannerOpening = false,
        onChooseRoot = {},
        onCreateFolder = {},
        onSelectFolder = {},
        onUpdateFolderColor = onUpdateFolderColor,
        onScan = {},
        onOpenDocument = {},
        onBeginRename = onBeginRename,
        onBeginEditDetails = onBeginEditDetails,
        onRequestDelete = onRequestDelete,
        onSavePendingScan = onSavePendingScan,
        onCancelPendingScan = {},
        onRenameDocument = {},
        onCancelRename = {},
        onUpdateDocumentDetails = {},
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
        language = language,
        onLanguageChange = { language = it },
        appearance = Appearance.SYSTEM,
        onAppearanceChange = {},
        onMessageShown = { screenState = screenState.copy(message = null) }
    )
}
