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
import com.quint.docscanner.acceptance.SamplePdfTextReader
import com.quint.docscanner.acceptance.SampleStorage
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveException
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.ChangeUnconfirmedException
import com.quint.docscanner.data.DocumentDetails
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.hasLastingAccess
import com.quint.docscanner.reading.DocumentReader
import com.quint.docscanner.reading.ReadingResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Restores the backup of one phone into the archive of a new one, which has an address and database of its own. */
@RunWith(AndroidJUnit4::class)
class RestoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var location: SampleBackupLocation
    private lateinit var repository: ArchiveRepository
    private lateinit var backup: ArchiveBackup
    private val scheduler = RecordingScheduler()
    private lateinit var newStorage: SampleStorage
    private lateinit var newArchive: Uri
    private lateinit var oldData: BackupData

    /** The old phone backs up its archive, with one document in the trash. Then a new phone starts. */
    @Before
    fun moveToANewPhone() = runBlocking {
        forgetProcessSingletons()
        repository = ArchiveRepository(app)
        backup = ArchiveBackup(app, scheduler, PATIENCE)
        val archive = SampleArchive(temporaryFolder.root)
        location = SampleBackupLocation(temporaryFolder.root)
        select(archive.uri)
        repository.updateDocumentDetails(
            archive.uri, document("Insurance", "Car policy", archive.uri), DETAILS
        )
        repository.createFolder(archive.uri, "Empty")
        repository.updateFolderColor(archive.uri, ArchiveFolder("Empty"), FolderColor.RED)
        val scan = temporaryFolder.newFile().apply { writeText("%PDF Deleted") }
        repository.savePdf(Uri.fromFile(scan), archive.uri, ArchiveFolder("Insurance"), "Deleted", DocumentDetails())
        backup.chooseLocation(location.uri)
        assertTrue(run())
        repository.deleteDocument(archive.uri, ArchiveFolder("Insurance"), document("Insurance", "Deleted", archive.uri))
        assertTrue(run())
        oldData = location.data()
        assertEquals(1, oldData.trash.size)

        withContext(Dispatchers.IO) { ArchiveDatabase.getInstance(app).clearAllTables() }
        File(app.noBackupFilesDir, "backup-phone-id").delete()
        newStorage = SampleStorage(temporaryFolder.newFolder("New phone"))
        SampleArchiveProvider.start(AUTHORITY, newStorage)
        newArchive = DocumentsContract.buildTreeDocumentUri(AUTHORITY, SampleArchiveProvider.ROOT_ID)
        select(newArchive)
    }

    @Test
    fun everythingButTheTrash_comesBackWithItsDetails() = runBlocking {
        startRestore()
        assertTrue(status().isRestoring)
        val oldPage = location.file(BackupPage.FILE_NAME).readText()
        var pageDuringRestore = ""
        newStorage.onWrite = { pageDuringRestore = location.file(BackupPage.FILE_NAME).readText() }
        assertTrue(run())

        assertEquals(oldPage, pageDuringRestore)
        assertEquals(repository.rootName(newArchive), location.pageData().getString("archive"))
        assertFalse(status().isRestoring)
        assertEquals(emptyList<String>(), status().missingDocuments)
        assertEquals(FILES, newFiles())
        FILES.forEach { assertArrayEquals(location.file(it).readBytes(), newFile(it).readBytes()) }
        assertEquals(
            oldData.folders.map { it.name to it.color },
            repository.listFolders(newArchive).entries.map { it.name to it.color }
        )
        assertTrue(oldData.folders.any { it.name == "Empty" })
        val policy = document("Insurance", "Car policy")
        assertEquals(DETAILS, DocumentDetails(policy.documentDate, policy.kind, policy.sender))
        val old = oldData.documents.single { it.name == "Car policy.pdf" }
        assertEquals(old.addedAt, policy.createdAt)
        assertEquals(old.updatedAt, policy.updatedAt)
    }

    /** Even if the app is never opened meanwhile, so nothing lists the archive. */
    @Test
    fun restoredDocuments_becomeSearchableByThemselves() = runBlocking {
        val pdfs = SamplePdfTextReader().apply {
            put("Car policypdf", "Kabel")
            put("Vaccination recordpdf", "Kabel")
        }
        val planned = mutableListOf<Uri>()
        startRestore()
        // The connection is lost after the second document.
        newStorage.writesLeft = 2
        assertFalse(BackupRunner(app, PATIENCE, { planned += it }).run())
        assertEquals(setOf(newArchive), planned.toSet())
        newStorage.writesLeft = null
        newStorage.isUnreachable = false
        assertTrue(BackupRunner(app, PATIENCE, { planned += it }).run())

        assertEquals(FILES.size, planned.size)
        assertEquals(ReadingResult.Done, DocumentReader(app, pdfs).run(isOnFreeNetwork = true))
        assertEquals(setOf("Car policypdf" to 1, "Vaccination recordpdf" to 1), pdfs.read.toSet())
        assertEquals(emptySet<OutstandingChange>(), status().outstanding)
    }

    @Test
    fun afterwards_thisPhoneContinuesTheBackupWithoutSendingItAgain() = runBlocking {
        val copies = location.files()
        location.storage.writes = 0
        restore()

        assertEquals(copies, location.files())
        // Only the data file and the page.
        assertEquals(2, location.storage.writes)
        assertEquals(emptySet<OutstandingChange>(), status().outstanding)
        val data = location.data()
        assertFalse(data.backupId == oldData.backupId)
        assertEquals(oldData.documents.map { it.path }.toSet(), data.documents.map { it.path }.toSet())
        assertEquals(oldData.trash.map { it.path to it.trashedAt }, data.trash.map { it.path to it.trashedAt })

        saveScan("Letter")
        repository.deleteDocument(newArchive, ArchiveFolder("Insurance"), document("Insurance", "Car policy"))
        assertTrue(run())
        assertEquals(
            copies - "Insurance/Car policy.pdf" + "Insurance/Letter.pdf" + "docscanner-trash/Car policy.pdf",
            location.files()
        )
        // The old phone's trash is still emptied.
        assertTrue(BackupRunner(app, PATIENCE) { System.currentTimeMillis() + 31 * DAY }.run())
        assertTrue(location.files().none { it.startsWith(TrashedDocument.FOLDER) })
    }

    @Test
    fun aDocumentOnThePhone_isNeverOverwritten() = runBlocking {
        saveScan("Car policy")
        val own = newFile("Insurance/Car policy.pdf").readBytes()
        repository.updateFolderColor(newArchive, ArchiveFolder("Insurance"), FolderColor.GREEN)
        restore()

        assertArrayEquals(own, newFile("Insurance/Car policy.pdf").readBytes())
        assertEquals(FILES + "Insurance/Car policy (2).pdf", newFiles())
        assertEquals("Police", document("Insurance", "Car policy (2)").kind)
        assertNull(document("Insurance", "Car policy").kind)
        assertEquals(FolderColor.GREEN, repository.listFolders(newArchive).entries.first { it.name == "Insurance" }.color)
        // Both are in the backup, each with its own content.
        assertEquals(6, location.data().documents.size)
        location.data().documents.forEach {
            assertArrayEquals(newFile("${it.folder}/${it.name}").readBytes(), location.file(it.path).readBytes())
        }
    }

    /** The move is not settled yet, so its details are still at the address that the restored PDF gets. */
    @Test
    fun aDocumentJustMoved_keepsItsDetailsWhenItsOldNameIsRestored() = runBlocking {
        saveScan("Car policy")
        val own = DocumentDetails(LocalDate.of(2020, 5, 4), "Own kind", "Own sender")
        repository.updateDocumentDetails(newArchive, document("Insurance", "Car policy"), own)
        repository.createFolder(newArchive, "Moved")
        newStorage.failsAfterMoving = true
        newStorage.beforeMoving = { newStorage.unlistable += "Moved" }
        val moved = runCatching {
            repository.moveDocument(
                newArchive, ArchiveFolder("Insurance"), document("Insurance", "Car policy"), ArchiveFolder("Moved")
            )
        }
        assertTrue(moved.exceptionOrNull() is ChangeUnconfirmedException)
        newStorage.unlistable.clear()
        restore()

        val document = document("Moved", "Car policy")
        assertEquals(own, DocumentDetails(document.documentDate, document.kind, document.sender))
        assertEquals("Police", document("Insurance", "Car policy").kind)
    }

    /** As after the app was installed again: the PDFs are still there, their details are lost. */
    @Test
    fun aDocumentThatIsStillOnThePhone_getsItsDetailsBackAndNoSecondPdf() = runBlocking {
        oldData.documents.forEach { location.file(it.path).copyTo(newFile(it.path)) }
        assertNull(document("Insurance", "Car policy").kind)
        repository.updateDocumentDetails(
            newArchive, document("Insurance", "Car policy"), DocumentDetails(sender = "Entered here")
        )
        restore()

        assertEquals(FILES, newFiles())
        val policy = document("Insurance", "Car policy")
        assertEquals(DETAILS.copy(sender = "Entered here"), DocumentDetails(policy.documentDate, policy.kind, policy.sender))
    }

    @Test
    fun aMissingPdf_isNamedAndDoesNotHoldUpTheOthers() = runBlocking {
        location.file("Insurance/Car policy.pdf").delete()
        restore()

        assertEquals(FILES - "Insurance/Car policy.pdf", newFiles())
        assertEquals(listOf("Insurance/Car policy.pdf"), status().missingDocuments)
        assertFalse(status().isRestoring)
        backup.forgetMissingDocuments()
        assertEquals(emptyList<String>(), status().missingDocuments)
    }

    @Test
    fun aRestoreThatIsAbandoned_leavesTheBackupAsItWasAndCanBeStartedAgain() = runBlocking {
        val before = location.file(BackupData.FILE_NAME).readText()
        startRestore()
        // The third PDF is the last one that arrives.
        newStorage.writesLeft = 3
        assertFalse(run())
        assertTrue(status().isRestoring)
        backup.removeLocation()
        assertEquals(before, location.file(BackupData.FILE_NAME).readText())

        newStorage.writesLeft = null
        newStorage.isUnreachable = false
        restore()
        assertEquals(FILES, newFiles())
        assertEquals(oldData.documents.map { it.path }.toSet(), location.data().documents.map { it.path }.toSet())
    }

    @Test
    fun anUnreachableLocation_isNamedAndTheRestoreContinuesLater() = runBlocking {
        startRestore()
        location.storage.isUnreachable = true
        assertFalse(run())
        assertTrue(status().problem in setOf(BackupProblem.NOT_REACHABLE, BackupProblem.DATA_NOT_READABLE))
        location.storage.isUnreachable = false

        // Granting the access again does not ask once more.
        assertNull(backup.chooseLocation(location.uri))
        assertTrue(status().isRestoring)
        assertTrue(run())
        assertEquals(FILES, newFiles())
    }

    @Test
    fun aFullPhone_isNamedAndTheBackupStays() = runBlocking {
        startRestore()
        newStorage.losesWrites = true
        assertFalse(run())
        assertEquals(BackupProblem.RESTORE_FAILED, status().problem)
        assertEquals(oldData, location.data())
        assertEquals(emptySet<String>(), newFiles())
    }

    @Test
    fun ifTheDataFileIsGone_nothingIsTakenForAnEmptyBackup() = runBlocking {
        startRestore()
        val data = location.file(BackupData.FILE_NAME)
        val text = data.readText()
        data.delete()
        assertFalse(run())
        assertEquals(BackupProblem.DATA_NOT_READABLE, status().problem)
        assertFalse(data.exists())

        data.writeText(text)
        assertTrue(run())
        assertEquals(FILES, newFiles())
    }

    /** A load deletes the details of documents that it has not listed. */
    @Test
    fun aDocumentRestoredWhileTheAppLoadsTheArchive_keepsItsDetails() = runBlocking {
        val knownBefore = repository.knownDocumentIds(newArchive)
        val listed = emptySet<String>()
        restore()
        repository.reconcileArchive(newArchive, listed, knownBefore)

        assertEquals("Police", document("Insurance", "Car policy").kind)
        assertTrue(run())
        assertTrue(location.file("Insurance/Car policy.pdf").exists())
    }

    @Test
    fun detailsEditedFromAnOldList_doNotEraseRestoredOnes() = runBlocking {
        oldData.documents.forEach { location.file(it.path).copyTo(newFile(it.path)) }
        val shownBefore = document("Insurance", "Car policy")
        restore()
        repository.updateDocumentDetails(newArchive, shownBefore, DocumentDetails(sender = "Entered here"))

        val policy = document("Insurance", "Car policy")
        assertEquals(DETAILS.copy(sender = "Entered here"), DocumentDetails(policy.documentDate, policy.kind, policy.sender))
    }

    @Test
    fun aFolderMadeOutsideTheApp_getsItsColour() = runBlocking {
        newFile("Taxes").mkdirs()
        restore()
        assertEquals(FolderColor.RED, repository.listFolders(newArchive).entries.first { it.name == "Taxes" }.color)
    }

    @Test
    fun aFileWithTheNameOfAFolder_staysAndTheFolderIsMadeOnce() = runBlocking {
        newFile("Taxes").writeText("mine")
        restore()
        assertEquals("mine", newFile("Taxes").readText())
        assertEquals(
            FILES.map { it.replace("Taxes/", "Taxes (2)/") }.toSet() + "Taxes", newFiles()
        )
    }

    @Test
    fun twoEqualPdfsThatAreStillThere_doNotBecomeThree() = runBlocking {
        val policy = location.file("Insurance/Car policy.pdf")
        policy.copyTo(location.file("Insurance/Car policy (2).pdf"))
        val entry = oldData.documents.single { it.name == "Car policy.pdf" }
        writeOldData(
            oldData.copy(
                documents = oldData.documents +
                    entry.copy(id = 99, name = "Car policy (2).pdf", path = "Insurance/Car policy (2).pdf")
            )
        )
        val files = FILES + "Insurance/Car policy (2).pdf"
        files.forEach { location.file(it).copyTo(newFile(it)) }
        // The numbered one comes first.
        newStorage.listsAscending = true
        backup.restore(backup.chooseLocation(location.uri)!!)
        assertTrue(run())
        assertEquals(files, newFiles())
    }

    /** The first archive of this phone backs up to the same folder. */
    @Test
    fun anAbandonedRestore_leavesTheBackupOfAnotherArchiveOnThisPhoneAlone() = runBlocking {
        restore()
        val files = location.files()
        val paths = location.data().documents.map { it.path }.toSet()
        val trash = location.data().trash
        val second = secondArchive()
        select(second)
        backup.restore(backup.chooseLocation(location.uri)!!)
        // One PDF arrives.
        secondStorage.writesLeft = 1
        assertFalse(run())
        secondStorage.writesLeft = null
        secondStorage.isUnreachable = false

        select(newArchive)
        assertTrue(run())
        assertEquals(files, location.files())
        assertEquals(paths, location.data().documents.map { it.path }.toSet())
        assertEquals(trash, location.data().trash)

        // The second archive has not taken the first one's copies for restored documents.
        select(second)
        assertTrue(status().isRestoring)
        assertTrue(run())
        assertEquals(FILES, secondStorage.directory.pdfs())
        // From now on the folder is its own.
        select(newArchive)
        assertFalse(run())
        assertEquals(BackupProblem.OTHER_BACKUP, status().problem)
        // The first archive can get the folder back.
        backup.restore(backup.chooseLocation(location.uri)!!)
        assertTrue(run())
        assertEquals(files, location.files())
        assertEquals(FILES, newFiles())
    }

    @Test
    fun whatTheOldPhoneBacksUpMeanwhile_isRestoredToo() = runBlocking {
        startRestore()
        val entry = oldData.documents.first()
        newStorage.onWrite = {
            newStorage.onWrite = {}
            location.file("Insurance/Late.pdf").writeText("%PDF late")
            writeOldData(
                oldData.copy(
                    documents = oldData.documents +
                        entry.copy(id = 99, folder = "Insurance", name = "Late.pdf", path = "Insurance/Late.pdf", size = 9)
                )
            )
        }
        assertTrue(run())
        assertEquals(FILES + "Insurance/Late.pdf", newFiles())
        assertEquals(newFiles(), location.data().documents.map { it.path }.toSet())
    }

    @Test
    fun choosingTheFolderAgainWithoutItsDataFile_doesNotEndTheRestore() = runBlocking {
        startRestore()
        val data = location.file(BackupData.FILE_NAME)
        val text = data.readText()
        data.delete()
        assertTrue(runCatching { backup.chooseLocation(location.uri) }.exceptionOrNull() is ArchiveException)
        assertFalse(data.exists())
        assertTrue(status().isRestoring)

        data.writeText(text)
        assertTrue(run())
        assertEquals(FILES, newFiles())
    }

    @Test
    fun acceptingABackupThatHasJustGone_setsNothingUpAndGivesTheAccessBack() = runBlocking {
        val offered = backup.chooseLocation(location.uri)!!
        location.file(BackupData.FILE_NAME).delete()

        assertTrue(runCatching { backup.restore(offered) }.exceptionOrNull() is ArchiveException)

        assertFalse(location.file(BackupData.FILE_NAME).exists())
        assertNull(backup.status.first())
        assertFalse(app.contentResolver.hasLastingAccess(location.uri))
    }

    @Test
    fun anOffer_isOnlyForTheArchiveItWasMadeFor() = runBlocking {
        val offered = backup.chooseLocation(location.uri)!!
        select(secondArchive())

        assertTrue(runCatching { backup.restore(offered) }.exceptionOrNull() is ArchiveException)

        assertNull(backup.status.first())
        assertEquals(oldData, location.data())
    }

    /** Android stops a run only at its next step, so the old one may still be working. */
    @Test
    fun aNewRestore_beginsOnlyWhenTheRunBeforeHasEnded() = runBlocking {
        startRestore()
        val isWriting = CountDownLatch(1)
        val gate = CountDownLatch(1)
        newStorage.onWrite = {
            isWriting.countDown()
            gate.await(30, TimeUnit.SECONDS)
        }
        val oldRun = async(Dispatchers.IO) { run() }
        withContext(Dispatchers.IO) { isWriting.await(30, TimeUnit.SECONDS) }
        val offered = OtherBackup(location.uri, 5, newArchive)
        backup.removeLocation()
        app.contentResolver.takePersistableUriPermission(location.uri, ACCESS)
        val restart = async(Dispatchers.IO) { backup.restore(offered) }
        delay(500)
        assertFalse(restart.isCompleted)

        newStorage.onWrite = {}
        gate.countDown()
        oldRun.await()
        restart.await()
        assertEquals(oldData, location.data())
        assertTrue(run())
        assertEquals(FILES, newFiles())
        assertEquals(FILES, location.data().documents.map { it.path }.toSet())
    }

    @Test
    fun mobileDataSwitchedOffWhileARestoreWaits_staysOff() = runBlocking {
        backUpElsewhere()
        acceptDuringARun { backup.allowMobileData(false) }.getOrThrow()

        assertTrue(status().isRestoring)
        assertFalse(status().allowsMobileData)
        assertEquals(false, scheduler.lastAllowsMobileData)
    }

    /** The old run has stored the backup as this phone's own by the time the new restore may begin. */
    @Test
    fun aRestoreThatFinishesWhileANewOneWaits_isContinuedWithoutSendingItAgain() = runBlocking {
        val copies = location.files()
        startRestore()
        val isSaving = CountDownLatch(1)
        val gate = CountDownLatch(1)
        // Everything is on the phone, and the data file is the first that the run writes in the location.
        location.storage.onWrite = {
            isSaving.countDown()
            gate.await(30, TimeUnit.SECONDS)
        }
        val oldRun = async(Dispatchers.IO) { run() }
        withContext(Dispatchers.IO) { assertTrue(isSaving.await(30, TimeUnit.SECONDS)) }
        backup.removeLocation()
        val offered = backup.chooseLocation(location.uri)!!
        val before = scheduler.cancellations
        val restart = async(Dispatchers.IO) { backup.restore(offered) }
        awaitCancellationAfter(before)

        location.storage.onWrite = {}
        gate.countDown()
        oldRun.await()
        restart.await()
        assertFalse(status().isRestoring)
        assertTrue(run())
        assertEquals(copies, location.files())
        assertEquals(FILES, newFiles())
        assertEquals(FILES, location.data().documents.map { it.path }.toSet())
        assertEquals(emptySet<OutstandingChange>(), status().outstanding)
    }

    @Test
    fun aRestoreThatFinishesWhileItsFolderIsChosenAgain_doesNotStartAnew() = runBlocking {
        startRestore()
        var hasReadData = false
        location.storage.onRead = { if (it.endsWith(BackupData.FILE_NAME)) hasReadData = true }
        var hasRun = false
        // At the next access after the data file was read.
        location.storage.fails = {
            if (hasReadData && !hasRun) {
                hasRun = true
                assertTrue(runBlocking { run() })
            }
            false
        }
        assertNull(backup.chooseLocation(location.uri))

        assertTrue(hasRun)
        assertFalse(status().isRestoring)
        assertEquals(emptySet<OutstandingChange>(), status().outstanding)
    }

    @Test
    fun closingTheAppWhileARestoreWaits_doesNotLoseIt() = runBlocking {
        backUpElsewhere()
        scheduler.lastAllowsMobileData = null
        acceptDuringARun { it.cancel() }

        assertTrue(status().isRestoring)
        assertEquals(true, scheduler.lastAllowsMobileData)
        assertTrue(app.contentResolver.hasLastingAccess(location.uri))
        assertTrue(run())
        assertEquals(FILES + "Insurance/Letter.pdf", newFiles())
    }

    @Test
    fun aBackupThatGoesWhileItsRestoreWaits_leavesTheEarlierBackupRunning() = runBlocking {
        backUpElsewhere()
        val before = status()
        scheduler.lastAllowsMobileData = null
        val result = acceptDuringARun { location.file(BackupData.FILE_NAME).delete() }

        assertTrue(result.exceptionOrNull() is ArchiveException)
        assertEquals(before, status())
        assertEquals(true, scheduler.lastAllowsMobileData)
        assertFalse(app.contentResolver.hasLastingAccess(location.uri))
    }

    /** The phone has a backup in another folder, which may use mobile data. */
    private suspend fun backUpElsewhere() {
        saveScan("Letter")
        val authority = "$AUTHORITY.backup"
        SampleArchiveProvider.start(authority, SampleStorage(temporaryFolder.newFolder("Other location")))
        backup.chooseLocation(DocumentsContract.buildTreeDocumentUri(authority, SampleArchiveProvider.ROOT_ID))
        backup.allowMobileData(true)
        assertTrue(run())
    }

    /** Accepts the restore while a run is going on, which ends only after [meanwhile]. */
    private suspend fun acceptDuringARun(meanwhile: suspend (restore: Job) -> Unit): Result<Unit> = coroutineScope {
        val offered = backup.chooseLocation(location.uri)!!
        val hasBegun = CompletableDeferred<Unit>()
        val mayEnd = CompletableDeferred<Unit>()
        launch {
            BackupRunner.betweenRuns {
                hasBegun.complete(Unit)
                mayEnd.await()
            }
        }
        hasBegun.await()
        val before = scheduler.cancellations
        var result = Result.success(Unit)
        val restore = launch(Dispatchers.IO) { result = runCatching { backup.restore(offered) } }
        awaitCancellationAfter(before)
        meanwhile(restore)
        mayEnd.complete(Unit)
        restore.join()
        result
    }

    /** From then on the new restore only waits for the run before. */
    private suspend fun awaitCancellationAfter(before: Int) =
        withTimeout(30_000) { while (scheduler.cancellations == before) delay(10) }

    @Test
    fun anOfferWhoseFolderNowOverlapsTheArchive_givesTheAccessBack() = runBlocking {
        val offered = backup.chooseLocation(location.uri)!!
        select(DocumentsContract.buildTreeDocumentUri(location.uri.authority, "Insurance"))

        assertTrue(runCatching { backup.restore(offered) }.exceptionOrNull() is ArchiveException)

        assertFalse(app.contentResolver.hasLastingAccess(location.uri))
        assertEquals(oldData, location.data())
    }

    @Test
    fun aLocationRemovedJustBeforeTheRestoreEnds_keepsTheOldDataFile() = runBlocking {
        startRestore()
        var dataReads = 0
        location.storage.onRead = { if (it.endsWith(BackupData.FILE_NAME)) dataReads++ }
        // The data file is read again once every PDF is there. Next, the run lists the folders of the archive.
        var isRemoved = false
        newStorage.fails = {
            if (dataReads == 2 && !isRemoved) {
                isRemoved = true
                runBlocking { backup.removeLocation() }
            }
            false
        }
        run()

        assertTrue(isRemoved)
        assertEquals(FILES, newFiles())
        assertEquals(oldData, location.data())
    }

    @Test
    fun aPdfThatCannotBeRead_isNamedAndTheUserCanGoOnWithoutIt() = runBlocking {
        val before = location.file(BLOCKED).readBytes()
        location.storage.unreadable += BLOCKED
        startRestore()
        assertFalse(run())

        assertEquals(FILES - BLOCKED, newFiles())
        assertEquals(listOf(FailedDocument(BLOCKED, BLOCKED)), status().failedDocuments)
        assertEquals(BackupProblem.RESTORE_FAILED, status().problem)
        assertEquals(oldData, location.data())
        // The app goes on trying as long as the user does not decide.
        assertFalse(run())
        assertTrue(status().isRestoring)

        // Android ended the app while the PDF arrived.
        val unfinished = newFile(BackupStorage.unfinishedPrefix(BLOCKED) + "old" + BackupStorage.UNFINISHED).apply { writeText("%PDF") }
        backup.skipFailedDocuments(status().failedDocuments.map { it.path })
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
        assertNull(status().problem)
        assertTrue(run())
        assertFalse(unfinished.exists())
        assertFalse(status().isRestoring)
        assertEquals(emptyList<String>(), status().missingDocuments)

        // The new scan has the same name.
        saveScan("Car policy")
        assertTrue(run())
        assertArrayEquals(before, location.file(BLOCKED).readBytes())
        assertEquals(FILES - BLOCKED + "Insurance/Car policy (2).pdf", location.data().documents.map { it.path }.toSet())
        repository.deleteDocument(newArchive, ArchiveFolder("Insurance"), document("Insurance", "Car policy"))
        assertTrue(run())
        assertArrayEquals(before, location.file(BLOCKED).readBytes())
    }

    @Test
    fun aFailedDocumentThatArrivesAfterAll_isNoLongerListed() = runBlocking {
        location.storage.unreadable += listOf(BLOCKED, "Taxes/Tax return 2024.pdf")
        startRestore()
        assertFalse(run())
        assertEquals(2, status().failedDocuments.size)

        location.storage.unreadable -= BLOCKED
        assertFalse(run())
        assertEquals(listOf("Taxes/Tax return 2024.pdf"), status().failedDocuments.map { it.path })
        location.storage.unreadable.clear()
        assertTrue(run())
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
        assertEquals(FILES, newFiles())
    }

    /** A run gives up after a few failures. Each run here is a new one, as after opening the app. */
    @Test
    fun documentsAreOfferedOnlyWhenEachHasBeenTried() = runBlocking {
        location.storage.unreadable += FILES
        startRestore()
        assertFalse(run())
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
        assertFalse(run())
        assertEquals(FILES, status().failedDocuments.map { it.path }.toSet())

        // The one that can be read again gets its turn although others go on failing.
        location.storage.unreadable -= BLOCKED
        repeat(2) { assertFalse(run()) }
        assertEquals(setOf(BLOCKED), newFiles())
        assertEquals(FILES - BLOCKED, status().failedDocuments.map { it.path }.toSet())
    }

    @Test
    fun aDocumentTheOldPhoneAddsMeanwhile_isTriedBeforeTheOfferReturns() = runBlocking {
        location.storage.unreadable += BLOCKED
        startRestore()
        assertFalse(run())
        val entry = oldData.documents.first()
        location.file("Insurance/Late.pdf").writeText("%PDF late")
        writeOldData(
            oldData.copy(
                documents = oldData.documents +
                    entry.copy(id = 99, folder = "Insurance", name = "Late.pdf", path = "Insurance/Late.pdf", size = 9)
            )
        )
        backup.skipFailedDocuments(listOf(BLOCKED))
        assertTrue(run())
        assertEquals(FILES - BLOCKED + "Insurance/Late.pdf", newFiles())
    }

    @Test
    fun aPdfThatNeedsLongerThanARun_isOfferedAfterTwoRunsThatBeganWithIt() = runBlocking {
        startRestore()
        val last = oldData.documents.last().path
        stopRunWhenReading(last)
        // Others came first, so the time may just have been too short.
        assertEquals(FILES - last, newFiles())
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)

        // The connection may have broken once.
        stopRunWhenReading(last)
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
        stopRunWhenReading(last)
        assertEquals(listOf(last), status().failedDocuments.map { it.path })
        assertEquals(BackupProblem.TOOK_TOO_LONG, status().problem)
        backup.skipFailedDocuments(listOf(last))
        assertTrue(run())
        assertFalse(status().isRestoring)
        assertTrue(newStorage.directory.walk().none { it.name.endsWith(BackupStorage.UNFINISHED) })
    }

    /** Neither the PDF that is gone nor the one that takes too long may use up every run. */
    @Test
    fun aFailedDocument_getsItsTurnBesideOneThatTakesTooLong() = runBlocking {
        location.file("Taxes/Tax return 2024.pdf").delete()
        val slow = oldData.documents.last().path
        location.storage.unreadable += BLOCKED
        startRestore()
        // It begins the second and the fourth run.
        repeat(4) { stopRunWhenReading(slow) }
        assertEquals(setOf(BLOCKED, slow), status().failedDocuments.map { it.path }.toSet())

        location.storage.unreadable -= BLOCKED
        repeat(2) { if (BLOCKED !in newFiles()) stopRunWhenReading(slow) }
        assertTrue(BLOCKED in newFiles())
        assertEquals(listOf(slow), status().failedDocuments.map { it.path })
    }

    /** The connection is too poor for the first PDF of the backup. */
    @Test
    fun aPdfThatLosesTheConnectionEachTime_doesNotHoldUpTheOthers() = runBlocking {
        startRestore()
        val first = oldData.documents.first().path
        location.storage.onRead = {
            if (it == first) {
                location.storage.isUnreachable = true
                throw FileNotFoundException("Connection lost")
            }
        }
        repeat(2) {
            assertFalse(run())
            location.storage.isUnreachable = false
        }
        assertEquals(FILES - first, newFiles())
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
    }

    /** Android can end the app or stop the run without a chance to note it. */
    @Test
    fun aRunThatIsStoppedForAnotherReason_doesNotBeginWithTheSamePdfAgain() = runBlocking {
        startRestore()
        val first = oldData.documents.first().path
        stopRunWhenReading(first, reportsTimeout = false)
        stopRunWhenReading(first, reportsTimeout = false)
        assertEquals(FILES - first, newFiles())
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
    }

    /** It fails in the 6th minute of each run, say, and Android stops the run during the second try. */
    @Test
    fun aPdfThatFailsLateInEachRun_isOfferedToo() = runBlocking {
        startRestore()
        val last = oldData.documents.last().path
        stopRunWhenReading(last)
        repeat(2) {
            assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
            var reads = 0
            stopRunWhenReading(last) { if (++reads == 1) throw FileNotFoundException("Read error") }
            assertEquals(2, reads)
        }
        assertEquals(listOf(last), status().failedDocuments.map { it.path })
    }

    /** The drive hangs before it reports the error, and Android stops the run meanwhile. */
    @Test
    fun aPdfThatFailsOnlyAfterTheRunWasStopped_isOfferedToo() = runBlocking {
        startRestore()
        val last = oldData.documents.last().path
        stopRunWhenReading(last)
        repeat(2) {
            assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
            var reads = 0
            stopRunWhenReading(last, afterStop = { throw FileNotFoundException("Read error") }) {
                if (++reads == 1) throw FileNotFoundException("Read error")
            }
            assertEquals(2, reads)
        }
        assertEquals(listOf(last), status().failedDocuments.map { it.path })
    }

    @Test
    fun runsStoppedWhileTheConnectionIsLost_areNotTheDocumentsFault() = runBlocking {
        startRestore()
        val last = oldData.documents.last().path
        stopRunWhenReading(last)
        repeat(3) {
            val storage = location.storage
            val runner = BackupRunner(app, PATIENCE)
            storage.isListingWaiting = false
            storage.onRead = {
                if (it == last) {
                    storage.listingGate = CountDownLatch(1)
                    storage.slowFolder = SampleArchiveProvider.ROOT_ID
                    throw FileNotFoundException("Connection lost")
                }
            }
            withContext(Dispatchers.IO) {
                val stopped = async { runCatching { runner.run() } }
                withTimeout(30_000) { while (!storage.isListingWaiting) delay(10) }
                stopped.cancel()
                storage.isUnreachable = true
                storage.listingGate.countDown()
                stopped.join()
            }
            runner.reportTimeout()
            storage.slowFolder = null
            storage.isUnreachable = false
            storage.onRead = {}
        }
        assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
        assertTrue(run())
        assertEquals(FILES, newFiles())
    }

    @Test
    fun anotherPdfAtThePathOfASkippedOne_isRestored() = runBlocking {
        location.storage.unreadable += BLOCKED
        startRestore()
        assertFalse(run())
        backup.skipFailedDocuments(listOf(BLOCKED))
        location.storage.unreadable.clear()
        location.file(BLOCKED).writeText("%PDF new")
        writeOldData(
            oldData.copy(
                documents = oldData.documents.map { if (it.path == BLOCKED) it.copy(size = 8, updatedAt = it.updatedAt + 1) else it }
            )
        )
        assertTrue(run())
        assertEquals("%PDF new", newFile(BLOCKED).readText())
    }

    @Test
    fun aSkippedPdfThatTheTrashListsToo_isNotDeleted() = runBlocking {
        val trashed = oldData.trash.single()
        writeOldData(
            oldData.copy(documents = oldData.documents.map { if (it.path == BLOCKED) it.copy(path = trashed.path) else it })
        )
        location.storage.unreadable += trashed.path
        startRestore()
        assertFalse(run())
        backup.skipFailedDocuments(listOf(trashed.path))
        assertTrue(run())
        assertTrue(BackupRunner(app, PATIENCE) { System.currentTimeMillis() + 31 * DAY }.run())
        assertTrue(location.file(trashed.path).exists())
    }

    /** Android ends the run while it reads the PDF at [path]. */
    private suspend fun stopRunWhenReading(
        path: String,
        reportsTimeout: Boolean = true,
        afterStop: () -> Unit = {},
        beforeReading: () -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        val runner = BackupRunner(app, PATIENCE)
        val isReading = CountDownLatch(1)
        val gate = CountDownLatch(1)
        location.storage.onRead = {
            if (it == path) {
                beforeReading()
                isReading.countDown()
                gate.await(30, TimeUnit.SECONDS)
                afterStop()
            }
        }
        val stopped = async { runCatching { runner.run() } }
        assertTrue(isReading.await(30, TimeUnit.SECONDS))
        stopped.cancel()
        gate.countDown()
        stopped.join()
        location.storage.onRead = {}
        if (reportsTimeout) runner.reportTimeout()
    }

    @Test
    fun aLostConnectionOrArchive_isNotTheDocumentsFault() = runBlocking {
        for (storage in listOf(location.storage, newStorage)) for (attempts in 1..2) {
            backup.removeLocation()
            startRestore()
            var reads = 0
            location.storage.onRead = {
                // Lost while the last document is read for the first or second time.
                if (it == oldData.documents.last().path) {
                    if (++reads == attempts) storage.isUnreachable = true
                    throw FileNotFoundException("Read error")
                }
            }
            assertFalse(run())
            assertEquals(attempts, reads)
            assertEquals(emptyList<FailedDocument>(), status().failedDocuments)
            storage.isUnreachable = false
            location.storage.onRead = {}
            assertTrue(run())
            assertEquals(FILES, newFiles())
            // Start again with an empty phone and the old backup.
            location.file(BackupData.FILE_NAME).delete()
            writeOldData(oldData)
            newStorage.directory.listFiles()!!.forEach { it.deleteRecursively() }
            repository.reconcileArchive(newArchive, emptySet(), repository.knownDocumentIds(newArchive))
        }
    }

    @Test
    fun aMissingPdfBesideAFailedOne_isNamedAsMissing() = runBlocking {
        location.file("Taxes/Tax return 2024.pdf").delete()
        location.storage.unreadable += BLOCKED
        startRestore()
        assertFalse(run())
        assertEquals(listOf(BLOCKED), status().failedDocuments.map { it.path })

        // It has gone since the user looked, so nobody may say that it stays there.
        location.file(BLOCKED).delete()
        assertTrue(run())
        assertEquals(listOf(BLOCKED, "Taxes/Tax return 2024.pdf"), status().missingDocuments)
    }

    @Test
    fun aNewRestore_forgetsWhatWasSkippedBefore() = runBlocking {
        location.storage.unreadable += BLOCKED
        startRestore()
        assertFalse(run())
        backup.skipFailedDocuments(listOf(BLOCKED))
        backup.removeLocation()
        location.storage.unreadable.clear()
        startRestore()
        assertTrue(run())
        assertEquals(FILES, newFiles())
    }

    private fun writeOldData(data: BackupData) =
        location.file(BackupData.FILE_NAME).writeText(data.toJson(Instant.EPOCH))

    private lateinit var secondStorage: SampleStorage

    private fun secondArchive(): Uri {
        secondStorage = SampleStorage(temporaryFolder.newFolder("Second archive"))
        SampleArchiveProvider.start("$AUTHORITY.second", secondStorage)
        return DocumentsContract.buildTreeDocumentUri("$AUTHORITY.second", SampleArchiveProvider.ROOT_ID)
    }

    /** Each access to either storage fails once, or loses its answer, or fails several times in a row. */
    @Test
    fun anInterruptionAtAnyAccess_losesAndDoublesNothing() = runBlocking {
        val backupBefore = File(temporaryFolder.root, "before").also { location.directory.copyRecursively(it) }
        var rounds = 0
        for (storage in listOf(location.storage, newStorage)) for (losesOnlyAnswers in listOf(false, true)) {
            for (length in listOf(1, 4)) {
                var failing = 1
                do {
                    rounds++
                    backup.removeLocation()
                    location.directory.listFiles()!!.forEach { it.deleteRecursively() }
                    backupBefore.copyRecursively(location.directory)
                    newStorage.directory.listFiles()!!.forEach { it.deleteRecursively() }
                    repository.reconcileArchive(newArchive, emptySet(), repository.knownDocumentIds(newArchive))
                    startRestore()
                    var access = 0
                    storage.losesOnlyAnswers = losesOnlyAnswers
                    storage.fails = { ++access in failing until failing + length }

                    val case = "access $failing, $length failures, only answers: $losesOnlyAnswers, " +
                        "phone: ${storage === newStorage}"
                    var runs = 0
                    while (!run()) assertTrue("$case: ${status()}", ++runs < 6)
                    storage.fails = { false }
                    assertTrue(case, run())

                    assertEquals(case, FILES, newFiles())
                    assertEquals(case, emptyList<String>(), status().missingDocuments)
                    assertEquals(case, "Police", document("Insurance", "Car policy").kind)
                    val data = location.data()
                    assertEquals(case, FILES, data.documents.map { it.path }.toSet())
                    assertEquals(case, oldData.trash.map { it.path }, data.trash.map { it.path })
                    assertEquals(case, FILES + oldData.trash.map { it.path }, location.files())
                    val wasReached = access >= failing
                    failing++
                } while (wasReached)
            }
        }
        assertTrue("Only $rounds rounds", rounds > 60)
    }

    private suspend fun startRestore() {
        val offered = backup.chooseLocation(location.uri)!!
        assertEquals(OtherBackup(location.uri, 5, newArchive), offered)
        backup.restore(offered)
    }

    private suspend fun restore() {
        startRestore()
        assertTrue("${status()}", run())
    }

    private suspend fun run() = BackupRunner(app, PATIENCE).run()

    private suspend fun status() = backup.status.first()!!

    private suspend fun select(uri: Uri) {
        app.contentResolver.takePersistableUriPermission(uri, ACCESS)
        repository.selectArchiveRoot(uri)
    }

    private suspend fun document(folder: String, title: String, archive: Uri = newArchive): ArchiveDocument =
        repository.listDocuments(archive, ArchiveFolder(folder)).entries.single { it.name == "$title.pdf" }

    private suspend fun saveScan(name: String) {
        val scan = temporaryFolder.newFile().apply { writeText("%PDF $name") }
        if (!newFile("Insurance").exists()) repository.createFolder(newArchive, "Insurance")
        repository.savePdf(Uri.fromFile(scan), newArchive, ArchiveFolder("Insurance"), name, DocumentDetails())
    }

    private fun newFile(path: String) = File(newStorage.directory, path)

    private fun newFiles(): Set<String> = newStorage.directory.pdfs()

    private fun File.pdfs(): Set<String> =
        walkTopDown().filter { it.isFile }.map { it.relativeTo(this).invariantSeparatorsPath }.toSet()

    private companion object {
        const val AUTHORITY = "com.quint.docscanner.newphone"
        const val PATIENCE = 1_000L
        const val BLOCKED = "Insurance/Car policy.pdf"
        const val DAY = 24 * 60 * 60 * 1_000L
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val DETAILS = DocumentDetails(LocalDate.of(2026, 3, 1), "Police", "Musterversicherung")
        val FILES = setOf(
            "Insurance/Car policy.pdf",
            "Insurance/Home contents.pdf",
            "Medical/Vaccination record.pdf",
            "Taxes/Tax return 2024.pdf",
            "Taxes/Assessment with a deliberately long name to check wrapping.pdf"
        )
    }
}
