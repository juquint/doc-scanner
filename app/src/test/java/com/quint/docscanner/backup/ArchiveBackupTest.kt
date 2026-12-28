package com.quint.docscanner.backup

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.acceptance.SampleArchive
import com.quint.docscanner.acceptance.SampleArchiveProvider
import com.quint.docscanner.acceptance.SampleBackupLocation
import com.quint.docscanner.acceptance.SampleStorage
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderUnconfirmedException
import com.quint.docscanner.data.hasLastingAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** Backs up the sample archive to a stand-in for a network drive, without waiting for Android to start a run. */
@RunWith(AndroidJUnit4::class)
class ArchiveBackupTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var archive: SampleArchive
    private lateinit var location: SampleBackupLocation
    private lateinit var repository: ArchiveRepository
    private lateinit var backup: ArchiveBackup
    private var now = System.currentTimeMillis()
    private val scheduler = RecordingScheduler()

    @Before
    fun openArchive() {
        forgetProcessSingletons()
        archive = SampleArchive(temporaryFolder.root)
        location = SampleBackupLocation(temporaryFolder.root)
        repository = ArchiveRepository(app)
        backup = ArchiveBackup(app, scheduler, PATIENCE) { now }
        selectArchive(archive.uri)
    }

    @Test
    fun theFirstRun_copiesEveryDocumentWithItsDetails() = runBlocking {
        repository.updateDocumentDetails(
            archive.uri, document("Car policy"), DocumentDetails(LocalDate.of(2026, 3, 1), "Police", "Musterversicherung")
        )
        backup.chooseLocation(location.uri)
        assertEquals(5, status().waitingDocuments)
        assertNull(status().lastSuccessAt)

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files())
        ARCHIVED_FILES.forEach { path ->
            assertArrayEquals(archive.file(path).readBytes(), location.file(path).readBytes())
        }
        val data = location.data()
        assertEquals(
            listOf("Insurance" to FolderColor.BLUE, "Medical" to FolderColor.GREEN,
                "Receipts" to FolderColor.YELLOW, "Taxes" to FolderColor.RED),
            data.folders.map { it.name to it.color }
        )
        assertEquals(ARCHIVED_FILES, data.documents.map { it.path }.toSet())
        val policy = data.documents.single { it.name == "Car policy.pdf" }
        assertEquals(LocalDate.of(2026, 3, 1), policy.documentDate)
        assertEquals("Police", policy.kind)
        assertEquals("Musterversicherung", policy.sender)
        assertUpToDate()
        assertNotNull(status().lastSuccessAt)
    }

    @Test
    fun afterTheLocationWasUnreachable_theNextRunCatchesUp() = runBlocking {
        backUpEverything()
        val lastSuccess = status().lastSuccessAt
        location.storage.isUnreachable = true
        saveScan("Letter")
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car policy"), "Car")

        assertFalse(run())
        assertEquals(2, status().waitingDocuments)
        assertEquals(BackupProblem.NOT_REACHABLE, status().problem)
        assertNotNull(status().problemDetail)
        assertEquals(lastSuccess, status().lastSuccessAt)

        location.storage.isUnreachable = false
        assertTrue(run())
        assertEquals(
            ARCHIVED_FILES - "Insurance/Car policy.pdf" + "Insurance/Car.pdf" + "Insurance/Letter.pdf",
            location.files()
        )
        assertUpToDate()
    }

    @Test
    fun aCopyThatDidNotArriveWhole_isNotCountedAndIsMadeAgain() = runBlocking {
        backUpEverything()
        saveScan("Letter")
        location.storage.losesWrites = true

        assertFalse(run())
        assertEquals(1, status().waitingDocuments)
        assertEquals(ARCHIVED_FILES, location.files())

        location.storage.losesWrites = false
        assertTrue(run())
        assertArrayEquals(
            archive.file("Insurance/Letter.pdf").readBytes(), location.file("Insurance/Letter.pdf").readBytes()
        )
        assertUpToDate()
    }

    @Test
    fun whatAStoppedAppLeftBehind_isReplaced() = runBlocking {
        backup.chooseLocation(location.uri)
        location.file("Insurance").mkdir()
        location.file("Insurance/old" + BackupStorage.UNFINISHED).writeText("%PDF half")

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files())
        assertUpToDate()
    }

    @Test
    fun aCopyDeletedInTheLocation_isMadeAgain() = runBlocking {
        backUpEverything()
        location.file("Taxes").deleteRecursively()

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files())
    }

    @Test
    fun aCopyChangedInTheLocation_staysAndGetsANewOneBesideIt() = runBlocking {
        backUpEverything()
        location.file("Insurance/Car policy.pdf").writeText("with my notes")
        // As when a program on the PC still has it open.
        location.storage.undeletable += "Insurance/Car policy.pdf"

        repeat(2) { assertTrue(run()) }

        assertEquals("with my notes", location.file("Insurance/Car policy.pdf").readText())
        assertEquals(ARCHIVED_FILES + "Insurance/Car policy (2).pdf", location.files())
        assertEquals(
            "Insurance/Car policy (2).pdf",
            location.data().documents.single { it.name == "Car policy.pdf" }.path
        )
    }

    @Test
    fun aCopyChangedDuringARun_stays() = runBlocking {
        backUpEverything()
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car policy"), "Car")
        archive.file("Insurance/Home contents.pdf").writeText("%PDF a new version")
        document("Home contents")
        // Both are old copies that this run is about to delete.
        val changed = listOf("Insurance/Car policy.pdf", "Insurance/Home contents.pdf")
        location.storage.onWrite = { changed.forEach { location.file(it).writeText("with my notes") } }
        run()
        location.storage.onWrite = {}

        assertTrue(run())

        changed.forEach { assertEquals("with my notes", location.file(it).readText()) }
        assertEquals("%PDF a new version", location.file("Insurance/Home contents (2).pdf").readText())
        assertEquals(ARCHIVED_FILES + "Insurance/Car.pdf" + "Insurance/Home contents (2).pdf", location.files())
        assertUpToDate()
    }

    @Test
    fun anOldCopyThatIsStillOpen_isDeletedLater() = runBlocking {
        backUpEverything()
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car policy"), "Car")
        location.storage.undeletable += "Insurance/Car policy.pdf"
        // Backed up, but it wants to be run again.
        assertFalse(run())
        assertTrue(status().hasLeftovers)
        val retries = scheduler.retries
        backup.retryNow()
        assertEquals(retries + 1, scheduler.retries)
        assertEquals(ARCHIVED_FILES + "Insurance/Car.pdf", location.files())
        assertUpToDate()

        // Renamed again while the first copy is still open.
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car"), "Vehicle")
        assertFalse(run())
        assertEquals(ARCHIVED_FILES + "Insurance/Car.pdf", location.files())

        location.storage.undeletable.clear()
        assertTrue(run())
        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf" + "Insurance/Vehicle.pdf", location.files())
    }

    @Test
    fun aChangedPdfWhoseCopyIsStillOpen_leavesNothingUnfinished() = runBlocking {
        backUpEverything()
        archive.file("Insurance/Car policy.pdf").writeText("%PDF a new version")
        document("Car policy")
        location.storage.undeletable += "Insurance/Car policy.pdf"
        assertFalse(run())
        assertEquals(ARCHIVED_FILES, location.files())
        assertEquals(1, status().waitingDocuments)

        location.storage.undeletable.clear()
        assertTrue(run())
        assertEquals("%PDF a new version", location.file("Insurance/Car policy.pdf").readText())
    }

    @Test
    fun aDocumentWithAVeryLongName_isBackedUp() = runBlocking {
        backUpEverything()
        val name = "n".repeat(250)
        saveScan(name)

        assertTrue(run())

        assertTrue(location.file("Insurance/$name.pdf").exists())
    }

    @Test
    fun aFileAtTheOldNameOfARenamedDocument_staysUntouched() = runBlocking {
        backUpEverything()
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car policy"), "Car")
        saveScan("Letter")
        // Enough for the data file, the page and one of the two PDFs, so the old copy cannot be cleared away yet.
        location.storage.writesLeft = 3
        assertFalse(run())
        assertTrue("Insurance/Car.pdf" in location.files())
        location.storage.writesLeft = null
        location.storage.isUnreachable = false
        location.file("Insurance/Car policy.pdf").writeText("my own")

        assertTrue(run())

        assertEquals("my own", location.file("Insurance/Car policy.pdf").readText())
        assertEquals(ARCHIVED_FILES + "Insurance/Car.pdf" + "Insurance/Letter.pdf", location.files())
    }

    @Test
    fun aRenamedDocument_leavesNoCopyUnderItsOldName() = runBlocking {
        backUpEverything()
        val folder = ArchiveFolder("Insurance")
        repository.renameDocument(archive.uri, folder, document("Car policy"), "Car")
        // Only the new copy fails, and the document is renamed again before the next run.
        location.storage.losesWrites = true
        assertFalse(run())
        assertEquals(ARCHIVED_FILES, location.files())
        // The data file could not be replaced either.
        assertEquals(ARCHIVED_FILES, location.data().documents.map { it.path }.toSet())
        location.storage.losesWrites = false
        repository.renameDocument(archive.uri, folder, document("Car"), "Vehicle")

        assertTrue(run())

        val expected = ARCHIVED_FILES - "Insurance/Car policy.pdf" + "Insurance/Vehicle.pdf"
        assertEquals(expected, location.files())
        assertEquals(expected, location.data().documents.map { it.path }.toSet())

        repository.renameDocument(archive.uri, folder, document("Vehicle"), "Car policy")
        assertTrue(run())
        assertEquals(ARCHIVED_FILES, location.files())
    }

    @Test
    fun aNameThatChangesOnlyItsCase_isChangedInTheLocationToo() = runBlocking {
        location.storage.ignoresCase = true
        backUpEverything()
        // Outside the app the archive's storage may do this, and the app keeps the document's row.
        val policy = document("Car policy")
        val row = metadata().findByUri(archive.uri.toString(), policy.uri.toString())!!
        metadata().update(row.copy(name = "car policy.pdf", updatedAt = row.updatedAt + 1))

        assertTrue(run())

        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf" + "Insurance/car policy.pdf", location.files())
    }

    @Test
    fun changedDetailsAndColours_reachTheLocationWithoutCopyingPdfsAgain() = runBlocking {
        backUpEverything()
        repository.updateDocumentDetails(archive.uri, document("Car policy"), DocumentDetails(LocalDate.of(2020, 1, 2)))
        repository.updateFolderColor(archive.uri, ArchiveFolder("Insurance"), FolderColor.PINK)
        assertEquals(1, status().waitingDocuments)
        assertEquals(2, status().outstanding.size)
        val writesBefore = location.storage.writes

        assertTrue(run())

        // The data file and the page.
        assertEquals(writesBefore + 2, location.storage.writes)
        val data = location.data()
        assertEquals(LocalDate.of(2020, 1, 2), data.documents.single { it.name == "Car policy.pdf" }.documentDate)
        assertEquals(FolderColor.PINK, data.folders.single { it.name == "Insurance" }.color)
        assertUpToDate()
    }

    @Test
    fun filesTheAppDidNotPutThere_stayUntouched() = runBlocking {
        val own = mapOf(
            "Insurance/Car policy.pdf" to "my own", "Insurance/car.PDF" to "mine too", "notes.txt" to "notes"
        )
        location.file("Insurance").mkdir()
        own.forEach { (path, text) -> location.file(path).writeText(text) }
        backUpEverything()

        assertEquals(ARCHIVED_FILES + own.keys + "Insurance/Car policy (2).pdf", location.files())
        assertEquals(
            "Insurance/Car policy (2).pdf",
            location.data().documents.single { it.name == "Car policy.pdf" }.path
        )

        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car policy"), "Car")
        assertTrue(run())
        assertEquals(ARCHIVED_FILES + own.keys + "Insurance/Car (2).pdf", location.files())
        own.forEach { (path, text) -> assertEquals(text, location.file(path).readText()) }
    }

    @Test
    fun aBackupFromAnotherPhone_isOnlyOfferedAndStaysAsItIs() = runBlocking {
        backUpEverything()
        val before = location.file(BackupData.FILE_NAME).readText()
        // What a new phone has after Android transferred the app's data to it.
        File(app.noBackupFilesDir, "backup-phone-id").delete()

        app.contentResolver.releasePersistableUriPermission(location.uri, ACCESS)

        saveScan("Letter")
        assertNull(backup.status.first())
        assertTrue(run())
        assertEquals(5, backup.chooseLocation(location.uri)?.documents)
        assertNull(backup.status.first())
        backup.declineRestore(location.uri)

        assertEquals(before, location.file(BackupData.FILE_NAME).readText())
        assertEquals(ARCHIVED_FILES, location.files())
        assertFalse(app.contentResolver.hasLastingAccess(location.uri))
    }

    @Test
    fun ifAnotherPhoneHasTakenOverTheFolder_nothingIsWrittenThere() = runBlocking {
        backUpEverything()
        val foreign = location.data().copy(backupId = "another phone").toJson(Instant.EPOCH)
        location.file(BackupData.FILE_NAME).writeText(foreign)
        saveScan("Letter")

        assertFalse(run())

        assertEquals(BackupProblem.OTHER_BACKUP, status().problem)
        assertEquals(foreign, location.file(BackupData.FILE_NAME).readText())
        assertEquals(ARCHIVED_FILES, location.files())
    }

    @Test
    fun aDamagedDataFile_isRefused() = runBlocking {
        location.file(BackupData.FILE_NAME).writeText("{ \"format\": 1,")

        assertRefused(location.uri)

        assertEquals("{ \"format\": 1,", location.file(BackupData.FILE_NAME).readText())
    }

    @Test
    fun theArchiveItself_orAFolderInsideOrAroundIt_isRefused(): Unit = runBlocking {
        assertRefused(archive.uri)
        assertRefused(archiveFolder("Insurance"))

        selectArchive(archiveFolder("Insurance"))
        assertRefused(archive.uri)
        assertFalse(archive.file(BackupData.FILE_NAME).exists())
        // A neighbour whose name starts alike is neither.
        archive.file("Insurance old").mkdir()
        backup.chooseLocation(archiveFolder("Insurance old"))
    }

    @Test
    fun theArchiveUnderAnotherAddress_orAFolderInIt_isRefusedAndLeftClean() = runBlocking {
        val authority = "com.quint.docscanner.samefolder"
        SampleArchiveProvider.start(authority, SampleStorage(archive.directory))

        repeat(2) { assertRefused(DocumentsContract.buildTreeDocumentUri(authority, SampleArchiveProvider.ROOT_ID)) }
        assertRefused(DocumentsContract.buildTreeDocumentUri(authority, "Insurance"))

        val files = archive.directory.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(archive.directory).invariantSeparatorsPath }.toSet()
        assertEquals(ARCHIVED_FILES, files)
    }

    @Test
    fun anArchiveThatHoldsAnOldBackup_canBeBackedUpElsewhere() = runBlocking {
        backUpEverything()
        backup.removeLocation()
        // As the user may do to restore documents by hand.
        location.directory.copyRecursively(archive.file("Restored"))
        location.directory.listFiles().orEmpty().forEach { it.deleteRecursively() }

        backup.chooseLocation(location.uri)

        assertTrue(run())
    }

    @Test
    fun aLocationWhereNothingCanBeWritten_isRefusedEveryTime() = runBlocking {
        location.storage.losesWrites = true

        repeat(2) {
            assertRefused(location.uri)
        }
        assertEquals(emptySet<String>(), location.files())
    }

    @Test
    fun whileTheArchiveCannotBeRead_noNewLocationIsAccepted(): Unit = runBlocking {
        archive.makeUnlistable("Taxes")
        assertRefused(location.uri)
        archive.makeReadable()
        archive.makeStillLoading("Taxes")
        assertRefused(location.uri)
        assertEquals(emptyList<String>(), location.directory.list().orEmpty().toList())

        archive.makeReadable()
        backup.chooseLocation(location.uri)
    }

    @Test
    fun mobileDataSwitchedOffWhileALocationIsChecked_staysOff() = runBlocking {
        backUpEverything()
        backup.allowMobileData(true)
        archive.makeSlow("Taxes")
        val other = otherLocation("Other location")
        val choice = async(Dispatchers.IO) { backup.chooseLocation(other) }
        while (!archive.isListingWaiting()) delay(10)

        backup.allowMobileData(false)
        archive.makeReadable()
        choice.await()

        assertFalse(status().allowsMobileData)
        assertEquals(false, scheduler.lastAllowsMobileData)
    }

    @Test
    fun anUnfinishedDataFileOfALaterVersion_isRefusedAndStays() = runBlocking {
        val unfinished = location.file(BackupData.FILE_NAME + BackupStorage.UNFINISHED)
        unfinished.writeText("{ \"format\": 2 }")

        assertRefused(location.uri)

        assertEquals("{ \"format\": 2 }", unfinished.readText())
    }

    @Test
    fun aLocationThatIsRemovedAndChosenAgain_keepsItsCopies() = runBlocking {
        backUpEverything()
        backup.removeLocation()
        assertNull(backup.status.first())
        assertEquals(ARCHIVED_FILES, location.files())
        val writesBefore = location.storage.writes

        backup.chooseLocation(location.uri)
        assertTrue(run())

        assertEquals(writesBefore, location.storage.writes)
        assertEquals(ARCHIVED_FILES, location.files())
        assertUpToDate()
    }

    @Test
    fun aLocationChosenAgain_receivesWhatHadFailedBefore() = runBlocking {
        backUpEverything()
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car policy"), "Car")
        archive.file("Insurance/Home contents.pdf").writeText("%PDF a new version")
        document("Home contents")
        // Only the PDFs are too large for the space that is left.
        location.storage.losesPdfs = true
        assertFalse(run())
        assertEquals(
            setOf("Car.pdf", "Home contents.pdf"),
            location.data().documents.filter { it.isOutdated }.map { it.name }.toSet()
        )
        location.storage.losesPdfs = false

        backup.removeLocation()
        backup.chooseLocation(location.uri)
        assertEquals(5, status().waitingDocuments)
        assertTrue(run())

        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf" + "Insurance/Car.pdf", location.files())
        assertEquals("%PDF a new version", location.file("Insurance/Home contents.pdf").readText())
        assertTrue(location.data().documents.none { it.isOutdated })
    }

    @Test
    fun theSameBackupUnderAnotherAddress_isContinuedFromItsDataFile() = runBlocking {
        backUpEverything()
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document("Car policy"), "Car")
        location.storage.losesPdfs = true
        assertFalse(run())
        assertTrue(location.data().documents.single { it.name == "Car.pdf" }.isOutdated)
        val authority = "com.quint.docscanner.movedbackup"
        val moved = SampleStorage(location.directory)
        SampleArchiveProvider.start(authority, moved)

        backup.chooseLocation(DocumentsContract.buildTreeDocumentUri(authority, SampleArchiveProvider.ROOT_ID))
        assertTrue(run())

        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf" + "Insurance/Car.pdf", location.files())
        // The renamed PDF, the data file and the page.
        assertEquals(3, moved.writes)
        assertUpToDate()
    }

    @Test
    fun aDataFileThatWasNotRenamedInTime_getsItsName() = runBlocking {
        backUpEverything()
        val name = BackupData.FILE_NAME
        assertTrue(location.file(name).renameTo(location.file(name + BackupStorage.UNFINISHED)))

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files())
        assertEquals(ARCHIVED_FILES, location.data().documents.map { it.path }.toSet())
    }

    @Test
    fun aFileAddedAfterAFailedUpload_staysUntouched() = runBlocking {
        backUpEverything()
        saveScan("Letter")
        location.storage.losesWrites = true
        assertFalse(run())
        location.storage.losesWrites = false
        location.file("Insurance/Letter.pdf").writeText("my own")

        assertTrue(run())

        assertEquals("my own", location.file("Insurance/Letter.pdf").readText())
        assertEquals(ARCHIVED_FILES + "Insurance/Letter.pdf" + "Insurance/Letter (2).pdf", location.files())
    }

    @Test
    fun aFileAddedAfterTheConnectionBrokeWhileNaming_staysUntouched() = runBlocking {
        backUpEverything()
        saveScan("Letter")
        location.storage.failsWhenNamingPdf = true
        assertFalse(run())
        location.storage.failsWhenNamingPdf = false
        location.storage.isUnreachable = false
        location.file("Insurance/Letter.pdf").writeText("a file of my own")

        assertTrue(run())

        assertEquals("a file of my own", location.file("Insurance/Letter.pdf").readText())
        assertEquals(ARCHIVED_FILES + "Insurance/Letter.pdf" + "Insurance/Letter (2).pdf", location.files())
    }

    @Test
    fun aDamagedCopyThatCannotBeReplaced_isNeverCountedAsBackedUp() = runBlocking {
        backUpEverything()
        location.file("Insurance/Car policy.pdf").writeText("broken")
        location.storage.losesPdfs = true
        assertFalse(run())
        assertEquals(1, status().waitingDocuments)
        assertEquals(BackupProblem.NOT_WRITABLE, status().problem)
        assertEquals(4, location.data().documents.size)
        location.storage.losesPdfs = false

        backup.removeLocation()
        backup.chooseLocation(location.uri)
        assertTrue(run())

        assertArrayEquals(
            archive.file("Insurance/Car policy.pdf").readBytes(),
            location.file("Insurance/Car policy (2).pdf").readBytes()
        )
        assertUpToDate()
    }

    @Test
    fun aLocationChosenAgainAfterAnInterruptedFirstRun_getsNoSecondCopies() = runBlocking {
        backup.chooseLocation(location.uri)
        location.storage.writesLeft = 5
        assertFalse(run())
        assertEquals(3, location.files().count { it.endsWith(".pdf") })
        location.storage.writesLeft = null
        location.storage.isUnreachable = false

        backup.removeLocation()
        backup.chooseLocation(location.uri)
        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files())
        assertUpToDate()
    }

    @Test
    fun aFileChangedWhileTheLocationWasRemoved_staysUntouched() = runBlocking {
        backUpEverything()
        backup.removeLocation()
        location.file("Insurance/Car policy.pdf").writeText("my own")

        backup.chooseLocation(location.uri)
        assertTrue(run())

        assertEquals("my own", location.file("Insurance/Car policy.pdf").readText())
        assertEquals(ARCHIVED_FILES + "Insurance/Car policy (2).pdf", location.files())
    }

    @Test
    fun aCutOffDataFile_doesNotBlockTheBackup() = runBlocking {
        backUpEverything()
        val name = BackupData.FILE_NAME
        location.file(name).delete()
        location.file(name + BackupStorage.UNFINISHED).writeText("{ \"format\": 1,")
        archive.makeUnlistable()
        assertFalse(run())
        archive.makeReadable()

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.data().documents.map { it.path }.toSet())
        assertEquals(ARCHIVED_FILES, location.files())
    }

    @Test
    fun aLeftoverThatCannotBeDeleted_holdsUpNothing() = runBlocking {
        backup.chooseLocation(location.uri)
        location.file("Insurance").mkdir()
        val leftover = "Insurance/old" + BackupStorage.UNFINISHED
        location.file(leftover).writeText("%PDF half")
        location.storage.undeletable += leftover

        assertTrue(run())

        assertEquals(ARCHIVED_FILES + leftover, location.files())
    }

    @Test
    fun aPdfThatIsStillInUseAfterClosing_isNamedLater() = runBlocking {
        backUpEverything()
        saveScan("Letter")
        location.storage.refusedNamings = 2

        assertTrue(run())

        assertEquals(ARCHIVED_FILES + "Insurance/Letter.pdf", location.files())
        assertUpToDate()
    }

    @Test
    fun aHelperAppThatAnswersWithTheOldAddress_isNoProblem() = runBlocking {
        location.storage.answersWithOldId = true

        backUpEverything()

        assertEquals(ARCHIVED_FILES, location.files())
        assertUpToDate()
    }

    @Test
    fun anOldCopyWhoseDeletionOnlySeemsToSucceed_isNotTakenForTheNewOne() = runBlocking {
        backUpEverything()
        archive.file("Insurance/Car policy.pdf").writeText("%PDF a new version")
        document("Car policy")
        location.storage.undeletable += "Insurance/Car policy.pdf"
        location.storage.pretendsDeleting = true

        assertFalse(run())
        assertEquals(1, status().waitingDocuments)

        location.storage.undeletable.clear()
        assertTrue(run())
        assertEquals("%PDF a new version", location.file("Insurance/Car policy.pdf").readText())
    }

    @Test
    fun whatHasArrivedBeforeTheConnectionBroke_isNotSentAgain() = runBlocking {
        backup.chooseLocation(location.uri)
        location.storage.writesLeft = 5
        assertFalse(run())
        assertEquals(BackupProblem.NOT_REACHABLE, status().problem)
        val writesBefore = location.storage.writes
        location.storage.writesLeft = null
        location.storage.isUnreachable = false

        assertTrue(run())

        // The two missing PDFs, and the data file and the page before and after them.
        assertEquals(writesBefore + 6, location.storage.writes)
        assertUpToDate()
    }

    @Test
    fun detailsChangedAfterThePdfHasArrived_stillWait() = runBlocking {
        backup.chooseLocation(location.uri)
        location.storage.writesLeft = 5
        assertFalse(run())
        assertEquals(5, status().waitingDocuments)
        repository.updateDocumentDetails(archive.uri, document("Car policy"), DocumentDetails(kind = "Police"))
        assertEquals(5, status().waitingDocuments)
    }

    /**
     * One access after the other fails while a run replaces, renames, adds and deletes PDFs. Whatever a run
     * reports as done must be there, and the next ones must clean up without a second copy.
     */
    @Test
    fun anInterruptionAtAnyAccess_leavesNothingWrongBehind() = runBlocking {
        backUpEverything()
        location.file("Insurance/mine.txt").writeText("my own")
        var round = 0
        for (losesOnlyAnswers in listOf(false, true)) for (length in listOf(1, 2, 4)) {
            var failing = 1
            do {
                round++
                val names = documentNames()
                archive.file("Insurance/Home contents.pdf").writeText("%PDF " + "x".repeat(round))
                val renamed = names.first { it.startsWith("Car") }.removeSuffix(".pdf")
                repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document(renamed), "Car $round")
                repository.updateDocumentDetails(
                    archive.uri, document("Home contents"), DocumentDetails(kind = "Kind $round")
                )
                // The same name and size each time, so the copies are easy to mistake for each other.
                if (round > 1) delete("Added")
                saveScan("Added")
                var access = 0
                location.storage.losesOnlyAnswers = losesOnlyAnswers
                location.storage.fails = { ++access in failing until failing + length }

                val case = "access $failing, $length failures, only answers: $losesOnlyAnswers"
                var runs = 0
                while (!run()) assertTrue(case, ++runs < 5)
                location.storage.fails = { false }
                assertBackupIsTrue(case)
                // What a run could not clear away is left for the next one.
                assertTrue(case, run())
                assertBackupIsTrue(case)
                val (trash, others) = location.files().partition { it.startsWith("$TRASH/") }
                assertEquals(case, archivedFiles() + "Insurance/mine.txt", others.toSet())
                assertEquals(case, trash.toSet(), location.data().trash.map { it.path }.toSet())
                assertEquals(case, round - 1, trash.size)
                val wasReached = access >= failing
                failing++
            } while (wasReached)
        }
        assertTrue("Only $round rounds", round > 60)
    }

    private suspend fun assertBackupIsTrue(case: String) {
        assertEquals(case, emptySet<OutstandingChange>(), status().outstanding)
        val data = location.data()
        assertEquals(case, archivedFiles(), data.documents.map { "${it.folder}/${it.name}" }.toSet())
        data.documents.forEach {
            assertFalse(case, it.isOutdated)
            assertEquals(
                case, archive.file("${it.folder}/${it.name}").readText(), location.file(it.path).readText()
            )
        }
    }

    private fun archivedFiles(): Set<String> = archive.directory.walkTopDown().filter { it.isFile }
        .map { it.relativeTo(archive.directory).invariantSeparatorsPath }.toSet()

    private suspend fun documentNames() =
        repository.listDocuments(archive.uri, ArchiveFolder("Insurance")).entries.map { it.name }

    @Test
    fun aShortInterruption_isNotReportedAsADamagedOrFullLocation() = runBlocking {
        backUpEverything()
        for (failing in 1..25) {
            location.storage.fails = { false }
            saveScan("Letter $failing")
            var access = 0
            // The access fails, and the look whether the location answers does too.
            location.storage.fails = { ++access in failing..failing + 1 }
            if (!run()) {
                val status = status()
                // If only the page is missing, every document is backed up and there is nothing to report.
                val isOnlyThePage = status.outstanding.singleOrNull() is OutstandingChange.Page
                val expected = if (isOnlyThePage) null else BackupProblem.NOT_REACHABLE
                assertEquals("access $failing", expected, status.problem)
            }
        }
    }

    @Test
    fun ifSeveralPdfsDoNotArrive_theRunEndsEarlyAndTheNextBeginsWithOthers() = runBlocking {
        backup.chooseLocation(location.uri)
        location.storage.losesPdfs = true

        assertFalse(run(attempt = 0))

        assertEquals(BackupProblem.NOT_WRITABLE, status().problem)
        assertTrue(status().problemDetail!!.contains("Document 1 of 5"))
        // The data file, once when choosing and once in the run, the page, and three PDFs.
        assertEquals(6, location.storage.writes)
        val tried = location.storage.writes
        // Only the first two of this run get through.
        location.storage.onWrite = {
            location.storage.losesPdfs = location.storage.writes - tried > 2
        }
        assertFalse(run(attempt = 1))
        assertEquals(
            setOf("Insurance/Home contents.pdf", "Medical/Vaccination record.pdf"),
            location.files()
        )
    }

    @Test
    fun aDocumentThatEndsEveryRun_doesNotKeepOthersWaiting() = runBlocking {
        backUpEverything()
        listOf("A large one", "Second", "Third").forEach { saveScan(it) }
        location.storage.losesConnectionAt = BackupStorage.unfinishedPrefix("Insurance/A large one.pdf")

        repeat(3) { attempt ->
            assertFalse(run(attempt))
            location.storage.isUnreachable = false
        }

        assertEquals(ARCHIVED_FILES + "Insurance/Second.pdf" + "Insurance/Third.pdf", location.pdfs())
        assertEquals(1, status().waitingDocuments)
    }

    @Test
    fun aLostAnswerWhileAFolderIsCreated_leadsToNoSecondFolder() = runBlocking {
        backUpEverything()
        repository.createFolder(archive.uri, "New")
        saveScan("Letter", folder = "New")
        saveScan("Second", folder = "New")
        location.storage.lostFolderAnswers = 1

        assertTrue(run())

        assertEquals(archivedFiles(), location.files())
        assertEquals(1, location.directory.list().orEmpty().count { it.startsWith("New") })
    }

    /** A run in between must not leave out an empty folder for good. */
    @Test
    fun aFolderThatIsOnlyConfirmedLater_isBackedUp() = runBlocking {
        backUpEverything()
        archive.storage.beforeCreatingFolder = {
            archive.makeUnlistable()
            throw IllegalStateException("Connection lost")
        }
        val attempt = try {
            repository.createFolder(archive.uri, "Travel", FolderColor.PINK)
            throw AssertionError("Should not be confirmed")
        } catch (error: FolderUnconfirmedException) {
            error.attempt
        }
        archive.makeReadable()
        assertUpToDate()
        assertTrue(run())

        // The network drive only now shows what it was asked to create.
        archive.file("Travel").mkdir()
        repository.createFolder(archive.uri, "Travel", FolderColor.PINK, attempt)
        assertEquals(1, status().outstanding.size)
        assertTrue(run())

        assertEquals(FolderColor.PINK, location.data().folders.single { it.name == "Travel" }.color)
        assertUpToDate()
    }

    private fun SampleBackupLocation.pdfs() = files().filterNot { it.endsWith(BackupStorage.UNFINISHED) }.toSet()

    @Test
    fun aTimeout_isShownAsSuch() = runBlocking {
        backUpEverything()
        BackupRunner(app, PATIENCE) { now }.reportTimeout()
        assertEquals(BackupProblem.TOOK_TOO_LONG, status().problem)
    }

    @Test
    fun openingTheApp_startsAFailedBackupAgain() = runBlocking {
        backup.retryNow()
        assertEquals(0, scheduler.retries)
        backUpEverything()
        backup.retryNow()
        assertEquals(0, scheduler.retries)

        location.storage.isUnreachable = true
        assertFalse(run())
        backup.retryNow()

        assertEquals(1, scheduler.retries)
    }

    @Test
    fun switchingTheArchiveWhileALocationIsChecked_startsNoRunWithItsSetting() = runBlocking {
        backUpEverything()
        backup.allowMobileData(true)
        archive.makeSlow("Taxes")
        val other = otherLocation("Other location")
        val choice = async(Dispatchers.IO) { backup.chooseLocation(other) }
        while (!archive.isListingWaiting()) delay(10)
        scheduler.lastAllowsMobileData = null

        selectArchive(archiveFolder("Insurance"))
        archive.makeReadable()
        choice.await()

        assertNull(scheduler.lastAllowsMobileData)
    }

    @Test
    fun aFullLocation_isNotReportedAsUnreachable() = runBlocking {
        backUpEverything()
        repository.updateFolderColor(archive.uri, ArchiveFolder("Insurance"), FolderColor.PINK)
        location.storage.losesWrites = true

        assertFalse(run())

        assertEquals(BackupProblem.NOT_WRITABLE, status().problem)
    }

    @Test
    fun aLargePdf_mayTakeAWhileToArrive() = runBlocking {
        backUpEverything()
        saveScan("Letter")
        // Every look at it finds one byte more.
        location.storage.arrivingBytes = 1

        assertTrue(run())

        assertTrue(location.file("Insurance/Letter.pdf").exists())
    }

    @Test
    fun aDeletedDocument_goesToTheTrashAndLeavesItAfter30Days() = runBlocking {
        backUpEverything()
        val content = location.file("Insurance/Car policy.pdf").readText()
        delete("Car policy")
        assertEquals(0, status().waitingDocuments)
        assertEquals(1, status().outstanding.size)

        assertTrue(run())

        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf" + "$TRASH/Car policy.pdf", location.files())
        assertEquals(content, location.file("$TRASH/Car policy.pdf").readText())
        assertUpToDate()
        val data = location.data()
        assertTrue(data.documents.none { it.name == "Car policy.pdf" })
        val trashed = data.trash.single()
        assertEquals(listOf("Insurance", "Car policy.pdf"), listOf(trashed.folder, trashed.name))

        now += 29 * DAY
        assertTrue(run())
        assertTrue(location.file("$TRASH/Car policy.pdf").exists())
        now += DAY
        assertTrue(run())
        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf", location.files())
        assertEquals(emptyList<TrashedDocument>(), location.data().trash)
        assertNull(BackupRunner(app, PATIENCE) { now }.nextExpiry())
    }

    @Test
    fun aNewDocumentWithTheNameOfADeletedOne_takesItsPlace() = runBlocking {
        backUpEverything()
        repeat(2) {
            delete("Car policy")
            saveScan("Car policy")
            assertTrue(run())
        }

        assertEquals(ARCHIVED_FILES + "$TRASH/Car policy.pdf" + "$TRASH/Car policy (2).pdf", location.files())
        assertEquals("%PDF Car policy", location.file("Insurance/Car policy.pdf").readText())
        assertUpToDate()
    }

    @Test
    fun ifAllDocumentsOfAFolderAreInTheTrash_newOnesStillGoToTheFolder() = runBlocking {
        backUpEverything()
        delete("Car policy")
        delete("Home contents")
        assertTrue(run())
        saveScan("Letter")

        assertTrue(run())

        assertTrue(location.file("Insurance/Letter.pdf").exists())
    }

    @Test
    fun aFileChangedInTheTrash_staysThere() = runBlocking {
        backUpEverything()
        delete("Car policy")
        assertTrue(run())
        location.file("$TRASH/Car policy.pdf").writeText("with my notes")
        now += 40 * DAY

        assertTrue(run())

        assertEquals("with my notes", location.file("$TRASH/Car policy.pdf").readText())
    }

    @Test
    fun aCopyChangedInTheLocation_doesNotGoToTheTrash() = runBlocking {
        backUpEverything()
        location.file("Insurance/Car policy.pdf").writeText("with my notes")
        delete("Car policy")

        assertTrue(run())

        assertEquals("with my notes", location.file("Insurance/Car policy.pdf").readText())
        assertEquals(ARCHIVED_FILES, location.files())
        assertUpToDate()
    }

    @Test
    fun aFolderOfTheArchiveCalledLikeTheTrash_isKeptApart() = runBlocking {
        backUpEverything()
        repository.createFolder(archive.uri, TRASH)
        saveScan("Letter", folder = TRASH)
        delete("Car policy")

        assertTrue(run())

        assertTrue(location.file("$TRASH (2)/Letter.pdf").exists())
        assertTrue(location.file("$TRASH/Car policy.pdf").exists())
    }

    @Test
    fun aLocationChosenAgain_stillKnowsItsTrash() = runBlocking {
        backUpEverything()
        delete("Car policy")
        assertTrue(run())
        val authority = "com.quint.docscanner.movedbackup"
        SampleArchiveProvider.start(authority, SampleStorage(location.directory))

        backup.chooseLocation(DocumentsContract.buildTreeDocumentUri(authority, SampleArchiveProvider.ROOT_ID))
        assertTrue(run())
        assertEquals(1, location.data().trash.size)
        now += 30 * DAY
        assertTrue(run())

        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf", location.files())
    }

    @Test
    fun aDocumentMissingWhileTheArchiveIsUnreadable_isNotTreatedAsDeleted() = runBlocking {
        backUpEverything()
        archive.makeUnlistable("Insurance")
        assertTrue(runCatching { repository.listDocuments(archive.uri, ArchiveFolder("Insurance")) }.isFailure)
        assertTrue(run())
        archive.makeUnlistable()
        assertFalse(run())
        assertEquals(ARCHIVED_FILES, location.files())
    }

    @Test
    fun documentsWaitingFor7Days_areNoticed() = runBlocking {
        backUpEverything()
        saveScan("Letter")
        backup.noteWaiting()
        now += 3 * DAY
        location.storage.isUnreachable = true
        assertFalse(run())
        // Another one does not start the time again.
        saveScan("Second")
        backup.noteWaiting()

        assertFalse(status().isStalled(now + 4 * DAY - 1))
        assertTrue(status().isStalled(now + 4 * DAY))

        location.storage.isUnreachable = false
        assertTrue(run())
        assertNull(status().waitingSince)
    }

    @Test
    fun theTimeOfWaiting_belongsToWaitingDocuments() = runBlocking {
        backUpEverything()
        location.storage.isUnreachable = true
        // A run fails although no document waits.
        delete("Car policy")
        assertFalse(run())
        assertNull(status().waitingSince)
        // One waits, but is deleted before it could be backed up.
        saveScan("Letter")
        backup.noteWaiting()
        assertEquals(now, status().waitingSince)
        delete("Letter")
        backup.noteWaiting()
        assertNull(status().waitingSince)

        now += 8 * DAY
        saveScan("Second")
        assertFalse(run())
        assertFalse(status().isStalled(now + 6 * DAY))
    }

    @Test
    fun aDocumentSavedDuringARun_waitsFromThenOn() = runBlocking {
        backUpEverything()
        saveScan("Letter")
        var isSaved = false
        location.storage.onWrite = {
            if (!isSaved) runBlocking { saveScan("Second") }
            isSaved = true
        }

        assertTrue(run())

        assertEquals(1, status().waitingDocuments)
        assertEquals(now, status().waitingSince)
    }

    private suspend fun delete(title: String, folder: String = "Insurance") =
        repository.deleteDocument(archive.uri, ArchiveFolder(folder), document(title, folder))

    @Test
    fun aDeletedDocumentWhoseCopyIsOpen_isMovedLater() = runBlocking {
        backUpEverything()
        delete("Car policy")
        location.storage.undeletable += "Insurance/Car policy.pdf"

        assertFalse(run())
        assertEquals(BackupProblem.TRASH_FAILED, status().problem)
        assertEquals(ARCHIVED_FILES, location.files())

        location.storage.undeletable.clear()
        assertTrue(run())
        assertTrue(location.file("$TRASH/Car policy.pdf").exists())
        assertUpToDate()
    }

    @Test
    fun copiesThatCannotBeRenamed_neitherKeepNewDocumentsNorOtherCopiesWaiting() = runBlocking {
        backUpEverything()
        val titles = (1..4).map { "Letter $it" }
        // Twice, so that the names are taken in the trash.
        repeat(2) { round ->
            titles.forEach { saveScan(it) }
            assertTrue(run())
            if (round == 1) titles.take(3).forEach { location.storage.undeletable += "Insurance/$it.pdf" }
            titles.forEach { delete(it) }
            if (round == 0) assertTrue(run())
        }
        saveScan("New")

        assertFalse(run())

        assertEquals(BackupProblem.TRASH_FAILED, status().problem)
        assertEquals(0, status().waitingDocuments)
        assertTrue(location.file("Insurance/New.pdf").exists())
        // Each copy that is open costs a wait, so the run did not get to the last one.
        assertTrue(location.file("Insurance/Letter 4.pdf").exists())

        // Its turn comes even if this is not another attempt but a new run, as after a new scan.
        assertFalse(run())
        assertTrue(location.file("$TRASH/Letter 4 (2).pdf").exists())

        // Among those that have failed before, each attempt begins with another one.
        location.storage.undeletable -= "Insurance/Letter 3.pdf"
        assertFalse(run(attempt = 2))
        assertTrue(location.file("$TRASH/Letter 3 (2).pdf").exists())

        location.storage.undeletable.clear()
        assertTrue(run())
        assertEquals(8, location.data().trash.size)
        assertUpToDate()
    }

    @Test
    fun aCopyThatCouldNotBeMoved_isNotMistakenForAnotherOneInTheTrash() = runBlocking {
        backUpEverything()
        saveScan("Invoice", "Insurance", content = "one")
        saveScan("Invoice", "Medical", content = "two")
        assertTrue(run())
        delete("Invoice", "Insurance")
        delete("Invoice", "Medical")
        location.storage.undeletable += "Insurance/Invoice.pdf"
        assertFalse(run())
        location.storage.undeletable.clear()

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files().filterNot { it.startsWith("$TRASH/") }.toSet())
        assertEquals(
            mapOf("Insurance" to "%PDF one", "Medical" to "%PDF two"),
            location.data().trash.associate { it.folder to location.file(it.path).readText() }
        )
    }

    /** Version 1.8.0 could store this. */
    @Test
    fun twoCopiesStoredAtTheSamePlaceInTheTrash_areToldApart() = runBlocking {
        backUpEverything()
        saveScan("Invoice", "Insurance", content = "one")
        saveScan("Invoice", "Medical", content = "two")
        assertTrue(run())
        val (first, second) = storedCopies().filter { it.name == "Invoice.pdf" }.sortedBy { it.documentId }
        delete("Invoice", "Insurance")
        delete("Invoice", "Medical")
        location.file(TRASH).mkdir()
        location.file("Medical/Invoice.pdf").renameTo(location.file("$TRASH/Invoice.pdf"))
        val shared = second.file!!.copy(path = "$TRASH/Invoice.pdf")
        backupDao().putDocuments(
            listOf(
                first.copy(file = shared, previous = first.file, trashedAt = now),
                second.copy(file = shared, trashedAt = now)
            )
        )

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files().filterNot { it.startsWith("$TRASH/") }.toSet())
        assertEquals(
            mapOf("Insurance" to "%PDF one", "Medical" to "%PDF two"),
            location.data().trash.associate { it.folder to location.file(it.path).readText() }
        )
    }

    /** Version 1.8.0 could store this. */
    @Test
    fun aCopyStoredAsTrashedThatIsStillInItsFolder_goesToTheTrash() = runBlocking {
        backUpEverything()
        delete("Car policy")
        val copy = storedCopies().single { it.name == "Car policy.pdf" }
        backupDao().putDocument(copy.copy(trashedAt = now - 40 * DAY))

        assertTrue(run())

        assertEquals("$TRASH/Car policy.pdf", location.data().trash.single().path)
        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf" + "$TRASH/Car policy.pdf", location.files())
    }

    @Test
    fun aCopyThatCouldNotBeRenamed_isNotMistakenForANewDocument() = runBlocking {
        backUpEverything()
        for (content in listOf("one", "two")) {
            saveScan("Invoice", content = content)
            assertTrue(run())
            if (content == "two") location.storage.undeletable += "Insurance/Invoice.pdf"
            delete("Invoice")
            if (content == "one") assertTrue(run())
        }
        saveScan("Invoice", content = "new")
        assertFalse(run())
        location.storage.undeletable.clear()

        assertTrue(run())

        val data = location.data()
        val copy = data.documents.single { it.name == "Invoice.pdf" }
        assertEquals("%PDF new", location.file(copy.path).readText())
        assertEquals(
            setOf("%PDF one", "%PDF two"), data.trash.map { location.file(it.path).readText() }.toSet()
        )
        assertUpToDate()
    }

    @Test
    fun aCopyRenamedJustBeforeAnInterruption_stillGoesToTheTrash() = runBlocking {
        backUpEverything()
        delete("Car policy")
        location.storage.undeletable += "Insurance/Car policy.pdf"
        assertFalse(run())
        location.storage.undeletable.clear()
        // Its name gets taken in the trash, so the next run renames it first, and then loses the connection.
        location.file("$TRASH/Car policy.pdf").writeText("my own")
        location.storage.fails = { location.file("Insurance/Car policy (2).pdf").exists() }
        assertFalse(run())
        assertTrue(location.file("Insurance/Car policy (2).pdf").exists())
        location.storage.fails = { false }

        assertTrue(run())

        assertFalse(location.file("Insurance/Car policy (2).pdf").exists())
        assertEquals("$TRASH/Car policy (2).pdf", location.data().trash.single().path)
        assertTrue(location.file("$TRASH/Car policy (2).pdf").exists())
        assertEquals("my own", location.file("$TRASH/Car policy.pdf").readText())
    }

    @Test
    fun anExpiredCopyWhoseOriginalIsStillOpen_leavesTheTrashOnlyAfterIt() = runBlocking {
        backUpEverything()
        delete("Car policy")
        location.storage.undeletable += "Insurance/Car policy.pdf"
        assertFalse(run())
        // As if the location had moved the file by copying it, but could not delete the original.
        location.file("Insurance/Car policy.pdf").copyTo(location.file("$TRASH/Car policy.pdf"))
        assertFalse(run())
        now += 30 * DAY

        assertFalse(run())
        assertTrue(location.file("$TRASH/Car policy.pdf").exists())

        location.storage.undeletable.clear()
        assertTrue(run())
        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf", location.files())
    }

    @Test
    fun movingToTheTrash_sendsNoPdf() = runBlocking {
        backUpEverything()
        listOf("Car policy", "Home contents").forEach { delete(it) }
        // As on a full location.
        location.storage.losesPdfs = true

        assertTrue(run())

        assertEquals(2, location.data().trash.size)
    }

    @Test
    fun copiesOfAnotherArchive_areNotTreatedAsDeleted() = runBlocking {
        backUpEverything()
        val other = archiveFolder("Taxes")
        selectArchive(other)
        // Without it, the folder looks like one without a backup.
        location.file(BackupData.FILE_NAME).delete()

        backup.chooseLocation(location.uri)
        assertTrue(run())

        assertTrue(location.files().containsAll(ARCHIVED_FILES))
        assertTrue(status().outstanding.none { it is OutstandingChange.Deleted })
    }

    @Test
    fun anExpiredCopy_startsARunWhenTheUserReturnsToItsArchive() = runBlocking {
        backUpEverything()
        delete("Car policy")
        assertTrue(run())
        selectArchive(archiveFolder("Taxes"))
        now += 30 * DAY
        backup.retryNow()
        assertEquals(0, scheduler.retries)

        selectArchive(archive.uri)
        assertEquals(1, status().outstanding.count { it is OutstandingChange.Expired })
        backup.retryNow()
        assertEquals(1, scheduler.retries)
        assertTrue(run())
        assertUpToDate()
    }

    @Test
    fun ifTheArchiveIsUnavailable_theBackupStaysAsItIs() = runBlocking {
        backUpEverything()
        val before = location.data()
        saveScan("Letter")
        archive.makeUnlistable()

        assertFalse(run())

        assertEquals(BackupProblem.ARCHIVE_UNAVAILABLE, status().problem)
        assertEquals(before, location.data())
        assertEquals(ARCHIVED_FILES, location.files())
    }

    @Test
    fun aDocumentThatCannotBeRead_doesNotHoldUpTheOthers() = runBlocking {
        backup.chooseLocation(location.uri)
        archive.file("Insurance/Car policy.pdf").delete()

        assertFalse(run())

        assertEquals(1, status().waitingDocuments)
        assertEquals(BackupProblem.DOCUMENTS_FAILED, status().problem)
        assertEquals(ARCHIVED_FILES - "Insurance/Car policy.pdf", location.files())
    }

    @Test
    fun anotherArchive_doesNotGoIntoTheSameBackupUnasked() = runBlocking {
        backUpEverything()
        selectArchive(archiveFolder("Insurance"))

        assertNull(backup.status.first())
        assertTrue(run())
        assertEquals(5, backup.chooseLocation(location.uri)?.documents)
        backup.declineRestore(location.uri)
        assertNull(backup.status.first())
        assertEquals(ARCHIVED_FILES, location.files())
        // The first archive still needs it.
        assertTrue(app.contentResolver.hasLastingAccess(location.uri))
    }

    @Test
    fun withoutLastingAccess_theUserIsToldToChooseAgain() = runBlocking {
        backUpEverything()
        app.contentResolver.releasePersistableUriPermission(location.uri, ACCESS)
        assertFalse(run())
        assertEquals(BackupProblem.ACCESS_LOST, status().problem)

        backup.chooseLocation(location.uri)
        assertNull(status().problem)
        assertTrue(run())
    }

    private suspend fun backUpEverything() {
        backup.chooseLocation(location.uri)
        assertTrue(run())
    }

    private suspend fun run(attempt: Int = 0) = BackupRunner(app, PATIENCE) { now }.run(attempt)

    private suspend fun status(): BackupStatus = backup.status.first()!!

    private suspend fun assertUpToDate() {
        assertEquals(emptySet<OutstandingChange>(), status().outstanding)
        assertNull(status().problem)
    }

    private suspend fun assertRefused(uri: Uri) {
        val before = backup.status.first()
        val error = runCatching { backup.chooseLocation(uri) }.exceptionOrNull()
        assertTrue("$error", error is ArchiveException)
        assertEquals(before, backup.status.first())
    }

    private fun selectArchive(uri: Uri) = runBlocking {
        app.contentResolver.takePersistableUriPermission(uri, ACCESS)
        repository.selectArchiveRoot(uri)
    }

    /** Another empty location, under an address of its own. */
    private fun otherLocation(name: String): Uri {
        val authority = "com.quint.docscanner.otherbackup"
        SampleArchiveProvider.start(authority, SampleStorage(temporaryFolder.newFolder(name)))
        return DocumentsContract.buildTreeDocumentUri(authority, SampleArchiveProvider.ROOT_ID)
    }

    private fun archiveFolder(name: String): Uri =
        DocumentsContract.buildTreeDocumentUri(SampleArchiveProvider.AUTHORITY, name)

    private suspend fun document(title: String, folder: String = "Insurance"): ArchiveDocument = repository
        .listDocuments(archive.uri, ArchiveFolder(folder)).entries.single { it.name == "$title.pdf" }

    private suspend fun saveScan(name: String, folder: String = "Insurance", content: String = name) {
        val scan = temporaryFolder.newFile().apply { writeText("%PDF $content") }
        repository.savePdf(Uri.fromFile(scan), archive.uri, ArchiveFolder(folder), name, DocumentDetails())
    }

    private fun backupDao() = ArchiveDatabase.getInstance(app).backupDao()

    private suspend fun storedCopies() = backupDao().documents(location.uri.toString())

    private fun metadata() = ArchiveDatabase.getInstance(app).documentMetadataDao()

    private class RecordingScheduler : BackupScheduler {
        var lastAllowsMobileData: Boolean? = null
        override val activity = flowOf(null)

        override suspend fun schedule(allowsMobileData: Boolean, keepsNextTry: Boolean) = Unit
        var retries = 0

        override suspend fun retry(allowsMobileData: Boolean) {
            retries++
        }

        override suspend fun restart(allowsMobileData: Boolean) {
            lastAllowsMobileData = allowsMobileData
        }

        override fun cancel() = Unit
    }

    private companion object {
        const val PATIENCE = 1_000L
        const val DAY = 24 * 60 * 60 * 1_000L
        const val TRASH = TrashedDocument.FOLDER
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val ARCHIVED_FILES = setOf(
            "Insurance/Car policy.pdf",
            "Insurance/Home contents.pdf",
            "Medical/Vaccination record.pdf",
            "Taxes/Tax return 2024.pdf",
            "Taxes/Assessment with a deliberately long name to check wrapping.pdf"
        )
    }
}
