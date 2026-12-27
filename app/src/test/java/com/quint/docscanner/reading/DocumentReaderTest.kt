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
import com.quint.docscanner.data.ReadingProgress
import com.quint.docscanner.data.UnreadableDocument
import com.quint.docscanner.filterAndSortDocuments
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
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
import java.util.concurrent.CountDownLatch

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

    /** Whether Android says that it stops runs because they take too long. */
    private var isOutOfTime = false
    private var freeSpace = Long.MAX_VALUE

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
        now += 5 * MINUTE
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
        now += 5 * MINUTE
        assertFalse(run())
        assertEquals(emptyList<File>(), pdfs.files)

        archive.storage.isStillArriving = false
        now += 10 * MINUTE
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

        assertTrue(runAndConfirm())
        assertEquals(listOf("Good.pdf"), find("kabel"))
        // Without its text, it is found as before.
        assertEquals(
            listOf("Locked.pdf"),
            filterAndSortDocuments(documents(), DocumentSearchFilter("insurance locked")).map { it.name }
        )

        pdfs.beforeReading = { title, _ -> assertEquals("Good", title) }
        documents()
        assertTrue(run())
    }

    @Test
    fun aPdfOfWhichNothingHasArrivedYet_isUnreadUntilItIsThere() = runBlocking {
        run()
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        val file = archive.file("Insurance/Scan.pdf")
        val content = file.readBytes()
        // Nothing says that more is to come.
        file.writeBytes(ByteArray(0))
        now = (result() as ReadingResult.Waiting).until
        assertEquals(ReadingProgress(read = OLDER.size, unread = 1), progress())

        file.writeBytes(content)
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun aPdfIsUnreadable_onlyIfTheSameFileCannotBeReadSomeMinutesLater() = runBlocking {
        run()
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        var tries = 0
        pdfs.beforeReading = { _, _ ->
            tries++
            throw UnreadablePdfException()
        }
        val start = now
        val waiting = result() as ReadingResult.Waiting
        assertTrue("${waiting.until - start}", waiting.until in start + 5 * MINUTE..start + 30 * MINUTE)
        // However often the app is opened meanwhile.
        assertEquals(waiting, result())
        assertEquals(1, tries)

        // Another version, which nobody has tried yet.
        now = waiting.until
        archive.file("Insurance/Scan.pdf").appendText("%")
        now = (result() as ReadingResult.Waiting).until
        assertEquals(ReadingProgress(read = OLDER.size, unread = 1), progress())

        // A lost connection says nothing about it.
        archive.storage.isUnreachable = true
        assertEquals(ReadingResult.Failed(hasRead = false), result())
        archive.storage.isUnreachable = false
        assertTrue(run())
        assertEquals(3, tries)
        assertEquals(listOf("Scan.pdf"), progress().unreadable.map { it.name })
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
    fun aRename_doesNotCountAgainstTheDocument() = runBlocking {
        run()
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        val scan = document("Scan")
        archive.storage.onRead = {
            archive.storage.onRead = {}
            runBlocking { repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), scan, "Renamed") }
        }
        pdfs.beforeReading = { _, _ -> throw IOException() }

        assertEquals("Only its first failure", ReadingResult.Failed(hasRead = false), result())
        assertTrue(result() is ReadingResult.Waiting)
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
    fun aDocumentThatEndsTheAppTwice_isHeldBack_andTriedAgainTheNextDay() = runBlocking {
        pdfs.put("Good", "Kabel")
        pdfs.put("Bad", "Kabel")
        saveScan("Good")
        // The newest, so it comes first.
        saveScan("Bad")
        repeat(2) { crashAt("Bad", 0) }
        assertEquals("The others have not had their turn", emptyList<String>(), find("kabel"))

        val failedAt = now
        val waiting = result() as ReadingResult.Waiting
        assertEquals(listOf("Good.pdf"), find("kabel"))
        assertTrue("${waiting.until - failedAt}", waiting.until in failedAt + DAY - 1_000..failedAt + DAY)

        // It keeps to that, however often the app is opened.
        assertEquals(waiting, result())
        assertEquals(listOf("Good" to 1), pdfs.read)

        now = waiting.until
        assertTrue(run())
        assertEquals(setOf("Good.pdf", "Bad.pdf"), find("kabel").toSet())
    }

    @Test
    fun aDocumentThatFailsAgain_waitsLongerEachTime_butNeverForGood() = runBlocking {
        run()
        pdfs.put("Bad", "Kabel")
        saveScan("Bad")
        pdfs.beforeReading = { _, _ -> throw OutOfMemoryError() }
        assertEquals(ReadingResult.Failed(hasRead = false), result())

        val days = List(8) {
            val start = now
            val until = (result() as ReadingResult.Waiting).until
            now = until
            (until - start + DAY / 2) / DAY
        }
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L, 32L, 32L, 32L), days)
    }

    @Test
    fun aHeldBackDocument_isTriedAtOnce_whenItsFileHasChanged() = runBlocking {
        run()
        pdfs.put("Bad", "Kabel")
        pdfs.put("Repaired", "Router")
        saveScan("Bad")
        repeat(2) { crashAt("Bad", 1) }
        documents()
        assertTrue(result() is ReadingResult.Waiting)

        archive.file("Insurance/Bad.pdf").writeBytes(samplePdf("Repaired"))
        documents()
        assertTrue(run())
        assertEquals(listOf("Bad.pdf"), find("router"))
    }

    @Test
    fun aLongDocumentThatEndsTheAppAgainAndAgain_goesOnAsLongAsPagesAreAdded() = runBlocking {
        run()
        pdfs.put("Contract", "Eins", "Zwei", "Drei", "Vier", "Fünf")
        saveScan("Contract")

        (2..5).forEach { crashAt("Contract", it) }

        assertTrue(run())
        assertEquals("No page is read twice", listOf("Contract" to 5), pdfs.read)
        assertEquals(listOf("Contract.pdf"), find("eins funf"))
    }

    @Test
    fun aRunStoppedForOtherReasons_doesNotCountAgainstTheDocument() = runBlocking {
        run()
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        // The connection, the battery or the user, however long it took.
        repeat(4) { stopAt("Scan", 1, after = 9 * MINUTE) }
        // Android's time limit, soon after the document was begun.
        isOutOfTime = true
        repeat(4) { stopAt("Scan", 1, after = 4 * MINUTE) }

        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun aPageThatTakesUpTheWholeTimeTwice_holdsItsDocumentBack() = runBlocking {
        pdfs.put("Good", "Kabel")
        pdfs.put("Slow", "Eins", "Kabel")
        saveScan("Good")
        saveScan("Slow")
        isOutOfTime = true
        repeat(2) { stopAt("Slow", 2, after = 6 * MINUTE) }

        assertTrue(result() is ReadingResult.Waiting)
        assertEquals(listOf("Good.pdf"), find("kabel"))
    }

    @Test
    fun aLostConnection_doesNotLengthenTheWaitOfAHeldBackDocument() = runBlocking {
        run()
        pdfs.put("Bad", "Kabel")
        saveScan("Bad")
        repeat(2) { crashAt("Bad", 1) }
        now = (result() as ReadingResult.Waiting).until
        archive.storage.isUnreachable = true
        assertEquals(ReadingResult.Failed(hasRead = false), result())

        archive.storage.isUnreachable = false
        assertTrue(run())
        assertEquals(listOf("Bad.pdf"), find("kabel"))
    }

    @Test
    fun ifTheArchiveIsLostAgainAndAgain_noDocumentIsHeldBack() = runBlocking {
        run()
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        repeat(3) {
            // While the PDF is being copied.
            archive.storage.onRead = { archive.storage.isUnreachable = true }
            assertEquals(ReadingResult.Failed(hasRead = false), result())
            archive.storage.isUnreachable = false
        }

        archive.storage.onRead = {}
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun aBadConnection_holdsNoDocumentBackForDays() = runBlocking {
        run()
        val scans = listOf("One", "Two", "Three")
        scans.forEach {
            pdfs.put(it, "Kabel")
            saveScan(it)
        }
        // The archive answers, but no PDF gets here, or not even its size and date.
        val ids = scans.map { "Insurance/$it.pdf" }
        listOf(archive.storage.unreadable, archive.storage.unqueryable).forEach { disturbed ->
            disturbed += ids
            repeat(3) {
                assertFalse(run())
                now += 5 * MINUTE
            }
            disturbed.clear()
        }

        now += 60 * MINUTE
        assertTrue(run())
        assertEquals(scans.map { "$it.pdf" }.toSet(), find("kabel").toSet())
    }

    @Test
    fun anAppThatIsClosedTwiceWhileCopying_doesNotHoldTheDocumentBack() = runBlocking {
        run()
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        repeat(2) {
            crashWhileCopying()
            now += 10 * MINUTE
        }

        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun scansThatCannotBeCopied_doNotKeepTheOthersWaiting() = runBlocking {
        OLDER.forEach { pdfs.put(it, "Kabel") }
        List(4) { "Bad$it" }.forEach {
            saveScan(it)
            archive.storage.unreadable += "Insurance/$it.pdf"
        }

        repeat(2) {
            result()
            now += 5 * MINUTE
        }
        assertEquals(OLDER.toSet(), pdfs.read.map { it.first }.toSet())
    }

    @Test
    fun aPdfThatCanNeverBeCopied_isTriedLessAndLess_butEachDay() = runBlocking {
        run()
        saveScan("Bad")
        archive.storage.unreadable += "Insurance/Bad.pdf"
        val copies = mutableListOf<Long>()
        archive.storage.onRead = { copies += now }

        val start = now
        while (now < start + 10 * DAY) runAsPlanned()

        assertTrue("${copies.size}", copies.size in 10..40)
        assertTrue(copies.zipWithNext().all { (one, next) -> next - one < DAY })
    }

    @Test
    fun aCopyThatTakesUpTheWholeTime_doesNotKeepTheOthersWaiting() = runBlocking {
        OLDER.forEach { pdfs.put(it, "Kabel") }
        saveScan("Large")
        isOutOfTime = true
        // Android stops the run in the middle of the copy.
        coroutineScope {
            val run = launch(start = CoroutineStart.LAZY) { run() }
            archive.storage.onRead = {
                archive.storage.onRead = {}
                now += 10 * MINUTE
                run.cancel()
            }
            run.start()
        }

        val copied = mutableListOf<String>()
        archive.storage.onRead = { copied += it }
        result()
        assertEquals(OLDER, pdfs.read.map { it.first })
        assertFalse("Insurance/Large.pdf" in copied)
    }

    @Test
    fun aRunEndsItselfBeforeAndroidDoes_andTheNextOneGoesOn() = runBlocking {
        run()
        pdfs.put("Contract", *Array(20) { "Seite" })
        saveScan("Contract")
        pdfs.beforeReading = { _, number -> if (number > 0) now += MINUTE }

        assertEquals(ReadingResult.OutOfTime, result())
        assertEquals(8, pdfs.read.size)
        assertEquals(ReadingResult.OutOfTime, result())
        assertTrue(run())
        assertEquals((1..20).map { "Contract" to it }, pdfs.read)
    }

    @Test
    fun ifNothingCanBeRecognised_theArchiveIsNotCopiedAgainAndAgain() = runBlocking {
        OLDER.forEach { pdfs.put(it, "Kabel") }
        val copied = mutableListOf<String>()
        archive.storage.onRead = { copied += it }
        pdfs.beforeReading = { _, _ -> throw UnsatisfiedLinkError() }

        var waiting = result() as ReadingResult.Waiting
        assertEquals(3, copied.size)
        assertTrue(waiting.until in now..now + 60 * MINUTE)
        // Opening the app does not change that.
        assertEquals(waiting, result())
        assertEquals(3, copied.size)

        // One each hour, and another one each time.
        repeat(5) {
            now = waiting.until
            waiting = result() as ReadingResult.Waiting
        }
        assertEquals(8, copied.size)
        assertEquals(OLDER.size, copied.toSet().size)

        // Once it works again, those that have failed twice follow within a day.
        now = waiting.until
        pdfs.beforeReading = { _, _ -> }
        waiting = result() as ReadingResult.Waiting
        assertEquals(OLDER.drop(3), pdfs.read.map { it.first })
        assertTrue(waiting.until < now + DAY)
        now += DAY
        assertTrue(run())
        assertEquals(setOf("Car policy.pdf", "Home contents.pdf"), find("kabel").toSet())
    }

    @Test
    fun ifEachDocumentEndsTheApp_itDoesNotCrashAgainAndAgain() = runBlocking {
        OLDER.forEach { pdfs.put(it, "Kabel") }
        listOf(0, 0, 1, 1, 2).forEach { crashAt(OLDER[it], 0) }

        val waiting = result() as ReadingResult.Waiting
        assertEquals(emptyList<Any>(), pdfs.read)
        assertTrue(waiting.until <= now + 60 * MINUTE)
    }

    @Test
    fun severalBadDocumentsInARow_doNotKeepTheOthersWaiting() = runBlocking {
        OLDER.forEach { pdfs.put(it, "Kabel") }
        val bad = List(4) { "Bad$it" }
        bad.forEach {
            pdfs.put(it, "Router")
            saveScan(it)
        }
        pdfs.beforeReading = { title, _ -> if (title in bad) throw IOException() }

        // Within three hours, though the bad ones are the newest.
        repeat(4) { now = (result() as ReadingResult.Waiting).until }
        assertEquals(OLDER.toSet(), pdfs.read.map { it.first }.toSet())
    }

    @Test
    fun threeDocumentsThatFailAgainAndAgain_areHeldBack_thoughAllOthersAreRead() = runBlocking {
        run()
        listOf("One", "Two", "Three").forEach {
            pdfs.put(it, "Kabel")
            saveScan(it)
        }
        var tries = 0
        pdfs.beforeReading = { _, _ ->
            tries++
            throw OutOfMemoryError()
        }

        val start = now
        while (now < start + 10 * DAY) runAsPlanned()
        // Two each, and then after 1, 2 and 4 days.
        assertEquals(15, tries)
    }

    @Test
    fun aLostConnectionDuringThePause_leavesTheTriesAsTheyWere() = runBlocking {
        run()
        listOf("Third", "Second", "First").forEach {
            pdfs.put(it, "Kabel")
            saveScan(it)
        }
        repeat(2) { crashAt("First", 0) }
        val tried = mutableListOf<String>()
        pdfs.beforeReading = { title, _ ->
            tried += title
            throw OutOfMemoryError()
        }
        assertTrue(result() is ReadingResult.Waiting)
        assertEquals(listOf("Second", "Third"), tried)

        // The turn of the first one, which waits the longest.
        now += DAY
        archive.storage.onRead = { archive.storage.isUnreachable = true }
        assertEquals(ReadingResult.Failed(hasRead = false), result())
        archive.storage.onRead = {}
        archive.storage.isUnreachable = false
        tried.clear()
        result()
        assertEquals(listOf("First"), tried)

        val start = now
        while (now < start + 2 * DAY - 60 * MINUTE) runAsPlanned()
        assertEquals("It has failed three times", 1, tried.count { it == "First" })
    }

    @Test
    fun manyDocumentsDeletedOutsideTheApp_doNotKeepTheOthersWaiting() = runBlocking {
        val gone = List(5) { "Gone$it" }
        pdfs.put("Good", "Kabel")
        saveScan("Good")
        gone.forEach { saveScan(it) }
        gone.forEach { assertTrue(archive.file("Insurance/$it.pdf").delete()) }

        result()
        assertEquals(listOf("Good.pdf"), find("kabel"))
    }

    @Test
    fun ifNoDocumentCanBeCopied_theRunEndsSoon() = runBlocking {
        archive.storage.isStillArriving = true
        assertEquals(3, copiesOfAFailedRun())
    }

    @Test
    fun ifThePhoneIsFull_nothingIsCopiedAndNoDocumentHeldBack() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        freeSpace = 1_000_000
        repeat(3) { assertEquals(0, copiesOfAFailedRun()) }

        freeSpace = Long.MAX_VALUE
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("kabel"))
    }

    @Test
    fun aPdfThatDoesNotFitOnThePhone_isNotCopied_andStopsNoOther() = runBlocking {
        pdfs.put("Small", "Kabel")
        pdfs.put("Large", "Kabel")
        saveScan("Small")
        saveScan("Large")
        archive.file("Insurance/Large.pdf").appendText("%".repeat(100_000))
        freeSpace = 50 * 1024 * 1024L + 50_000
        val copied = mutableListOf<String>()
        archive.storage.onRead = { copied += it }

        repeat(2) { result() }
        assertTrue(result() is ReadingResult.Waiting)
        assertEquals(listOf("Small.pdf"), find("kabel"))
        assertFalse("Insurance/Large.pdf" in copied)
    }

    @Test
    fun aPdfThatChangesWhileItsPagesAreRead_endsUpWithItsNewText() = runBlocking {
        pdfs.put("Scan", "Kabel", "Router")
        pdfs.put("Newer scan", "Telefon", "Fax")
        saveScan("Scan")
        pdfs.beforeReading = { title, number ->
            if (title == "Scan" && number == 2) archive.file("Insurance/Scan.pdf").writeBytes(samplePdf("Newer scan"))
        }
        assertFalse(run())

        // Without the app having listed the folder.
        assertTrue(run())
        assertEquals(listOf("Scan.pdf"), find("telefon fax"))
        assertEquals(emptyList<String>(), find("kabel"))
    }

    @Test
    fun aDocumentRenamedWhileItsPagesAreRead_isNotReadAgain() = runBlocking {
        archive.storage.changesDateWhenRenaming = true
        pdfs.put("Scan", "Kabel", "Router")
        saveScan("Scan")
        archive.file("Insurance/Scan.pdf").setLastModified(1_700_000_000_000L)
        val scan = document("Scan")
        pdfs.beforeReading = { _, number ->
            if (number == 2) repository.renameDocument(archive.uri, ArchiveFolder("Insurance"), scan, "Renamed")
        }

        assertTrue(run())
        documents()
        assertTrue(run())
        assertEquals(listOf("Scan" to 1, "Scan" to 2), pdfs.read)
        assertEquals(listOf("Renamed.pdf"), find("kabel router"))
    }

    @Test
    fun aClockThatWasWrong_doesNotHoldADocumentBack() = runBlocking {
        run()
        pdfs.put("Bad", "Kabel")
        saveScan("Bad")
        now += 1_000 * DAY
        repeat(2) { crashAt("Bad", 1) }
        now -= 1_000 * DAY

        assertTrue(run())
        assertEquals(listOf("Bad.pdf"), find("kabel"))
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
        assertTrue(runAndConfirm())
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

    @Test
    fun theProgress_followsTheReading_forTheDocumentsOfThisArchive() = runBlocking {
        assertEquals(ReadingProgress(read = 0, unread = OLDER.size), progress())
        pdfs.put("Kabel", "Kabel")
        pdfs.put("Locked", "Geheim")
        saveScan("Kabel")
        saveScan("Locked")
        assertEquals(ReadingProgress(read = 0, unread = 7), progress())

        pdfs.beforeReading = { title, _ -> if (title == "Locked") throw UnreadablePdfException() }
        assertTrue(runAndConfirm())
        val locked = UnreadableDocument("Locked.pdf", "Insurance")
        assertEquals(ReadingProgress(read = 6, unread = 0, unreadable = listOf(locked)), progress())

        // Its old text still counts, but not what it says now.
        now += MINUTE
        archive.file("Insurance/Kabel.pdf").writeBytes(samplePdf("Router and more"))
        documents()
        assertEquals(ReadingProgress(read = 5, unread = 1, unreadable = listOf(locked)), progress())

        rename("Locked", "Letter")
        assertEquals(listOf("Letter.pdf"), progress().unreadable.map { it.name })
        repository.deleteDocument(archive.uri, ArchiveFolder("Insurance"), document("Letter"))
        assertEquals(ReadingProgress(read = 5, unread = 1), progress())

        val otherArchive = SampleBackupLocation(temporaryFolder.root).uri
        assertEquals(ReadingProgress(read = 0, unread = 0), repository.readingProgress(otherArchive).first())
    }

    @Test
    fun aDocumentThatIsHeldBack_isStillUnread() = runBlocking {
        pdfs.put("Scan", "Kabel")
        saveScan("Scan")
        repeat(2) { crashAt("Scan", 1) }

        run()
        assertEquals(ReadingProgress(read = OLDER.size, unread = 1), progress())
    }

    @Test
    fun theProgress_isReportedOnlyWhenItChanges() = runBlocking {
        pdfs.put("Scan", "One", "Two", "Three")
        saveScan("Scan")
        val reported = mutableListOf<ReadingProgress>()
        val observing = launch(Dispatchers.IO) { repository.readingProgress(archive.uri).collect { reported += it } }
        withTimeout(10_000) { while (reported.isEmpty()) delay(10) }
        run()
        withTimeout(10_000) { while (reported.last().unread > 0) delay(10) }
        observing.cancelAndJoin()

        assertEquals(ReadingProgress(read = 0, unread = 6), reported.first())
        assertEquals(ReadingProgress(read = 6, unread = 0), reported.last())
        assertTrue("Repeated: $reported", reported.zipWithNext().none { (one, next) -> one == next })
    }

    private suspend fun progress() = repository.readingProgress(archive.uri).first()

    /** Whether the run has left nothing to do. */
    private suspend fun run(isOnFreeNetwork: Boolean = true) = result(isOnFreeNetwork) == ReadingResult.Done

    private suspend fun result(isOnFreeNetwork: Boolean = true) =
        DocumentReader(app, pdfs, { isOutOfTime }, { freeSpace }) { now++ }.run(isOnFreeNetwork)

    /**
     * The app ends without an exception when this page is about to be read, or the PDF to be opened if
     * [number] is 0. The run gets no chance to store anything.
     */
    private suspend fun crashAt(title: String, number: Int) {
        val hasReached = CompletableDeferred<Unit>()
        pdfs.beforeReading = { current, page ->
            if (current == title && page == number) {
                hasReached.complete(Unit)
                awaitCancellation()
            }
        }
        CoroutineScope(Dispatchers.IO).launch { run() }
        withTimeout(10_000) { hasReached.await() }
        forgetRun()
        pdfs.beforeReading = { _, _ -> }
        pdfs.read.clear()
    }

    /** As in a new process. The lock was held by the run. */
    private fun forgetRun() {
        val lock = DocumentReader::class.java.getDeclaredField("oneAtATime").apply { isAccessible = true }
        (lock.get(null) as Mutex).unlock()
    }

    /** Whether nothing is left to do after another run, which confirms what this one has found to be unreadable. */
    private suspend fun runAndConfirm(): Boolean {
        now = (result() as ReadingResult.Waiting).until
        return run()
    }

    /** One run, and then nothing until the next one is due. */
    private suspend fun runAsPlanned() {
        when (val result = result()) {
            is ReadingResult.Waiting -> now = maxOf(now, result.until)
            is ReadingResult.Failed -> now += 5 * MINUTE
            else -> throw AssertionError("$result")
        }
    }

    /** As [crashAt], while the first PDF is being copied. Its thread waits for good. */
    private suspend fun crashWhileCopying() {
        val hasReached = CompletableDeferred<Unit>()
        archive.storage.onRead = {
            hasReached.complete(Unit)
            CountDownLatch(1).await()
        }
        CoroutineScope(Dispatchers.IO).launch { run() }
        withTimeout(10_000) { hasReached.await() }
        forgetRun()
        archive.storage.onRead = {}
    }

    private suspend fun copiesOfAFailedRun(): Int {
        var copies = 0
        archive.storage.onRead = { copies++ }
        assertEquals(ReadingResult.Failed(hasRead = false), result())
        return copies
    }

    /**
     * Runs until the page with this [number] is about to be read, and is stopped by Android [after] so
     * many milliseconds there.
     */
    private suspend fun stopAt(title: String, number: Int, after: Long = 0) = coroutineScope {
        val hasReached = CompletableDeferred<Unit>()
        pdfs.beforeReading = { current, page ->
            if (current == title && page == number) {
                hasReached.complete(Unit)
                awaitCancellation()
            }
        }
        val run = launch { run() }
        withTimeout(10_000) { hasReached.await() }
        now += after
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
        override suspend fun schedule(allowsMobileData: Boolean, keepsNextTry: Boolean) = Unit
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
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
