package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.R
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.FolderColor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ArchiveWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun choosingAnArchive_listsItsDocuments() {
        app.waitForText("Choose archive directory")
        app.screenshot("setup")
        app.openSampleArchive()
        app.screenshot("documents")
    }

    @Test
    fun aFolderTheStorageNamesDifferently_getsTheNextScan() {
        app.openSampleArchive()
        app.compose.onNode(hasText("Folders") and hasClickAction()).performClick()
        createFolder("Travel: 2026")

        app.waitForText("Folder 'Travel_ 2026' ready")
        saveScanAs("Musterfunk", "Ticket", listOf("Notiz"))
        assertEquals(setOf("Ticket.pdf"), app.archive.fileNames("Travel_ 2026"))
    }

    @Test
    fun aFolderNamedLikeOneDeletedOutsideTheApp_getsTheDefaultColour() {
        app.openSampleArchive()
        app.compose.onNode(hasText("Folders") and hasClickAction()).performClick()
        app.screenshot("folder-before-deletion")
        app.archive.file("Medical").deleteRecursively()

        createFolder("Medical")

        app.waitForText("Folder 'Medical' ready")
        app.screenshot("folder-created-again")
        assertEquals(FolderColor.BLUE, app.folderColor("Medical"))
    }

    @Test
    fun creatingAFolderThatExists_keepsItsColour() {
        app.openSampleArchive()
        app.compose.onNode(hasText("Folders") and hasClickAction()).performClick()
        createFolder("Medical")

        app.waitForText("Folder 'Medical' ready")
        app.screenshot("folder-exists")
        assertEquals(FolderColor.GREEN, app.folderColor("Medical"))
    }

    /** The app cannot tell that the folder exists, and the storage adds a second one. */
    @Test
    fun creatingAFolderThatIsNotListedYet_keepsItsColour() {
        app.openSampleArchive()
        app.compose.onNode(hasText("Folders") and hasClickAction()).performClick()
        app.archive.makeStillLoading()
        app.archive.allowDuplicateNames()
        createFolder("Medical")
        app.waitForText("Folder 'Medical' ready")

        app.archive.deleteDuplicate("Medical")
        app.archive.makeReadable()
        app.pickSampleArchive(R.string.change_archive_location)
        app.waitForText("Medical")
        assertEquals(FolderColor.GREEN, app.folderColor("Medical"))
    }

    /** The storage turns the new name into that of an existing folder and adds a second one. */
    @Test
    fun creatingAFolderTheStorageNamesLikeAnother_keepsTheColourOfThatOne() = runBlocking {
        app.openSampleArchive()
        app.archive.file("Travel_ 2026").mkdir()
        app.archive.allowDuplicateNames()
        val repository = ArchiveRepository(app.compose.activity)
        val existing = ArchiveFolder("Travel_ 2026")
        repository.updateFolderColor(app.archive.uri, existing, FolderColor.GREEN)

        assertEquals(existing.name, repository.createFolder(app.archive.uri, "Travel: 2026").name)

        app.archive.deleteDuplicate(existing.name)
        val folders = repository.listFolders(app.archive.uri).entries
        assertEquals(FolderColor.GREEN, folders.single { it.name == existing.name }.color)
    }

    private fun createFolder(name: String) {
        app.compose.onNodeWithText("New folder").performTextInput(name)
        app.compose.onNodeWithContentDescription("Create folder").performClick()
    }

    @Test
    fun searchingWhileTheArchiveLoads_keepsTheSearch() {
        app.openSampleArchive()
        app.archive.makeSlow()
        app.pickSampleArchive(R.string.change_archive_location)
        app.waitForSlowListing()
        app.compose.onNodeWithText("Search titles and folders").performTextInput("r")
        app.compose.onAllNodes(hasText("Taxes") and hasClickAction()).onFirst().performScrollTo().performClick()
        app.compose.onNodeWithText("File: newest").performClick()
        app.compose.onNodeWithText("Name A–Z").performClick()
        app.compose.onNodeWithText("Date").performClick()
        app.compose.onNodeWithText("Month").performClick()
        repeat(LocalDate.now().year - 2025) { app.compose.onNodeWithText("Previous").performClick() }
        app.compose.onNodeWithText("May").performClick()
        app.compose.onNodeWithText("Apply").performClick()
        assertOnlyTheTaxReturnIsFound()
        app.screenshot("search-while-loading")

        app.finishSlowListing()
        app.screenshot("search-after-loading")
        assertOnlyTheTaxReturnIsFound()
        app.compose.onNodeWithText("r").assertIsDisplayed()
        app.compose.onNodeWithText("Name A–Z").assertIsDisplayed()
        app.compose.onNodeWithText("Clear date").assertIsDisplayed()
    }

    /** "Car policy" is in another folder, the assessment from another month. */
    private fun assertOnlyTheTaxReturnIsFound() {
        app.compose.onNodeWithText("Tax return 2024").assertIsDisplayed()
        app.compose.onNodeWithText("Car policy").assertDoesNotExist()
        app.compose.onNodeWithText("Assessment", substring = true).assertDoesNotExist()
    }

    /** Creating a folder begins with listing the archive. */
    @Test
    fun choosingAFolderWhileANewOneIsCreated_filesTheNextScanThere() =
        chooseTaxesWhileTravelIsCreated { app.archive.makeSlow() }

    /** After creating a folder, the app lists the others again. */
    @Test
    fun choosingAFolderWhileANewOneLoads_filesTheNextScanThere() =
        chooseTaxesWhileTravelIsCreated { app.archive.makeSlow("Insurance") }

    private fun chooseTaxesWhileTravelIsCreated(makeSlow: () -> Unit) {
        app.openSampleArchive()
        app.compose.onNode(hasText("Folders") and hasClickAction()).performClick()
        makeSlow()
        createFolder("Travel")
        app.waitForSlowListing()
        app.compose.onNode(hasText("Taxes") and hasClickAction()).performClick()

        app.finishSlowListing()
        saveScanAs("Musterfunk", "Ticket", listOf("Notiz"))
        assertEquals(emptySet<String>(), app.archive.fileNames("Travel"))
        assertEquals(true, app.archive.file("Taxes/Ticket.pdf").exists())
    }

    @Test
    fun renamingADocument_renamesTheFile() {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription("More options for Car policy.pdf").performClick()
        app.compose.onNodeWithText("Rename").performClick()
        app.screenshot("rename-dialog")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Car policy 2026")
        app.compose.onNode(hasText("Rename") and hasClickAction()).performClick()
        app.waitForText("Document renamed to Car policy 2026.pdf")

        assertEquals(
            setOf("Car policy 2026.pdf", "Home contents.pdf"),
            app.archive.fileNames("Insurance")
        )
    }

    @Test
    fun savingAScan_writesThePdfToTheSelectedFolder() {
        app.openSampleArchive()
        app.finishScan()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Claim letter")
        app.screenshot("save-scan")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Claim letter.pdf")

        assertArrayEquals(samplePdf("Scan"), app.archive.file("Insurance/Claim letter.pdf").readBytes())
    }

    @Test
    fun scanningAnInvoice_filesItUnderItsInvoiceDate() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.waitForText("Recognizing date…")
        app.screenshot("recognizing-date")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Electricity bill")

        page.complete(
            listOf(
                "Stadtwerke Musterstadt",
                "Fällig am 15.03.2026",
                "Rechnungsdatum: 02.03.2026",
                "Lieferzeitraum 01.01.2026 - 31.01.2026"
            )
        )
        app.waitForText("2 Mar 2026")
        app.screenshot("recognized-date")
        app.compose.onNodeWithText("Save").performClick()

        app.waitForText("Document saved as Electricity bill.pdf")
        app.compose.onNodeWithText("Document: 2 Mar 2026", substring = true).assertExists()
        app.screenshot("saved-with-recognized-date")
    }

    @Test
    fun scanningAnInvoice_suggestsItsName() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        val invoice = listOf(
            "Stadtwerke Musterstadt GmbH",
            "Rechnung Nr. 4711",
            "Rechnungsdatum: 02.03.2026",
            "Fällig am 15.03.2026"
        )
        app.finishScan { page.await() }
        app.waitForText("Recognizing name…")
        app.screenshot("recognizing-name")
        page.complete(invoice)
        app.waitForText("2026-03-02 Rechnung Stadtwerke Musterstadt")
        app.screenshot("suggested-name")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as 2026-03-02 Rechnung Stadtwerke Musterstadt.pdf")
        app.screenshot("saved-with-suggested-name")

        app.finishScan { invoice }
        app.waitForText("2026-03-02 Rechnung Stadtwerke Musterstadt (2)")
        app.screenshot("suggested-name-taken")

        // A taken name the user typed is still refused.
        app.compose.onNodeWithText("PDF name")
            .performTextReplacement("2026-03-02 Rechnung Stadtwerke Musterstadt")
        app.compose.onNodeWithText("Save").performClick()
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodesWithText("already exists", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        app.screenshot("typed-name-taken")

        assertEquals(
            setOf(
                "Car policy.pdf", "Home contents.pdf",
                "2026-03-02 Rechnung Stadtwerke Musterstadt.pdf"
            ),
            app.archive.fileNames("Insurance")
        )
    }

    @Test
    fun scanningALetter_keepsDateKindAndSenderWithTheDocument() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.screenshot("fields-recognizing")
        page.complete(
            listOf("Stadtwerke Musterstadt GmbH", "Rechnung Nr. 4711", "Rechnungsdatum: 02.03.2026")
        )
        app.waitForText("2026-03-02 Rechnung Stadtwerke Musterstadt")
        app.screenshot("fields-recognized")

        app.compose.onNodeWithText("Kind").performTextReplacement("Brief/Info")
        app.compose.onNodeWithText("Sender").performTextReplacement("Musterwerke")
        app.compose.onNodeWithText("PDF name").assertTextContains("2026-03-02 Brief-Info Musterwerke")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Heating")
        app.screenshot("fields-own-name")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Heating.pdf")
        assertDetails("Heating.pdf")

        app.compose.onNodeWithContentDescription("More options for Heating.pdf").performClick()
        app.compose.onNodeWithText("Rename").performClick()
        app.screenshot("fields-not-when-renaming")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Heating 2026")
        app.compose.onNode(hasText("Rename") and hasClickAction()).performClick()
        app.waitForText("Document renamed to Heating 2026.pdf")
        assertDetails("Heating 2026.pdf")
        assertEquals(null, app.document("Car policy.pdf").sender)

        // The next scan starts from its own page, not from what was typed for this one.
        app.finishScan { listOf("Quittung") }
        app.waitForText("Quittung")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "")
        app.compose.onNodeWithText("PDF name").assertTextContains("Quittung")
        app.screenshot("fields-next-scan")
    }

    @Test
    fun aScanNamedLikeADocumentDeletedOutsideTheApp_getsItsOwnDetails() {
        app.openSampleArchive()
        saveScanAs("Musterfunk", "Letter", listOf("Rechnung", "Rechnungsdatum: 02.03.2026"))
        app.archive.file("Insurance/Letter.pdf").delete()

        saveScanAs("Musterwerke", "Letter", listOf("Kündigung"))

        val document = app.document("Letter.pdf")
        assertEquals("Kündigung", document.kind)
        assertEquals(null, document.documentDate)
    }

    @Test
    fun aDocumentRenamedLikeOneDeletedOutsideTheApp_keepsItsOwnDetails() {
        app.openSampleArchive()
        saveScanAs("Musterfunk", "Letter", listOf("Rechnung", "Rechnungsdatum: 02.03.2026"))
        saveScanAs("Musterwerke", "Notice", listOf("Kündigung", "Datum: 05.04.2026"))
        app.archive.file("Insurance/Letter.pdf").delete()

        app.compose.onNodeWithContentDescription("More options for Notice.pdf").performClick()
        app.compose.onNodeWithText("Rename").performClick()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Letter")
        app.compose.onNode(hasText("Rename") and hasClickAction()).performClick()
        app.waitForText("Document renamed to Letter.pdf")

        val document = app.document("Letter.pdf")
        assertEquals(LocalDate.of(2026, 4, 5), document.documentDate)
        assertEquals("Kündigung", document.kind)
        assertEquals("Musterwerke", document.sender)
    }

    @Test
    fun turningThePhone_keepsWhatWasTypedAlsoFromALateResult() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.compose.onNodeWithText("Recognizing kind…").performTextReplacement("Brief")
        app.compose.onNodeWithText("Recognizing sender…").performTextReplacement("Musterwerke")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Heating")

        app.compose.activityRule.scenario.recreate()
        page.complete(listOf("Stadtwerke Musterstadt GmbH", "Rechnung Nr. 4711", "Rechnungsdatum: 02.03.2026"))

        app.waitForText("2 Mar 2026")
        app.compose.onNodeWithText("Kind").assertTextContains("Brief")
        app.compose.onNodeWithText("Sender").assertTextContains("Musterwerke")
        app.compose.onNodeWithText("PDF name").assertTextContains("Heating")
        app.compose.onNodeWithText("Reset name").performClick()
        app.compose.onNodeWithText("PDF name").assertTextContains("2026-03-02 Brief Musterwerke")
    }

    private fun assertDetails(name: String) {
        val document = app.document(name)
        assertEquals(LocalDate.of(2026, 3, 2), document.documentDate)
        assertEquals("Brief/Info", document.kind)
        assertEquals("Musterwerke", document.sender)
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_theFieldsAfterAScanAreGerman() {
        app.openSampleArchive()
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.waitForText("Absender wird erkannt …")
        app.screenshot("fields-recognizing-german")
        page.complete(listOf("Kündigung"))
        app.waitForText("Absender")
        app.compose.onNodeWithText("Art").assertTextContains("Kündigung")
        app.compose.onNodeWithText("PDF-Name").performTextReplacement("Vertrag beendet")
        app.compose.onNodeWithText("Namen zurücksetzen").assertIsDisplayed()
        app.screenshot("fields-own-name-german")
    }

    @Test
    fun editingDetails_completesAnOlderDocumentWithoutRenamingIt() {
        app.openSampleArchive()
        val filesBefore = app.archive.fileNames("Insurance")
        val before = app.document("Car policy.pdf")

        openDetails("Car policy.pdf")
        app.compose.onNodeWithText("1 Mar 2026").assertIsDisplayed()
        app.compose.onNodeWithText("Kind").assertTextEquals("Kind", "")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "")
        app.screenshot("details-older-document")

        // Cancelling changes nothing, neither what is stored nor what the dialog shows next.
        app.compose.onNodeWithText("Clear document date").performClick()
        app.compose.onNodeWithText("Kind").performTextReplacement("Rechnung")
        app.compose.onNodeWithText("Sender").performTextReplacement("Wrong")
        app.compose.onNodeWithText("Cancel").performClick()
        assertEquals(before, app.document("Car policy.pdf"))

        openDetails("Car policy.pdf")
        app.compose.onNodeWithText("Kind").assertTextEquals("Kind", "")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "")
        app.compose.onNodeWithText("Kind").performTextReplacement("Police/Nachtrag")
        app.compose.onNodeWithText("Sender").performTextReplacement(" Musterversicherung ")
        app.compose.onNodeWithText("1 Mar 2026").performClick()
        app.compose.onNodeWithText("March 15, 2026", substring = true).performClick()
        app.compose.onNodeWithText("OK").performClick()
        app.compose.onNodeWithText("15 Mar 2026").assertIsDisplayed()
        app.screenshot("details-completed")
        saveDetails()
        app.screenshot("details-saved")
        val completed = app.document("Car policy.pdf")
        assertEquals(LocalDate.of(2026, 3, 15), completed.documentDate)
        assertEquals("Police/Nachtrag", completed.kind)
        assertEquals("Musterversicherung", completed.sender)

        openDetails("Car policy.pdf")
        app.compose.onNodeWithText("15 Mar 2026").assertIsDisplayed()
        app.compose.onNodeWithText("Kind").assertTextEquals("Kind", "Police/Nachtrag")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "Musterversicherung")
        app.compose.onNodeWithText("Clear document date").performClick()
        app.compose.onNodeWithText("Kind").performTextReplacement("")
        app.compose.onNodeWithText("Sender").performTextReplacement(" ")
        app.screenshot("details-cleared")
        saveDetails()
        val cleared = app.document("Car policy.pdf")
        assertEquals(
            listOf(null, null, null),
            listOf(cleared.documentDate, cleared.kind, cleared.sender)
        )

        assertEquals(filesBefore, app.archive.fileNames("Insurance"))
    }

    private fun openDetails(name: String) {
        app.compose.onNodeWithContentDescription("More options for $name").performClick()
        app.compose.onNodeWithText("Edit details").performClick()
        app.waitForText("Save")
    }

    private fun saveDetails() {
        app.compose.onNodeWithText("Save").performClick()
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodesWithText("Save").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_theDetailsAreGerman() {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription("Weitere Optionen für Car policy.pdf").performClick()
        app.compose.onNodeWithText("Details bearbeiten").performClick()
        app.compose.onNodeWithText("Art").performTextReplacement("Versicherungsschein")
        app.compose.onNodeWithText("Absender").performTextReplacement("Musterversicherung")
        app.screenshot("details-german")
    }

    @Test
    fun enteredKindAndSender_areOfferedForTheNextDocument() {
        app.openSampleArchive()
        app.finishScan { listOf("Spendenbrief") }
        app.waitForText("Kind")
        app.compose.onNodeWithText("Kind").assertTextEquals("Kind", "").performClick()
        app.compose.onNodeWithText("Abrechnung").assertIsDisplayed()
        app.compose.onNodeWithText("Spendenbrief").assertDoesNotExist()
        app.screenshot("selection-kinds")
        app.compose.onNodeWithText("Kind").performTextReplacement("rechn")
        app.compose.onNodeWithText("Beitragsrechnung").assertIsDisplayed()
        app.compose.onNodeWithText("Quittung").assertDoesNotExist()
        app.screenshot("selection-kinds-narrowed")
        app.compose.onNodeWithText("Kind").performTextReplacement("Spendenbrief")
        app.compose.onNodeWithText("Sender").performTextReplacement("Musterhilfe")
        app.screenshot("selection-none-matches")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Spendenbrief Musterhilfe.pdf")

        // The app offers the new kind, but does not recognise it.
        app.finishScan { listOf("Spendenbrief") }
        app.waitForText("Kind")
        app.compose.onNodeWithText("Kind").assertTextEquals("Kind", "").performTextReplacement(" SPENDEN")
        app.compose.onNodeWithText("Spendenbrief").performClick()
        app.compose.onNodeWithText("Sender").performClick()
        app.compose.onNodeWithText("Musterhilfe").assertIsDisplayed()
        app.screenshot("selection-senders")
        app.compose.onNodeWithText("Sender").performTextReplacement("musterHILFE ")
        app.compose.onNodeWithText("PDF name").assertTextContains("Spendenbrief Musterhilfe (2)")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Second letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Second letter.pdf")
        assertEquals("Spendenbrief", app.document("Second letter.pdf").kind)
        assertEquals("Musterhilfe", app.document("Second letter.pdf").sender)

        openDetails("Car policy.pdf")
        app.compose.onNodeWithText("Kind").performTextReplacement("versicherung")
        app.screenshot("selection-in-details")
        app.compose.onNodeWithText("Versicherungsschein").performClick()
        app.compose.onNodeWithText("Sender").performClick()
        app.compose.onNodeWithText("Musterhilfe").performClick()
        saveDetails()
        assertEquals("Versicherungsschein", app.document("Car policy.pdf").kind)
        assertEquals("Musterhilfe", app.document("Car policy.pdf").sender)
    }

    @Test
    fun aCorrectedSender_isSuggestedOnTheNextDocument() {
        app.openSampleArchive()
        app.finishScan { musterfunkBill(day = "02.03.2026") }
        app.waitForText("Recognized automatically, please check")
        app.compose.onNodeWithText("Sender").assertTextContains("Musterfunk Service")
        app.screenshot("learn-recognized-automatically")
        app.compose.onNodeWithText("Sender").performTextReplacement("Musterfunk")
        app.compose.onNodeWithText("Recognized automatically, please check").assertDoesNotExist()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Phone bill")
        app.screenshot("learn-corrected")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Phone bill.pdf")

        // The next one looks different, and only the web address says who it is from.
        app.finishScan { listOf("Mahnung", "Datum: 02.04.2026", "www.musterfunk.example/hilfe") }
        app.waitForText("Learned, recognized by musterfunk.example")
        app.compose.onNodeWithText("PDF name").assertTextContains("2026-04-02 Mahnung Musterfunk")
        app.screenshot("learn-suggested")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as 2026-04-02 Mahnung Musterfunk.pdf")
        assertEquals("Musterfunk", app.document("2026-04-02 Mahnung Musterfunk.pdf").sender)

        // It is offered even without a document that has it.
        listOf("Phone bill.pdf", "2026-04-02 Mahnung Musterfunk.pdf").forEach {
            openDetails(it)
            app.compose.onNodeWithText("Sender").performTextReplacement("Someone else")
            saveDetails()
        }
        app.finishScan { musterfunkBill(day = "02.05.2026") }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").performClick()
        app.compose.onNodeWithText("Someone else").assertIsDisplayed()
        app.screenshot("learn-selection-below-the-hint")
        app.compose.onNodeWithText("Sender").performTextReplacement("must")
        app.compose.onNodeWithText("Musterfunk").assertIsDisplayed()
        app.screenshot("learn-selection-narrowed")
    }

    @Test
    fun replacingALearnedSender_renamesItOrTellsItApart() {
        app.openSampleArchive()
        saveScanAs("Musterfunk Service", "First bill", listOf("www.musterfunk.example"))

        // All that Musterfunk Service is known by is on this page, so the user is renaming it.
        app.finishScan { musterfunkBill(day = "02.03.2026") }
        app.waitForText("Learned, recognized by musterfunk.example")
        app.screenshot("replace-1-suggested")
        saveScanAs("Musterfunk", "Second bill")
        assertEquals("Musterfunk Service", app.document("First bill.pdf").sender)
        app.finishScan { musterfunkBill(day = "02.04.2026") }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").assertTextContains("Musterfunk")
        app.screenshot("replace-2-renamed")
        app.compose.onNodeWithText("Cancel").performClick()

        // That IBAN is the user's own, and here it is on a direct debit from someone else.
        app.finishScan { shopBill }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").assertTextContains("Musterfunk")
        app.screenshot("replace-3-misled-by-iban")
        // Clearing the field teaches nothing, so the next suggestion is still the same.
        saveScanAs("", "Without sender")
        app.finishScan { shopBill }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        saveScanAs("Muster Shop", "Shoes")

        app.finishScan { listOf("Rechnung", "IBAN DE89 3704 0044 0532 0130 00") }
        app.waitForText("Sender")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "")
        app.screenshot("replace-4-iban-no-longer-used")
        app.compose.onNodeWithText("Cancel").performClick()

        app.finishScan { shopBill }
        app.waitForText("Learned, recognized by shop.example")
        app.compose.onNodeWithText("Sender").assertTextContains("Muster Shop")
        app.screenshot("replace-5-shop")
        app.compose.onNodeWithText("Cancel").performClick()

        app.finishScan { musterfunkBill(day = "02.05.2026") }
        app.waitForText("Learned, recognized by musterfunk.example")
        app.compose.onNodeWithText("Sender").assertTextContains("Musterfunk")
        app.screenshot("replace-6-musterfunk")
    }

    @Test
    fun aSenderTypedBeforeTheSuggestion_renamesNoLearnedSender() {
        app.openSampleArchive()
        saveScanAs("Stadtwerke", "Heating", ibanOnly)

        // The user's own IBAN again, on a direct debit from someone else.
        val page = CompletableDeferred<List<String>>()
        app.finishScan { page.await() }
        app.compose.onNodeWithText("Recognizing sender…").performTextReplacement("Muster Shop")
        page.complete(shopBill)
        app.waitForText("Sender")
        app.screenshot("typed-before-the-suggestion")
        saveScanAs("Muster Shop", "Shoes")

        // Both have the IBAN now, so it says nothing any more.
        app.finishScan { ibanOnly }
        app.waitForText("Sender")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "")
        app.compose.onNodeWithText("Cancel").performClick()
        app.finishScan { shopBill }
        app.waitForText("Learned, recognized by shop.example")
        app.compose.onNodeWithText("Sender").assertTextContains("Muster Shop")
    }

    @Test
    fun aReplacedSuggestion_renamesTheLearnedSenderAlsoAfterTurningThePhone() {
        app.openSampleArchive()
        saveScanAs("Musterfunk Service", "First bill", ibanOnly)

        app.finishScan { musterfunkBill(day = "02.03.2026") }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").performTextReplacement("Musterfunk")
        app.compose.activityRule.scenario.recreate()
        saveScanAs("Musterfunk", "Second bill")

        app.finishScan { ibanOnly }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").assertTextContains("Musterfunk")
    }

    @Test
    fun aCorrectedCase_countsAndIsSuggestedNextTime() {
        app.openSampleArchive()
        saveScanAs("vodafone", "First bill", ibanOnly)
        app.finishScan { ibanOnly }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Rechnung vodafone.pdf")
        assertEquals("vodafone", app.document("Rechnung vodafone.pdf").sender)

        app.finishScan { shopBill }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").assertTextContains("vodafone")
        // The whole word is deleted, the phone turned, and then it is typed again.
        app.compose.onNodeWithText("Sender").performTextReplacement("")
        app.compose.activityRule.scenario.recreate()
        app.waitForText("Sender")
        app.compose.onNodeWithText("Sender").performTextReplacement("Vodafone")
        app.compose.activityRule.scenario.recreate()
        app.waitForText("Sender")
        app.compose.onNodeWithText("PDF name").assertTextContains("Rechnung Vodafone (2)")
        app.screenshot("corrected-case-1-typed")
        saveScanAs("Vodafone", "Third bill")

        // Known by a mark of the third bill, so there is still only one learned sender.
        app.finishScan { shopBill }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").assertTextContains("Vodafone")
        app.screenshot("corrected-case-2-suggested")
        app.compose.onNodeWithText("Cancel").performClick()
        app.finishScan { listOf("www.shop.example") }
        app.waitForText("Learned, recognized by shop.example")
        app.compose.onNodeWithText("Cancel").performClick()

        // Typed into an empty field, any case takes the spelling of the entry.
        app.finishScan { listOf("Notiz") }
        app.waitForText("Sender")
        app.compose.onNodeWithText("Sender").assertTextEquals("Sender", "").performTextReplacement("vodafone")
        app.compose.onNodeWithText("PDF name").performTextReplacement("Note")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Note.pdf")
        assertEquals("Vodafone", app.document("Note.pdf").sender)

        // The first two bills still share the old spelling. Each can be corrected by itself.
        openDetails("First bill.pdf")
        app.compose.onNodeWithText("Sender").performTextReplacement("VODAFONE")
        saveDetails()
        assertEquals("VODAFONE", app.document("First bill.pdf").sender)
        assertEquals("vodafone", app.document("Rechnung vodafone.pdf").sender)
        app.compose.onNodeWithContentDescription("Settings").performClick()
        app.compose.onNodeWithText("Vodafone").performScrollTo().assertIsDisplayed()
        app.screenshot("corrected-case-3-learned-once")
        listOf("vodafone", "VODAFONE").forEach { app.compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun aCorrectedCase_isStillSuggestedOnceItsDocumentIsDeleted() {
        correctTheCaseAndDeleteThatDocument()

        app.finishScan { ibanOnly }
        app.waitForText("Learned, recognized by DE89 3704 0044 0532 0130 00")
        app.compose.onNodeWithText("Sender").assertTextContains("Vodafone")
        app.screenshot("corrected-case-4-suggested-after-deletion")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Rechnung Vodafone.pdf")
        assertEquals("Vodafone", app.document("Rechnung Vodafone.pdf").sender)
        assertEquals("vodafone", app.document("First bill.pdf").sender)
    }

    @Test
    fun aLearnedSenderTypedAsItIsLearned_keepsItsSpelling() {
        correctTheCaseAndDeleteThatDocument()

        // Nothing on this page is known yet, so there is no suggestion.
        saveScanAs("Vodafone", "Second bill", listOf("www.shop.example"))

        app.compose.onNodeWithContentDescription("Settings").performClick()
        app.compose.onNodeWithText("shop.example", substring = true).performScrollTo().assertIsDisplayed()
        app.compose.onNodeWithText("Vodafone").assertIsDisplayed()
        app.compose.onNodeWithText("vodafone").assertDoesNotExist()
    }

    /** Leaves "Vodafone" learned, and "First bill" as the only document from them, with "vodafone". */
    private fun correctTheCaseAndDeleteThatDocument() {
        app.openSampleArchive()
        saveScanAs("vodafone", "First bill", ibanOnly)
        saveScanAs("Vodafone", "Corrected bill", ibanOnly)
        app.compose.onNodeWithContentDescription("More options for Corrected bill.pdf").performClick()
        app.compose.onNodeWithText("Delete").performClick()
        app.compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        app.waitForText("Document deleted")
    }

    /** Fills in the dialog for a scan of [page], or the one that is open, and saves it. */
    private fun saveScanAs(sender: String, name: String, page: List<String>? = null) {
        page?.let { app.finishScan { it } }
        app.waitForText("Sender")
        app.compose.onNodeWithText("Sender").performTextReplacement(sender)
        app.compose.onNodeWithText("PDF name").performTextReplacement(name)
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as $name.pdf")
        assertEquals(sender.ifEmpty { null }, app.document("$name.pdf").sender)
    }

    private val ibanOnly = listOf("Rechnung", "IBAN DE89 3704 0044 0532 0130 00")

    private val shopBill = listOf("Rechnung", "www.shop.example", "IBAN DE89 3704 0044 0532 0130 00")

    private fun musterfunkBill(day: String) = listOf(
        "Musterfunk Service GmbH", "Rechnung Nr. 4711", "Rechnungsdatum: $day", "www.musterfunk.example",
        "IBAN DE89 3704 0044 0532 0130 00"
    )

    @Test
    @Config(qualifiers = "+de-rDE-h400dp")
    fun inGerman_theHintsAreGermanAndFitASmallScreen() {
        app.openSampleArchive()
        app.finishScan { musterfunkBill(day = "02.03.2026") }
        app.waitForText("Automatisch erkannt, bitte prüfen")
        app.screenshot("learn-recognized-german")
        app.compose.onNodeWithText("Abbrechen").performClick()
        saveScanInGerman("Musterfunk", musterfunkBill(day = "02.03.2026"))
        // Nothing on these pages points to anyone, so nothing is learned from them.
        listOf("Anderer Absender", "Dritter Absender").forEach { saveScanInGerman(it, listOf("Notiz")) }

        app.finishScan { listOf("www.musterfunk.example") }
        app.waitForText("Gelernt, erkannt an musterfunk.example")
        app.screenshot("learn-suggested-german")
        app.compose.onNodeWithText("Absender").performClick()
        app.compose.onNodeWithText("Anderer Absender").assertIsDisplayed()
        app.screenshot("learn-selection-on-a-small-screen")
    }

    private fun saveScanInGerman(sender: String, page: List<String>) {
        app.finishScan { page }
        app.waitForText("Absender")
        app.compose.onNodeWithText("Absender").performTextReplacement(sender)
        app.compose.onNodeWithText("PDF-Name").performScrollTo().performTextReplacement(sender)
        app.compose.onNodeWithText("Speichern").performClick()
        app.waitForText("Dokument gespeichert als $sender.pdf")
    }

    @Test
    fun aKindOfTheUsersOwn_leavesTheSelectionWithItsLastDocument() {
        app.openSampleArchive()
        listOf("Car policy.pdf", "Home contents.pdf").forEach {
            openDetails(it)
            app.compose.onNodeWithText("Kind").performTextReplacement("Spendenbrief")
            saveDetails()
        }

        openDetails("Car policy.pdf")
        app.compose.onNodeWithText("Kind").performTextReplacement("Rechnung")
        saveDetails()
        assertEquals(1, timesOffered("Spendenbrief"))

        app.compose.onNodeWithContentDescription("More options for Home contents.pdf").performClick()
        app.compose.onNodeWithText("Delete").performClick()
        app.compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        app.waitForText("Document deleted")
        assertEquals(0, timesOffered("Spendenbrief"))
    }

    /** How often the selection for a new scan lists [kind]. */
    private fun timesOffered(kind: String): Int {
        app.finishScan()
        app.waitForText("Kind")
        app.compose.onNodeWithText("Kind").performTextInput(kind.take(5))
        val offered = app.compose.onAllNodesWithText(kind).fetchSemanticsNodes().size
        app.compose.onNodeWithText("Cancel").performClick()
        return offered
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun inGerman_theSelectionOffersTheSameKinds() {
        app.openSampleArchive()
        app.finishScan()
        app.waitForText("Art")
        app.compose.onNodeWithText("Art").performTextReplacement("kündig")
        app.screenshot("selection-german")
        app.compose.onNodeWithText("Kündigung").performClick()
        app.compose.onNodeWithText("Art").assertTextContains("Kündigung")
    }

    @Test
    fun scanningWithoutADate_leavesTheDateEmpty() {
        app.openSampleArchive()
        app.finishScan { listOf("Handwritten note") }
        app.waitForText("Set document date")
        app.screenshot("no-date-recognized")
    }

    @Test
    fun settings_showTheInstalledVersion() {
        app.openSampleArchive()
        app.compose.onNodeWithContentDescription("Settings").performClick()
        app.screenshot("settings")

        val activity = app.compose.activity
        val installed = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        app.compose.onNodeWithText("Version $installed").assertIsDisplayed()
    }
}
