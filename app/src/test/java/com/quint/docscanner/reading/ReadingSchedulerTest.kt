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
import com.quint.docscanner.data.ArchiveRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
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

    @Before
    fun openArchive() = runBlocking {
        forgetProcessSingletons()
        archive = SampleArchive(temporaryFolder.root)
        ArchiveRepository(app).selectArchiveRoot(archive.uri)
        val configuration = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(ReaderForWorkers(pdfs))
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
        val ON_PHONE: Uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AArchive")
    }
}
