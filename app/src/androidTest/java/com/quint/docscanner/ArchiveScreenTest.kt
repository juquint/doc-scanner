package com.quint.docscanner

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.ui.theme.DocScannerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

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
                    onSavePendingScan = { submittedName = it }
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

        composeRule.onAllNodesWithText("Rename")[0].performClick()

        assertSame(document, selectedDocument)
    }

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
    onSavePendingScan: (String) -> Unit = {}
) {
    ArchiveScreen(
        state = state,
        isScannerOpening = false,
        onChooseRoot = {},
        onCreateFolder = {},
        onSelectFolder = {},
        onScan = {},
        onOpenDocument = {},
        onBeginRename = onBeginRename,
        onSavePendingScan = onSavePendingScan,
        onCancelPendingScan = {},
        onRenameDocument = {},
        onCancelRename = {}
    )
}
