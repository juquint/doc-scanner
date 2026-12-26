package com.quint.docscanner.acceptance

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** What happens to the stored details when the storage provider fails, and when documents are gone. */
@RunWith(AndroidJUnit4::class)
class UnreadableArchiveWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun anArchiveThatCannotBeRead_saysSoAndKeepsAllDetails() {
        app.archive.makeUnlistable()
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Could not open archive: The archive could not be read")
        app.screenshot("unreadable-archive")

        reconnect()
        assertDatesKept()
    }

    @Test
    fun aFolderThatCannotBeRead_saysSoAndKeepsAllDetails() {
        app.archive.makeUnlistable("Insurance")
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Could not open archive: Folder 'Insurance' could not be read")
        app.screenshot("unreadable-folder")

        reconnect()
        assertDatesKept()
    }

    @Test
    fun aFolderListedOnlyInPart_saysSoAndKeepsAllDetails() {
        app.archive.makeListedInPart("Insurance")
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Could not open archive: Folder 'Insurance' could not be read")

        reconnect()
        assertDatesKept()
    }

    @Test
    fun aFolderThatIsStillLoading_showsWhatIsThereAndKeepsAllDetails() {
        app.archive.makeStillLoading("Insurance")
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Home contents")
        assertEquals(4, app.documentNames().size)

        loadAgainInFull()
        assertDatesKept()
    }

    @Test
    fun anArchiveThatIsStillLoading_showsWhatIsThereAndKeepsAllDetails() {
        app.archive.makeStillLoading()
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Tax return 2024")
        assertEquals(2, app.documentNames().size)

        loadAgainInFull()
        assertDatesKept()
    }

    private fun loadAgainInFull() {
        app.archive.makeReadable()
        app.pickSampleArchive(R.string.change_archive_location)
        app.compose.waitUntil(10_000) { app.documentNames().size == 5 }
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_theMessageIsGerman() {
        app.archive.makeUnlistable("Insurance")
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Das Archiv konnte nicht geöffnet werden: Der Ordner „Insurance“ konnte nicht gelesen werden")
        app.screenshot("unreadable-folder-german")
    }

    @Test
    fun aFolderAndADocumentThatCannotBeQueriedAlone_areStillListed() {
        app.archive.makeUnqueryable("Insurance/Car policy.pdf")
        app.archive.makeUnqueryable("Medical")
        app.openSampleArchive()
        assertDatesKept()
    }

    @Test
    fun documentsDeletedOutsideTheApp_loseTheirDetails() {
        val insurance = app.archive.file("Insurance")
        val medical = app.archive.file("Medical")
        insurance.listFiles().orEmpty().forEach { it.delete() }
        medical.deleteRecursively()
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Tax return 2024")

        // Only documents without details can come back under the same names.
        medical.mkdir()
        listOf("Insurance/Car policy.pdf", "Medical/Vaccination record.pdf").forEach {
            app.archive.file(it).writeBytes(samplePdf("New"))
        }
        app.pickSampleArchive(R.string.change_archive_location)
        app.compose.waitUntil(10_000) { app.documentNames().size == 4 }

        assertNull(app.document("Car policy.pdf").documentDate)
        assertNull(app.document("Vaccination record.pdf").documentDate)
        assertEquals(LocalDate.of(2025, 5, 28), app.document("Tax return 2024.pdf").documentDate)
    }

    @Test
    fun aScanSavedWhileAFolderCannotBeRead_isNotReportedAsUnsaved() {
        app.openSampleArchive()
        app.finishScan()
        app.waitForField("Sender")
        app.compose.onNode(field("Sender")).performTextReplacement("Musterfunk")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Letter")
        app.archive.makeUnlistable("Medical")
        app.compose.onNodeWithText("Save").performClick()

        app.waitForText("Could not open archive: Folder 'Medical' could not be read")
        app.compose.onNodeWithText("PDF name").assertDoesNotExist()
        assertTrue(app.archive.file("Insurance/Letter.pdf").exists())

        reconnect()
        app.compose.waitUntil(10_000) { "Letter.pdf" in app.documentNames() }
        assertEquals("Musterfunk", app.document("Letter.pdf").sender)
        assertDatesKept()
    }

    @Test
    fun aScanThatFindsNoReadableArchive_canBeSavedAfterReconnecting() {
        app.archive.makeUnlistable("Medical")
        app.pickSampleArchive(R.string.setup_choose)
        app.waitForText("Reconnect your archive")
        app.returnScan()
        app.compose.waitForIdle()
        app.compose.onNodeWithText("PDF name").assertDoesNotExist()
        app.screenshot("unreadable-with-scan")

        app.archive.makeReadable()
        app.pickSampleArchive(R.string.reconnect_choose)
        app.compose.waitUntil(10_000) { app.documentNames().size == 5 }
        app.compose.onNodeWithText("PDF name").performTextReplacement("Letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Letter.pdf")
        assertTrue(app.archive.file("Insurance/Letter.pdf").exists())
    }

    /** The storage works again, and the user picks the same archive. */
    private fun reconnect() {
        app.archive.makeReadable()
        app.pickSampleArchive(R.string.reconnect_choose)
        app.waitForText("Car policy")
    }

    private fun assertDatesKept() {
        assertEquals(LocalDate.of(2026, 3, 1), app.document("Car policy.pdf").documentDate)
        assertEquals(LocalDate.of(2024, 6, 18), app.document("Vaccination record.pdf").documentDate)
        assertEquals(LocalDate.of(2025, 5, 28), app.document("Tax return 2024.pdf").documentDate)
    }
}
