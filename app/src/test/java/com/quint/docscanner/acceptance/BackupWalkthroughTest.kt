package com.quint.docscanner.acceptance

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.quint.docscanner.R
import com.quint.docscanner.backup.WorkManagerBackupScheduler
import com.quint.docscanner.data.ArchiveDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Setting up a backup and seeing changes arrive there without doing anything. */
@RunWith(AndroidJUnit4::class)
class BackupWalkthroughTest {
    @get:Rule
    val app = AcceptanceRule()

    @Test
    fun aChosenLocation_receivesTheArchiveAndLaterScans() {
        app.openSampleArchive()
        openSettings()
        app.compose.onNodeWithText(app.text(R.string.backup_choose)).performScrollTo().assertIsEnabled()
        app.screenshot("backup-none")

        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        app.waitForText("Last successful backup: none yet")
        assertEquals(NetworkType.UNMETERED, waitingRun().constraints.requiredNetworkType)
        app.waitForText(app.text(R.string.backup_waits_for_wifi))
        app.screenshot("backup-waiting")

        connect()
        app.waitForText("No documents waiting")
        assertEquals(5, app.backupLocation.files().size)
        app.compose.waitForIdle()
        app.screenshot("backup-done")

        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        app.finishScan()
        app.compose.onNodeWithText("PDF name").performTextReplacement("Letter")
        app.compose.onNodeWithText("Save").performClick()
        app.waitForText("Document saved as Letter.pdf")
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED } }

        // The run needs no activity, as when the app is closed.
        app.compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        connect()
        waitUntil { app.backupLocation.file("Insurance/Letter.pdf").exists() }
    }

    @Test
    fun anUnreachableLocation_isShownAndTriedAgain() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        app.backupLocation.storage.isUnreachable = true
        connect()
        app.waitForText(app.text(R.string.backup_problem_not_reachable))
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodes(hasText("Next try from ", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        app.compose.onAllNodes(hasText("Technical cause: ", substring = true)).assertCountEquals(1)
        app.screenshot("backup-unreachable")
        waitUntil { waitingRun().runAttemptCount == 1 }
        assertTrue(app.backupLocation.files().isEmpty())

        // Leaving the app and coming back starts a fresh run at once.
        app.compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        app.compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitUntil { waitingRun().runAttemptCount == 0 }

        app.backupLocation.storage.isUnreachable = false
        connect()
        app.waitForText("No documents waiting")
        assertEquals(5, app.backupLocation.files().size)
    }

    @Test
    fun aDocumentDeletedInTheApp_goesToTheTrashOfTheBackup() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        connect()
        app.waitForText("No documents waiting")
        waitUntil { runs().all { it.state.isFinished } }
        assertTrue(runs(WorkManagerBackupScheduler.CLEANUP_NAME).isEmpty())
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()

        app.compose.onNodeWithContentDescription(app.text(R.string.document_options, "Car policy.pdf")).performClick()
        app.compose.onNodeWithText(app.text(R.string.delete)).performClick()
        app.waitForText(app.text(R.string.delete_title))
        app.compose.onNode(hasText(app.text(R.string.delete)) and hasAnyAncestor(isDialog())).performClick()
        app.waitForText(app.text(R.string.document_deleted))
        connect()

        waitUntil { app.backupLocation.file("docscanner-trash/Car policy.pdf").exists() }
        waitUntil { runs().all { it.state.isFinished } }
        assertTrue(!app.backupLocation.file("Insurance/Car policy.pdf").exists())
        // Planned even if the app is never opened again.
        val daysLeft = (runs(WorkManagerBackupScheduler.CLEANUP_NAME).single().nextScheduleTimeMillis -
            System.currentTimeMillis()) / (24 * 60 * 60 * 1_000.0)
        assertEquals(30.0, daysLeft, 0.1)
    }

    @Test
    fun aBackupThatHasNotWorkedFor7Days_isNoticedInTheDocuments() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        app.backupLocation.storage.isUnreachable = true
        connect()
        app.waitForText(app.text(R.string.backup_problem_not_reachable))
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        app.compose.onNodeWithText(app.text(R.string.backup_stalled_title, 7)).assertDoesNotExist()

        val dao = ArchiveDatabase.getInstance(RuntimeEnvironment.getApplication()).backupDao()
        runBlocking {
            dao.putLocation(dao.allLocations().single().copy(waitingSince = System.currentTimeMillis() - 8 * 24 * 60 * 60 * 1_000L))
        }
        app.waitForText(app.text(R.string.backup_stalled_title, 7))
        app.screenshot("backup-stalled")

        app.compose.onNodeWithText(app.text(R.string.backup_stalled_action)).performClick()
        app.waitForText(app.text(R.string.backup_now))
    }

    @Test
    fun aRun_showsWhichDocumentItIsAt() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        val gate = CountDownLatch(1)
        // The data file and two PDFs.
        val isUploading = CountDownLatch(3)
        app.backupLocation.storage.onWrite = {
            isUploading.countDown()
            if (isUploading.count == 0L) gate.await(30, TimeUnit.SECONDS)
        }
        connect()

        app.waitForText("Backup is running: document 2 of 5")
        app.compose.onNodeWithText(app.text(R.string.backup_now)).assertIsNotEnabled()
        app.screenshot("backup-running")

        gate.countDown()
        app.waitForText("No documents waiting")
        waitUntil { runs().all { it.state.isFinished } }
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodes(hasText("Backup is running", substring = true)).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun backUpNow_startsAFailedRunAtOnce_andLooksAtEveryFile() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        app.backupLocation.storage.isUnreachable = true
        connect()
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 1 } }
        app.backupLocation.storage.isUnreachable = false

        tapBackUpNow()
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } }
        connect()
        app.waitForText("No documents waiting")
        waitUntil { runs().all { it.state.isFinished } }
        app.screenshot("backup-now")

        // Nothing waits, but a copy has been deleted on the PC.
        app.backupLocation.file("Taxes/Tax return 2024.pdf").delete()
        tapBackUpNow()
        connect()
        waitUntil { app.backupLocation.file("Taxes/Tax return 2024.pdf").exists() }
    }

    @Test
    fun backUpNow_alsoWorksWithAnotherRunQueuedBehindTheFailedOne() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        holdUpRun()
        val scheduler = WorkManagerBackupScheduler(RuntimeEnvironment.getApplication())
        // A run that is going on is left alone.
        val running = runs().single { it.state == WorkInfo.State.RUNNING }.id
        runBlocking { scheduler.retry(allowsMobileData = false) }
        assertEquals(listOf(running), runs().filterNot { it.state.isFinished }.map { it.id })
        // Something new comes in, and then the connection breaks.
        runBlocking { scheduler.schedule(allowsMobileData = false) }
        app.backupLocation.storage.isUnreachable = true
        letRunContinue()
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 1 } }
        assertTrue(runs().any { it.state == WorkInfo.State.BLOCKED })
        app.backupLocation.storage.isUnreachable = false

        tapBackUpNow()

        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } }
        connect()
        app.waitForText("No documents waiting")
    }

    /** Starts the waiting run and stops it at its first look at the location. */
    private fun holdUpRun() {
        app.backupLocation.storage.apply {
            isListingWaiting = false
            listingGate = CountDownLatch(1)
            slowFolder = SampleArchiveProvider.ROOT_ID
        }
        connect()
        waitUntil { app.backupLocation.storage.isListingWaiting }
    }

    private fun letRunContinue() = app.backupLocation.storage.run {
        slowFolder = null
        listingGate.countDown()
    }

    private fun tapBackUpNow() {
        // The screen learns a little later than WorkManager that no run is going on.
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodes(hasText(app.text(R.string.backup_now)) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        app.compose.onNodeWithText(app.text(R.string.backup_now)).performScrollTo().performClick()
    }

    @Test
    fun aChangeDuringARun_startsAnotherOne() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        holdUpRun()

        val scheduler = WorkManagerBackupScheduler(RuntimeEnvironment.getApplication())
        runBlocking { scheduler.schedule(allowsMobileData = false) }

        assertEquals(setOf(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED), runs().map { it.state }.toSet())
        letRunContinue()
        waitUntil { runs().none { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.BLOCKED } }
    }

    @Test
    fun aRunQueuedForAnotherArchive_doesNotKeepItsNetwork() {
        val scheduler = WorkManagerBackupScheduler(RuntimeEnvironment.getApplication())
        runBlocking {
            scheduler.schedule(allowsMobileData = true)
            scheduler.schedule(allowsMobileData = false)
        }
        assertEquals(
            listOf(NetworkType.UNMETERED),
            runs().filterNot { it.state.isFinished }.map { it.constraints.requiredNetworkType }
        )
    }

    @Test
    fun theArchiveItself_isRefusedAsLocation() {
        app.openSampleArchive()
        openSettings()

        app.pickDirectory(R.string.backup_choose, app.archive.uri)

        app.waitForText("Could not use this backup location: " + app.text(R.string.cause_backup_overlaps_archive))
        app.screenshot("backup-refused")
        app.compose.onNodeWithText(app.text(R.string.backup_choose)).assertExists()
    }

    @Test
    fun mobileDataIsOffUntilAllowed_andTheLocationCanBeRemoved() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")

        val mobileData = app.compose.onNode(hasText(app.text(R.string.backup_mobile_data)))
        mobileData.performScrollTo().assertIsOff().performClick()
        waitUntil { waitingRun().constraints.requiredNetworkType == NetworkType.CONNECTED }
        mobileData.assertIsOn()

        app.compose.onNodeWithText(app.text(R.string.backup_remove)).performScrollTo().performClick()
        app.waitForText(app.text(R.string.backup_remove_title))
        app.screenshot("backup-remove")
        app.compose.onNode(hasText(app.text(R.string.backup_remove)) and hasAnyAncestor(isDialog())).performClick()
        app.waitForText(app.text(R.string.backup_choose))
        assertTrue(runs().all { it.state.isFinished })
    }

    private fun openSettings() {
        app.compose.onNodeWithContentDescription(app.text(R.string.settings)).performClick()
    }

    private fun runs(name: String = WorkManagerBackupScheduler.NAME): List<WorkInfo> =
        WorkManager.getInstance(RuntimeEnvironment.getApplication()).getWorkInfosForUniqueWork(name).get()

    private fun waitingRun(): WorkInfo = runs().first { it.state == WorkInfo.State.ENQUEUED }

    /** Tells Android's scheduler that the network a waiting run needs is there and its delay is over. */
    private fun connect() {
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED } }
        val driver = WorkManagerTestInitHelper.getTestDriver(RuntimeEnvironment.getApplication())!!
        val id = waitingRun().id
        driver.setInitialDelayMet(id)
        driver.setAllConstraintsMet(id)
    }

    private fun waitUntil(condition: () -> Boolean) = app.compose.waitUntil(10_000) {
        // The main thread runs only when asked to.
        app.compose.waitForIdle()
        condition()
    }
}
