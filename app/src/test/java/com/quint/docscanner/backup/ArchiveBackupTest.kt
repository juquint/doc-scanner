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
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import kotlinx.coroutines.flow.first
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

    @Before
    fun openArchive() {
        forgetProcessSingletons()
        archive = SampleArchive(temporaryFolder.root)
        location = SampleBackupLocation(temporaryFolder.root)
        repository = ArchiveRepository(app)
        backup = ArchiveBackup(app, NoScheduler)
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
        // The data file could not be written either, so the old one must have survived.
        assertEquals(ARCHIVED_FILES, location.data().documents.map { it.path }.toSet())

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
        location.file("Insurance/Car policy.pdf${BackupStorage.UNFINISHED}").writeText("%PDF half")

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files())
        assertUpToDate()
    }

    @Test
    fun aCopyDamagedOrDeletedInTheLocation_isMadeAgain() = runBlocking {
        backUpEverything()
        location.file("Insurance/Car policy.pdf").writeText("broken")
        location.file("Taxes").deleteRecursively()

        assertTrue(run())

        assertEquals(ARCHIVED_FILES, location.files())
        assertArrayEquals(
            archive.file("Insurance/Car policy.pdf").readBytes(), location.file("Insurance/Car policy.pdf").readBytes()
        )
    }

    @Test
    fun aRenamedDocument_leavesNoCopyUnderItsOldName() = runBlocking {
        backUpEverything()
        val folder = ArchiveFolder("Insurance")
        repository.renameDocument(archive.uri, folder, document("Car policy"), "Car")
        // Only the new copy fails, and the document is renamed again before the next run.
        location.storage.losesWrites = true
        assertFalse(run())
        assertTrue("Insurance/Car policy.pdf" in location.files())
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

        assertEquals(writesBefore + 1, location.storage.writes)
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
    fun aBackupFromAnotherPhone_isRefusedAndStaysAsItIs() = runBlocking {
        backUpEverything()
        val before = location.file(BackupData.FILE_NAME).readText()
        // What a new phone has after Android transferred the app's data to it.
        File(app.noBackupFilesDir, "backup-phone-id").delete()

        saveScan("Letter")
        assertFalse(run())
        assertEquals(BackupProblem.OTHER_BACKUP, status().problem)
        backup.removeLocation()
        assertRefused(location.uri)

        assertEquals(before, location.file(BackupData.FILE_NAME).readText())
        assertEquals(ARCHIVED_FILES, location.files())
        assertNull(backup.status.first())
        assertFalse(app.contentResolver.hasLastingAccess(location.uri))
    }

    @Test
    fun aDamagedDataFile_isRefused() = runBlocking {
        location.file(BackupData.FILE_NAME).writeText("{ \"format\": 1,")

        assertRefused(location.uri)

        assertEquals("{ \"format\": 1,", location.file(BackupData.FILE_NAME).readText())
    }

    @Test
    fun theArchiveItself_orAFolderInsideOrAroundIt_isRefused() = runBlocking {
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
    fun anotherArchive_doesNotGoIntoTheSameBackup() = runBlocking {
        backUpEverything()
        selectArchive(archiveFolder("Insurance"))

        assertNull(backup.status.first())
        assertTrue(run())
        assertRefused(location.uri)
        assertEquals(ARCHIVED_FILES, location.files())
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

    private suspend fun run() = BackupRunner(app).run()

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

    private fun archiveFolder(name: String): Uri =
        DocumentsContract.buildTreeDocumentUri(SampleArchiveProvider.AUTHORITY, name)

    private suspend fun document(title: String): ArchiveDocument = repository
        .listDocuments(archive.uri, ArchiveFolder("Insurance")).entries.single { it.name == "$title.pdf" }

    private suspend fun saveScan(name: String) {
        val scan = temporaryFolder.newFile().apply { writeText("%PDF $name") }
        repository.savePdf(Uri.fromFile(scan), archive.uri, ArchiveFolder("Insurance"), name, DocumentDetails())
    }

    private fun metadata() = com.quint.docscanner.data.ArchiveDatabase.getInstance(app).documentMetadataDao()

    private object NoScheduler : BackupScheduler {
        override suspend fun schedule(allowsMobileData: Boolean) = Unit
        override suspend fun restart(allowsMobileData: Boolean) = Unit
        override fun cancel() = Unit
    }

    private companion object {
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
