package com.quint.docscanner.reading

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.DocumentSearchFilter
import com.quint.docscanner.acceptance.SampleArchive
import com.quint.docscanner.acceptance.SampleArchiveProvider
import com.quint.docscanner.acceptance.SampleBackupLocation
import com.quint.docscanner.acceptance.SamplePdfTextReader
import com.quint.docscanner.acceptance.SampleStorage
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.acceptance.samplePdf
import com.quint.docscanner.backup.ArchiveBackup
import com.quint.docscanner.backup.BackupActivity
import com.quint.docscanner.backup.BackupRunner
import com.quint.docscanner.backup.BackupScheduler
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveDocument
import com.quint.docscanner.data.ArchiveFolder
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.DocumentChangedException
import com.quint.docscanner.data.DocumentDetails
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.io.IOException

/** Reads documents in the sample archive without waiting for Android to start a run, and finds them again. */
@RunWith(AndroidJUnit4::class)
class DocumentReaderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val pdfs = SamplePdfTextReader()
    private lateinit var archive: SampleArchive
    private lateinit var repository: ArchiveRepository
    private var timesScheduled = 0
    private var schedulingFailure: Exception? = null
    private var now = 1_800_000_000_000L

    @Before
    fun openArchive() = runBlocking {
        forgetProcessSingletons()
        archive = SampleArchive(temporaryFolder.root)
        val scheduler = ReadingScheduler {
            timesScheduled++
            schedulingFailure?.let { throw it }
        }
        repository = ArchiveRepository(app, readingScheduler = scheduler) { now++ }
        app.contentResolver.takePersistableUriPermission(archive.uri, ACCESS)
        repository.selectArchiveRoot(archive.uri)
    }

    @Test
    fun aNewScan_isFoundByAWordOnAnyPage() = runBlocking {
        pdfs.put("Scan", "Vertrag", "", "Kündigungsfrist")
        saveScan("Scan")
        assertEquals(emptyList<String>(), find("kundigung"))

        assertTrue(run())

        assertEquals(listOf("Scan.pdf"), find("kundigung"))
        assertEquals(listOf("Scan.pdf"), find("vertrag insurance frist"))
        assertEquals(listOf("Scan" to 1, "Scan" to 2, "Scan" to 3), pdfs.read)
        assertEquals(0, pdfs.open)
        // Read once and for all.
        assertTrue(run())
        assertEquals(3, pdfs.read.size)
    }

    @Test
    fun savingPlansTheReading_andDoesNotFailBecauseOfIt() = runBlocking {
        schedulingFailure = IllegalStateException("Not today")
        pdfs.put("Scan", "Kabel")

        assertEquals("Scan.pdf", saveScan("Scan"))
        assertEquals(1, timesScheduled)

        // The next load of the archive makes up for it.
        schedulingFailure = null
        repository.readUnreadDocuments(archive.uri)
        assertEquals(2, timesScheduled)
        run()
        repository.readUnreadDocuments(archive.uri)
        assertEquals("Nothing is left to read", 2, timesScheduled)
    }

    @Test
    fun aScanSavedWhileTheAppIsClosed_keepsItsDetailsAndIsRead() = runBlocking {
        pdfs.put("Scan", "Kabel")
        val job = launch(Dispatchers.IO, CoroutineStart.LAZY) { saveScan("Scan", DocumentDetails(kind = "Rechnung")) }
        // The screen is gone while the PDF is being written.
        archive.storage.onWrite = { job.cancel() }
        job.start()
        job.join()

        assertTrue(job.isCancelled)
        assertEquals("Rechnung", document("Scan").kind)
        assertEquals(1, timesScheduled)
        run()
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun aStoppedRun_isContinuedAtThePageItHadReached() = runBlocking {
        pdfs.put("Scan", "Eins", "Zwei", "Drei")
        saveScan("Scan")
        stopAt("Scan", 3)

        assertEquals(listOf("Scan.pdf"), find("zwei"))
        assertEquals(emptyList<String>(), find("drei"))
        assertEquals(0, pdfs.open)
        assertTrue(run())
        assertEquals(listOf("Scan" to 1, "Scan" to 2, "Scan" to 3), pdfs.read)
        assertEquals(listOf("Scan.pdf"), find("drei"))
    }

    @Test
    fun ifThePdfChangedAfterAStop_pagesOfTheTwoVersionsAreNotMixed() = runBlocking {
        pdfs.put("Scan", "Kabel", "Router")
        pdfs.put("Newer scan", "Telefon", "Fax")
        saveScan("Scan")
        stopAt("Scan", 2)
        archive.file("Insurance/Scan.pdf").writeBytes(samplePdf("Newer scan"))

        assertTrue(run())

        assertEquals(emptyList<String>(), find("kabel"))
        assertEquals(listOf("Scan.pdf"), find("telefon fax"))
    }

    @Test
    fun ifTheArchiveCannotBeReached_theScanIsReadLater() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        archive.storage.isUnreachable = true
        assertFalse(run())

        archive.storage.isUnreachable = false
        archive.storage.unreadable += "Insurance/Scan.pdf"
        assertFalse(run())

        archive.storage.unreadable.clear()
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun aPdfThatChangesOrIsStillArriving_isReadLater() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        val file = archive.file("Insurance/Scan.pdf")
        // Another version of the same size.
        archive.storage.onRead = { file.setLastModified(file.lastModified() + 10_000) }
        assertFalse(run())

        archive.storage.onRead = {}
        archive.storage.isStillArriving = true
        assertFalse(run())
        assertEquals(emptyList<File>(), pdfs.files)

        archive.storage.isStillArriving = false
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun anUnreadablePdf_isNotTriedAgainAndStopsNoOther() = runBlocking {
        pdfs.put("Good", "Kabel")
        pdfs.put("Locked", "Kabel")
        pdfs.put("Damaged", "Router", "Kabel")
        listOf("Good", "Locked", "Damaged").forEach { saveScan(it) }
        pdfs.beforeReading = { title, number ->
            if (title == "Locked" || title == "Damaged" && number == 2) throw UnreadablePdfException(SecurityException())
        }

        assertTrue(run())
        assertEquals(listOf("Good.pdf"), find("kabel"))

        pdfs.beforeReading = { title, _ -> assertEquals("Good", title) }
        assertTrue(run())
    }

    @Test
    fun aFailureThatIsNotThePdfsFault_stopsNoOtherAndIsTriedAgain() = runBlocking {
        pdfs.put("First", "Kabel")
        pdfs.put("Second", "Kabel")
        saveScan("First")
        saveScan("Second")
        pdfs.beforeReading = { title, number -> if (title == "Second" && number == 1) throw IOException("No model") }

        assertFalse(run())
        assertEquals(listOf("First.pdf"), find("kabel"))

        pdfs.beforeReading = { _, _ -> }
        assertTrue(run())
        assertEquals(setOf("First.pdf", "Second.pdf"), find("kabel").toSet())
    }

    @Test
    fun aDocumentDeletedWhileItIsRead_leavesNoText() = runBlocking {
        pdfs.put("Scan", "Kabel", "Router")
        saveScan("Scan")
        val scan = document("Scan")
        pdfs.beforeReading = { _, number ->
            if (number == 2) repository.deleteDocument(archive.uri, ArchiveFolder("Insurance"), scan)
        }

        assertTrue(run())

        assertTrue(texts().observePages(archive.uri.toString()).first().none { it.documentId == scan.metadataId })
        // A new document of that name does not take over anything.
        saveScan("Scan")
        assertEquals(emptyList<String>(), find("kabel"))
    }

    @Test
    fun aScanWithTheAddressOfADocumentDeletedOutsideTheApp_startsWithoutItsText() = runBlocking {
        pdfs.put("Scan", "Kabel")
        pdfs.put("Other", "Router")
        saveScan("Scan")
        run()
        assertTrue(archive.file("Insurance/Scan.pdf").delete())

        saveScan("Scan", content = "Other")
        assertEquals(emptyList<String>(), find("kabel"))
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("router"))
        assertEquals(emptyList<String>(), find("kabel"))
    }

    @Test
    fun aDocumentRenamedMeanwhile_isReadInTheSameRun() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        val scan = document("Scan")
        archive.storage.onRead = {
            archive.storage.onRead = {}
            runBlocking { repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), scan, "Renamed") }
        }

        assertTrue(run())
        assertEquals(listOf("Renamed.pdf"), find("kabel"))
    }

    @Test
    fun aScanSavedDuringARun_isReadByIt() = runBlocking {
        pdfs.put("First", "Kabel")
        pdfs.put("Second", "Kabel")
        saveScan("First")
        pdfs.beforeReading = { title, number -> if (title == "First" && number == 1) saveScan("Second") }

        assertTrue(run())
        assertEquals(setOf("First.pdf", "Second.pdf"), find("kabel").toSet())
    }

    @Test
    fun readingChangesNeitherTheDocumentNorTheBackup() = runBlocking {
        val location = SampleBackupLocation(temporaryFolder.root)
        val backup = ArchiveBackup(app, NoBackupScheduler, 1_000L) { now }
        backup.chooseLocation(location.uri)
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        assertTrue(BackupRunner(app, 1_000L) { now }.run())
        assertEquals(0, backup.status.first()!!.waitingDocuments)
        val document = document("Scan")
        val pdf = archive.file("Insurance/Scan.pdf").readBytes()
        val data = location.data()

        assertTrue(run())

        assertEquals(document, document("Scan"))
        assertArrayEquals(pdf, archive.file("Insurance/Scan.pdf").readBytes())
        assertEquals(0, backup.status.first()!!.waitingDocuments)
        assertTrue(BackupRunner(app, 1_000L) { now }.run())
        assertEquals(data.documents, location.data().documents)
        assertTrue(location.directory.walk().filter { it.isFile }.none { "Kabel" in it.readText() })
    }

    @Test
    fun onlyTheCurrentArchiveIsReadAndSearched() = runBlocking {
        pdfs.put("Scan", "Kabel")
        pdfs.put("Later", "Kabel")
        saveScan("Scan")
        run()
        saveScan("Later")
        val documents = documents()
        val other = Uri.parse("content://other/tree/root")
        repository.selectArchiveRoot(other)

        assertTrue(run())
        assertEquals(1, pdfs.read.size)
        assertEquals(emptyList<ArchiveDocument>(), search.find(other, documents, DocumentSearchFilter("kabel")).first())
    }

    @Test
    fun newScansAreReadFirst_thenTheOthersFromNewToOld() = runBlocking {
        OLDER.forEach { pdfs.put(it, "Kabel") }
        pdfs.put("Scan", "Kabel")
        // The clock of the phone was wrong, so only the origin of the scan puts it first.
        now = 1_000_000_000_000L
        saveScan("Scan")

        assertTrue(run())

        assertEquals(listOf("Scan") + OLDER, pdfs.read.map { it.first })
        assertEquals(setOf("Car policy.pdf", "Home contents.pdf", "Scan.pdf"), find("kabel").toSet())
    }

    @Test
    fun aPdfThatWasCopiedIn_isReadOnceTheAppHasSeenIt() = runBlocking {
        run()
        pdfs.put("Copiedpdf", "Kabel")
        archive.addDocument("Insurance/Copied.pdf")

        assertEquals(emptyList<String>(), find("kabel"))
        repository.readUnreadDocuments(archive.uri)
        assertEquals(1, timesScheduled)
        assertTrue(run())
        assertEquals(listOf("Copied.pdf"), find("kabel"))
    }

    @Test
    fun aChangedPdf_isReadAgain_andItsOldTextCountsUntilThatIsComplete() = runBlocking {
        pdfs.put("Scan", "Kabel", "Router", "Modem")
        pdfs.put("Second version", "Telefon", "Fax")
        pdfs.put("Third version", "Drucker", "Toner")
        saveScan("Scan")
        run()
        archive.file("Insurance/Scan.pdf").writeBytes(samplePdf("Second version"))
        documents()
        repository.readUnreadDocuments(archive.uri)
        assertEquals("After saving and now", 2, timesScheduled)

        stopAt("Second version", 2)
        assertEquals(listOf("Scan.pdf"), find("kabel modem"))
        assertEquals(emptyList<String>(), find("telefon"))

        // Changed once more before that was done.
        archive.file("Insurance/Scan.pdf").writeBytes(samplePdf("Third version"))
        stopAt("Third version", 2)
        assertEquals(listOf("Scan.pdf"), find("kabel modem"))
        assertEquals(emptyList<String>(), find("drucker"))

        pdfs.read.clear()
        assertTrue(run())
        assertEquals("Goes on where it was", listOf("Third version" to 2), pdfs.read)
        assertEquals(listOf("Scan.pdf"), find("drucker toner"))
        listOf("kabel", "modem", "telefon").forEach { assertEquals(it, emptyList<String>(), find(it)) }
    }

    @Test
    fun anotherDateAlone_isAChangeToo() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        run()
        val file = archive.file("Insurance/Scan.pdf")
        pdfs.put("Scan", "Router")
        file.setLastModified(file.lastModified() + 10_000)

        documents()
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("router"))
        assertEquals(emptyList<String>(), find("kabel"))
    }

    @Test
    fun aPdfThatHasBecomeUnreadable_losesItsText_andIsReadAgainAfterTheNextChange() = runBlocking {
        pdfs.put("Scan", "Kabel")
        pdfs.put("Locked", "Kabel")
        pdfs.put("Unlocked", "Router")
        saveScan("Scan")
        run()
        val file = archive.file("Insurance/Scan.pdf")
        file.writeBytes(samplePdf("Locked"))
        documents()
        pdfs.beforeReading = { title, _ -> if (title == "Locked") throw UnreadablePdfException() }
        assertTrue(run())
        assertEquals(emptyList<String>(), find("kabel"))

        file.writeBytes(samplePdf("Unlocked"))
        documents()
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("router"))
    }

    @Test
    fun aRenamedDocument_keepsItsTextWithoutBeingReadAgain_thoughItsFileHasANewDate() = runBlocking {
        archive.storage.changesDateWhenRenaming = true
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        run()
        val file = archive.file("Insurance/Scan.pdf")
        file.setLastModified(1_700_000_000_000L)
        documents()
        run()
        pdfs.read.clear()

        rename("Scan", "Renamed")
        assertEquals(listOf("Renamed.pdf"), find("kabel"))
        assertTrue(run())
        assertEquals(emptyList<Any>(), pdfs.read)

        // The new date is known now, so a change after that is noticed.
        pdfs.put("Scan", "Router")
        archive.file("Insurance/Renamed.pdf").setLastModified(1_750_000_000_000L)
        documents()
        run()
        assertEquals(listOf("Renamed.pdf"), find("router"))
    }

    @Test
    fun aPdfThatWasChangedRightBeforeItIsRenamed_isReadAgain() = runBlocking {
        archive.storage.changesDateWhenRenaming = true
        pdfs.put("Scan", "Kabel")
        pdfs.put("Edit", "Router")
        saveScan("Scan")
        run()
        val scan = document("Scan")
        archive.file("Insurance/Scan.pdf").apply {
            writeBytes(samplePdf("Edit"))
            setLastModified(1_700_000_000_000L)
        }

        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), scan, "Renamed")
        assertEquals(listOf("Renamed.pdf"), find("kabel"))
        assertTrue(run())
        assertEquals(listOf("Renamed.pdf"), find("router"))
        assertEquals(emptyList<String>(), find("kabel"))
    }

    /** The folder cannot be listed any more once the document has its new name. Then the app is closed. */
    @Test
    fun anUnconfirmedChangeOfCase_keepsTheTextAfterARestart() = runBlocking {
        archive.storage.changesDateWhenRenaming = true
        pdfs.put("Scan", "Kabel", "Router")
        saveScan("Scan")
        run()
        val scan = document("Scan")
        archive.makeUnlistableOnceRenaming("Insurance")
        val failure = runCatching {
            repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), scan, "SCAN")
        }.exceptionOrNull()
        assertTrue("$failure", failure is DocumentChangedException)
        archive.makeReadable()
        pdfs.read.clear()

        repository = ArchiveRepository(app, readingScheduler = { timesScheduled++ }) { now++ }
        val known = repository.knownDocumentIds(archive.uri)
        val listed = repository.listFolders(archive.uri).entries
            .flatMap { repository.listDocuments(archive.uri, it).entries }
        repository.reconcileArchive(archive.uri, listed.map { it.uri.toString() }.toSet(), known)

        assertEquals(listOf("SCAN.pdf"), find("kabel router"))
        assertTrue(run())
        assertEquals(emptyList<Any>(), pdfs.read)
    }

    @Test
    fun ifTheStorageKnowsNeitherSizeNorDate_aDocumentIsReadOnce() = runBlocking {
        archive.storage.hidesVersions = true
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        run()
        documents()
        assertTrue(run())
        assertEquals(1, pdfs.read.size)
        assertEquals(listOf("Scan.pdf"), find("kabel"))

        // Nor when it says so after all.
        archive.storage.hidesVersions = false
        documents()
        assertTrue(run())
        assertEquals(1, pdfs.read.size)
    }

    @Test
    fun aFailedOrShortenedListing_changesNoText() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        run()
        val before = documents()
        listOf<() -> Unit>(
            { archive.makeUnlistable("Insurance") },
            { archive.makeListedInPart("Insurance") },
            { archive.makeStillLoading("Insurance") }
        ).forEach { disturb ->
            disturb()
            val listing = runCatching { repository.listDocuments(archive.uri, ArchiveFolder("Insurance")) }.getOrNull()
            assertTrue(listing?.isComplete != true)
            archive.makeReadable()
        }

        assertTrue(run())
        assertEquals(1, pdfs.read.size)
        assertEquals(
            listOf("Scan.pdf"),
            search.find(archive.uri, before, DocumentSearchFilter("kabel")).first().map { it.document.name }
        )
    }

    @Test
    fun withoutAFreeNetwork_onlyAnArchiveOnThePhoneIsRead() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        assertTrue(run(isOnFreeNetwork = false))
        assertEquals(emptyList<Any>(), pdfs.read)

        val onPhone = File(temporaryFolder.root, "Phone").apply { File(this, "Letters").mkdirs() }
        File(onPhone, "Letters/Letter.pdf").writeBytes(samplePdf("Letter"))
        pdfs.put("Letter", "Router")
        val authority = "com.android.externalstorage.documents"
        SampleArchiveProvider.start(authority, SampleStorage(onPhone))
        val phone = DocumentsContract.buildTreeDocumentUri(authority, SampleArchiveProvider.ROOT_ID)
        app.contentResolver.takePersistableUriPermission(phone, ACCESS)
        repository.selectArchiveRoot(phone)
        repository.listDocuments(phone, ArchiveFolder("Letters"))
        // While that is read, the user goes back to the other archive.
        pdfs.beforeReading = { _, _ -> repository.selectArchiveRoot(archive.uri) }

        assertTrue(run(isOnFreeNetwork = false))
        assertEquals(listOf("Letter" to 1), pdfs.read)
    }

    @Test
    fun ifTheArchiveIsGone_notEveryDocumentIsTried() = runBlocking {
        var accesses = 0
        archive.storage.fails = { ++accesses > 0 }

        assertFalse(run())
        assertEquals("The first document and the archive", 2, accesses)
    }

    @Test
    fun workForAnArchiveThatIsNoLongerChosen_isNotPlanned() = runBlocking {
        repository.selectArchiveRoot(Uri.parse("content://other/tree/root"))
        repository.readUnreadDocuments(archive.uri)
        assertEquals(0, timesScheduled)
    }

    @Test
    fun readingAndBackup_doNotWaitForEachOther() = runBlocking {
        val location = SampleBackupLocation(temporaryFolder.root)
        ArchiveBackup(app, NoBackupScheduler, 1_000L) { now }.chooseLocation(location.uri)
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        var isBackedUp = false
        pdfs.beforeReading = { _, number ->
            if (number == 1) isBackedUp = withTimeout(20_000) { BackupRunner(app, 1_000L) { now }.run() }
        }
        assertTrue(run())
        assertTrue(isBackedUp)
        assertTrue("Insurance/Scan.pdf" in location.files())

        pdfs.beforeReading = { _, _ -> }
        pdfs.put("Second", "Kabel")
        saveScan("Second")
        var isRead = false
        archive.storage.onRead = {
            archive.storage.onRead = {}
            isRead = runBlocking { withTimeout(20_000) { run() } }
        }
        assertTrue(BackupRunner(app, 1_000L) { now }.run())
        assertTrue(isRead)
        assertEquals(setOf("Scan.pdf", "Second.pdf"), find("kabel").toSet())
        assertTrue("Insurance/Second.pdf" in location.files())
    }

    @Test
    fun anOpenSearch_followsTheReading() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        val documents = documents()
        val isSearching = CompletableDeferred<Unit>()
        val found = async(Dispatchers.IO) {
            search.find(archive.uri, documents, DocumentSearchFilter("kabel")).first {
                isSearching.complete(Unit)
                it.isNotEmpty()
            }
        }
        isSearching.await()

        run()
        assertEquals(listOf("Scan.pdf"), found.await().map { it.document.name })
    }

    @Test
    fun copiesOfDocuments_doNotStayInTheCache() = runBlocking {
        pdfs.put("Scan", "Kabel", "Router")
        saveScan("Scan")
        val leftover = File(app.cacheDir, "reading/leftover.pdf").apply {
            parentFile!!.mkdirs()
            writeText("Kabel")
        }
        stopAt("Scan", 2)

        assertFalse(leftover.exists())
        assertEquals(1, pdfs.files.size)
        assertFalse(pdfs.files.single().exists())
    }

    @Test
    fun theLog_hasNoTextAndNoNames() = runBlocking {
        listOf("Geheim", "Privat", "Vertraulich").forEach {
            pdfs.put(it, "Kontonummer")
            saveScan(it)
        }
        pdfs.beforeReading = { title, number ->
            if (title == "Privat") throw UnreadablePdfException(IOException("Privat Kontonummer"))
            if (title == "Vertraulich" && number == 1) throw IOException("Vertraulich Kontonummer")
        }
        run()
        find("kontonummer")

        val logged = ShadowLog.getLogs().map { "${it.msg} ${it.throwable?.stackTraceToString()}" }
        assertEquals(1, logged.count { "A PDF cannot be read" in it })
        assertEquals(1, logged.count { "Could not read a document now" in it })
        listOf("Kontonummer", "Geheim", "Privat", "Vertraulich").forEach { secret ->
            assertTrue(secret, logged.none { secret.lowercase() in it.lowercase() })
        }
    }

    private suspend fun run(isOnFreeNetwork: Boolean = true) = DocumentReader(app, pdfs).run(isOnFreeNetwork)

    /** Runs until the page with this [number] is about to be read, and is stopped by Android there. */
    private suspend fun stopAt(title: String, number: Int) = coroutineScope {
        val hasReached = CompletableDeferred<Unit>()
        pdfs.beforeReading = { current, page ->
            if (current == title && page == number) {
                hasReached.complete(Unit)
                awaitCancellation()
            }
        }
        val run = launch { run() }
        hasReached.await()
        run.cancelAndJoin()
        pdfs.beforeReading = { _, _ -> }
    }

    private suspend fun saveScan(
        name: String,
        details: DocumentDetails = DocumentDetails(),
        content: String = name
    ): String {
        val scan = File(temporaryFolder.root, "$content-source.pdf").apply { writeBytes(samplePdf(content)) }
        return repository.savePdf(Uri.fromFile(scan), archive.uri, ArchiveFolder("Insurance"), name, details)
    }

    private suspend fun rename(from: String, to: String) =
        repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), document(from), to)

    private suspend fun documents(): List<ArchiveDocument> =
        repository.listDocuments(archive.uri, ArchiveFolder("Insurance")).entries

    private suspend fun document(title: String) = documents().single { it.name == "$title.pdf" }

    private fun texts() = ArchiveDatabase.getInstance(app).documentTextDao()

    private val search by lazy { RoomTextSearch(texts()) }

    /** The names of the documents that are found in the text. One instance, so also with what it remembers. */
    private suspend fun find(query: String): List<String> =
        search.find(archive.uri, documents(), DocumentSearchFilter(query)).first().map { it.document.name }

    private object NoBackupScheduler : BackupScheduler {
        override suspend fun schedule(allowsMobileData: Boolean) = Unit
        override suspend fun retry(allowsMobileData: Boolean) = Unit
        override suspend fun restart(allowsMobileData: Boolean) = Unit
        override fun cancel() = Unit
        override val activity: Flow<BackupActivity?> = flowOf(null)
    }

    private companion object {
        /** The titles in the PDFs of the sample archive, the newest first. */
        val OLDER = listOf(
            "Car policypdf",
            "Home contentspdf",
            "Assessment with a deliberately long name to check wrappingpdf",
            "Tax return 2024pdf",
            "Vaccination recordpdf"
        )
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
