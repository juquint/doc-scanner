package com.quint.docscanner.reading

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.DocumentSearchFilter
import com.quint.docscanner.acceptance.SampleArchive
import com.quint.docscanner.acceptance.SampleBackupLocation
import com.quint.docscanner.acceptance.SamplePdfTextReader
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

/** Reads scans in the sample archive without waiting for Android to start a run, and finds them again. */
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
        // Read once and for all, and older documents not at all for now.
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

        assertEquals(emptyList<Any>(), texts().observePages(archive.uri.toString()).first())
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

    private suspend fun run() = DocumentReader(app, pdfs).run()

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
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
