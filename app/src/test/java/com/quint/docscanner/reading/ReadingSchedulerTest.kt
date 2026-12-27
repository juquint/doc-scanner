package com.quint.docscanner.reading

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.quint.docscanner.acceptance.ReaderForWorkers
import com.quint.docscanner.acceptance.SampleArchive
import com.quint.docscanner.acceptance.SamplePdfTextReader
import com.quint.docscanner.acceptance.forgetProcessSingletons
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.IOException
import java.util.UUID

/** What is planned with Android when the archive is loaded again or another one is chosen. */
@RunWith(AndroidJUnit4::class)
class ReadingSchedulerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val pdfs = SamplePdfTextReader()
    private val scheduler = WorkManagerReadingScheduler(app)
    private lateinit var archive: SampleArchive

    /** What the runs take for the time. WorkManager has its own clock. */
    private var now = 1_800_000_000_000L

    @Before
    fun openArchive() = runBlocking {
        forgetProcessSingletons()
        archive = SampleArchive(temporaryFolder.root)
        ArchiveRepository(app).selectArchiveRoot(archive.uri)
        val configuration = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(ReaderForWorkers(pdfs) { now })
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, configuration)
    }

    @Test
    fun anArchiveOnThePhone_needsNoNetwork_andAnyOtherOneWithoutADataLimit() = runBlocking {
        scheduler.schedule(ON_PHONE)
        assertEquals(NetworkType.NOT_REQUIRED, unfinished().single().constraints.requiredNetworkType)
        assertTrue(unfinished().single().constraints.requiresBatteryNotLow())

        // The work that waits for the previous archive makes way.
        scheduler.schedule(archive.uri)
        assertEquals(NetworkType.UNMETERED, unfinished().single().constraints.requiredNetworkType)
        assertTrue(unfinished().single().constraints.requiresBatteryNotLow())

        scheduler.schedule(ON_PHONE)
        assertEquals(NetworkType.NOT_REQUIRED, unfinished().single().constraints.requiredNetworkType)
    }

    @Test
    fun aWaitingRun_isLeftAlone() = runBlocking {
        scheduler.schedule(archive.uri)
        val waiting = unfinished().single().id
        scheduler.schedule(archive.uri)
        assertEquals(waiting, unfinished().single().id)
    }

    @Test
    fun aRunningOne_goesOn_andExactlyOneFollowsIt() = runBlocking {
        val (id, page) = startReading()

        repeat(3) { scheduler.schedule(archive.uri) }

        assertEquals(WorkInfo.State.RUNNING, unfinished().single { it.id == id }.state)
        val next = unfinished().single { it.id != id }
        assertEquals(WorkInfo.State.BLOCKED, next.state)
        page.complete(Unit)
        waitUntil { unfinished().singleOrNull()?.state == WorkInfo.State.ENQUEUED }
        assertEquals(next.id, unfinished().single().id)
        assertEquals("Read once", 1, pdfs.read.size)
        driver().setAllConstraintsMet(next.id)
        waitUntil { unfinished().isEmpty() }
    }

    @Test
    fun aRunForThePreviousArchive_endsWhenTheNewOneHasOtherConditions() = runBlocking {
        val (id, _) = startReading()
        scheduler.schedule(ON_PHONE)
        waitUntil { unfinished().none { it.id == id } }
        assertEquals(NetworkType.NOT_REQUIRED, unfinished().single().constraints.requiredNetworkType)
    }

    @Test
    fun aRunThatHasUsedUpItsTime_isFollowedAtOnceByAFreshOne() = runBlocking {
        pdfs.put("Car policypdf", "Kabel", "Router")
        pdfs.beforeReading = { _, number -> if (number == 1) now += 8 * MINUTE }
        val first = runOnce()

        val next = waitForNext(first)
        assertEquals(0, next.initialDelayMillis)
        assertEquals(0, next.runAttemptCount)
        driver().setAllConstraintsMet(next.id)
        waitUntil { unfinished().isEmpty() }
        assertEquals(listOf("Car policypdf" to 1, "Car policypdf" to 2), pdfs.read)
    }

    @Test
    fun whileTheArchiveIsUnreachable_theNextTryComesLater_butWithinAnHour() = runBlocking {
        archive.storage.isUnreachable = true
        var run = runOnce()
        val minutes = List(7) {
            val next = waitForNext(run)
            run = next.id
            startNow(run)
            next.initialDelayMillis / MINUTE
        }
        assertEquals(listOf(5L, 10L, 20L, 40L, 60L, 60L, 60L), minutes)
    }

    @Test
    fun afterARunThatHasReadSomething_theNextTryComesSoonAgain() = runBlocking {
        archive.storage.isUnreachable = true
        val second = waitForNext(runOnce())
        startNow(second.id)
        val third = waitForNext(second.id)
        assertEquals(10 * MINUTE, third.initialDelayMillis)

        // The first document is read, and the connection is lost with the second one.
        archive.storage.isUnreachable = false
        pdfs.put("Home contentspdf", "Kabel")
        pdfs.beforeReading = { _, _ -> archive.storage.isUnreachable = true }
        startNow(third.id)
        assertEquals(5 * MINUTE, waitForNext(third.id).initialDelayMillis)
    }

    @Test
    fun aNewScan_doesNotWaitForTheRetryOfAFailedRun() = runBlocking {
        archive.storage.isUnreachable = true
        val failed = waitForNext(runOnce())
        assertTrue(failed.initialDelayMillis > 0)

        scheduler.schedule(archive.uri)
        val next = unfinished().single()
        assertNotEquals(failed.id, next.id)
        assertEquals(0, next.initialDelayMillis)
    }

    @Test
    fun aNewScanSavedWhileARunIsPlanningItsRetry_doesNotWaitForItEither() = runBlocking {
        val (_, page) = startReading()
        // What the run does as its last step.
        scheduler.scheduleNext(isOnFreeNetwork = true, delayMillis = 60 * MINUTE)
        assertEquals(2, unfinished().size)

        scheduler.schedule(archive.uri)
        page.complete(Unit)
        assertEquals(0, unfinished().single().initialDelayMillis)
    }

    /** Both look at the planned work first, and one must not miss what the other is just adding. */
    @Test
    fun aNewScanSavedInTheSameMomentAsARunPlansItsRetry_doesNotWaitForItEither() = runBlocking {
        repeat(20) {
            val (_, page) = startReading()
            listOf(
                launch(Dispatchers.IO) { scheduler.scheduleNext(isOnFreeNetwork = true, delayMillis = 60 * MINUTE) },
                launch(Dispatchers.IO) { WorkManagerReadingScheduler(app).schedule(archive.uri) }
            ).joinAll()
            val delays = unfinished().map { it.initialDelayMillis }
            // Before its page is read, so that the next round has it too.
            WorkManager.getInstance(app).cancelUniqueWork(WorkManagerReadingScheduler.NAME).result.get()
            page.cancel()
            assertEquals("Round $it", 0, delays.max())
        }
    }

    @Test
    fun aRunQueuedBehindOneThatFails_startsWithoutWaitingForItsRetry() = runBlocking {
        val (id, page) = startReading()
        scheduler.schedule(archive.uri)
        val queued = unfinished().single { it.id != id }
        archive.storage.isUnreachable = true
        page.complete(Unit)

        val next = waitForNext(id)
        assertEquals(queued.id, next.id)
        assertEquals(0, next.initialDelayMillis)
    }

    @Test
    fun ifOnlyHeldBackDocumentsAreLeft_theNextRunIsPlannedForWhenTheyAreDue() = runBlocking {
        pdfs.put("Car policypdf", "Kabel")
        pdfs.beforeReading = { _, _ -> throw IOException() }
        val retry = waitForNext(runOnce())
        startNow(retry.id)

        assertEquals(24 * 60 * MINUTE, waitForNext(retry.id).initialDelayMillis)
    }

    @Test
    fun aRunThatFailsUnexpectedly_isNotTheLastOne() = runBlocking {
        ArchiveDatabase.getInstance(app).openHelper.writableDatabase.execSQL("DROP TABLE document_reading")
        val id = runOnce()
        waitUntil { unfinished().singleOrNull()?.let { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 1 } == true }
        assertEquals(id, unfinished().single().id)
    }

    /** Lets a new run start and returns its id. */
    private suspend fun runOnce(): UUID {
        scheduler.schedule(archive.uri)
        return unfinished().single().id.also { driver().setAllConstraintsMet(it) }
    }

    private fun startNow(id: UUID) {
        driver().setInitialDelayMet(id)
        driver().setAllConstraintsMet(id)
    }

    /** Waits until this run has ended and returns the one that it leaves behind. */
    private suspend fun waitForNext(id: UUID): WorkInfo {
        waitUntil { unfinished().singleOrNull()?.let { it.id != id && it.state == WorkInfo.State.ENQUEUED } == true }
        return unfinished().single()
    }

    /** Returns the run and what its first page waits for. */
    private suspend fun startReading(): Pair<UUID, CompletableDeferred<Unit>> {
        pdfs.put("Car policypdf", "Kabel")
        val hasBegun = CompletableDeferred<Unit>()
        val page = CompletableDeferred<Unit>()
        pdfs.beforeReading = { _, _ ->
            hasBegun.complete(Unit)
            page.await()
        }
        scheduler.schedule(archive.uri)
        val id = unfinished().single().id
        driver().setAllConstraintsMet(id)
        withTimeout(10_000) { hasBegun.await() }
        return id to page
    }

    private fun driver() = WorkManagerTestInitHelper.getTestDriver(app)!!

    private fun unfinished(): List<WorkInfo> = WorkManager.getInstance(app)
        .getWorkInfosForUniqueWork(WorkManagerReadingScheduler.NAME).get().filterNot { it.state.isFinished }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(20)
    }

    private companion object {
        const val MINUTE = 60_000L
        val ON_PHONE: Uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AArchive")
    }
}
