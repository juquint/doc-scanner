package com.quint.docscanner.acceptance

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.quint.docscanner.R
import com.quint.docscanner.backup.ArchiveBackup
import com.quint.docscanner.backup.BackupData
import com.quint.docscanner.backup.BackupDocument
import com.quint.docscanner.backup.BackupFolder
import com.quint.docscanner.backup.BackupPage
import com.quint.docscanner.backup.WorkManagerBackupScheduler
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.FolderColor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.LocalDate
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
        waitUntilRunIsPlanned()
        app.waitForText("Last successful backup: none yet")
        assertEquals(NetworkType.UNMETERED, waitingRun().constraints.requiredNetworkType)
        app.waitForText(app.text(R.string.backup_waits_for_wifi))
        app.screenshot("backup-waiting")

        connect()
        app.waitForText("No documents waiting")
        // The run writes the page after that, at first as an unfinished file.
        waitUntil { runs().all { it.state.isFinished } }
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
        waitUntil { runs().all { it.state.isFinished } }
        val shown = app.backupLocation.pageData().getJSONArray("documents")
        assertEquals(
            app.backupLocation.files(),
            (0 until shown.length()).map { shown.getJSONObject(it).getString("path") }.toSet()
        )
        // To look at in a browser, like the screenshots.
        app.backupLocation.file(BackupPage.FILE_NAME).copyTo(File("build/acceptance/${BackupPage.FILE_NAME}"), overwrite = true)
    }

    @Test
    fun anUnreachableLocation_isShownAndTriedAgain() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        waitUntilRunIsPlanned()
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
        // The run writes the page after that, at first as an unfinished file.
        waitUntil { runs().all { it.state.isFinished } }
        assertEquals(5, app.backupLocation.files().size)
    }

    @Test
    fun aDocumentDeletedInTheApp_goesToTheTrashOfTheBackup() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        waitUntilRunIsPlanned()
        connect()
        app.waitForText("No documents waiting")
        waitUntil { runs().all { it.state.isFinished } }
        assertTrue(runs(WorkManagerBackupScheduler.CLEANUP_NAME).isEmpty())
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()

        app.deleteDocument("Car policy")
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

    /** Both are called the same and have the same size, and the copy of the first is open on a PC when it is deleted. */
    @Test
    @Config(qualifiers = "de")
    fun aDeletedDocumentThatIsOpenOnAPc_isKeptApartFromAnotherOneWithItsName_inGerman() {
        val location = app.backupLocation
        app.openSampleArchive()
        app.archive.file("Insurance/Invoice.pdf").writeText("%PDF one")
        app.archive.file("Medical/Invoice.pdf").writeText("%PDF two")
        app.reloadArchive()
        waitUntil { app.documentNames().count { it == "Invoice.pdf" } == 2 }
        openSettings()
        app.pickDirectory(R.string.backup_choose, location.uri)
        app.waitForText("7 Dokumente warten")
        waitUntilRunIsPlanned()
        connect()
        waitUntil { location.file("Insurance/Invoice.pdf").exists() && runs().all { it.state.isFinished } }
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()

        location.storage.undeletable += "Insurance/Invoice.pdf"
        repeat(2) {
            // The menu of the first of those that are left.
            app.compose.onAllNodesWithContentDescription(app.text(R.string.document_options, "Invoice.pdf"))[0]
                .performSemanticsAction(SemanticsActions.OnClick)
            app.compose.onNodeWithText(app.text(R.string.delete)).performClick()
            app.compose.onNode(hasText(app.text(R.string.delete)) and hasClickAction() and hasAnyAncestor(isDialog()))
                .performClick()
            waitUntil { app.documentNames().count { it == "Invoice.pdf" } == 1 - it }
        }
        app.archive.file("Medical/Letter.pdf").writeText("%PDF letter")
        app.reloadArchive()
        waitUntilRunIsPlanned()
        connect()
        // The open copy does not keep the new document waiting.
        waitUntil { location.file("Medical/Letter.pdf").exists() && runs().none { it.state == WorkInfo.State.RUNNING } }
        assertTrue(location.file("Insurance/Invoice.pdf").exists() && !location.file("Medical/Invoice.pdf").exists())
        openSettings()
        app.waitForText(app.text(R.string.backup_problem_trash_failed))
        app.screenshot("backup-trash-open-on-pc-german")

        location.storage.undeletable.clear()
        connect()
        waitUntil { runs().all { it.state.isFinished } }

        assertEquals(
            mapOf("Insurance" to "%PDF one", "Medical" to "%PDF two"),
            location.data().trash.associate { it.folder to location.file(it.path).readText() }
        )
        assertTrue(!location.file("Insurance/Invoice.pdf").exists())
        app.compose.waitForIdle()
        app.compose.onAllNodes(hasText(app.text(R.string.backup_problem_trash_failed))).assertCountEquals(0)
        app.screenshot("backup-trash-closed-on-pc-german")
    }

    @Test
    fun aBackupThatHasNotWorkedFor7Days_isNoticedInTheDocuments() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        waitUntilRunIsPlanned()
        app.backupLocation.storage.isUnreachable = true
        connect()
        app.waitForText(app.text(R.string.backup_problem_not_reachable))
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        app.compose.onNodeWithText(app.text(R.string.backup_stalled_title, 7)).assertDoesNotExist()

        val dao = backupDao()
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
        waitUntilRunIsPlanned()
        val gate = CountDownLatch(1)
        // The data file, the page and two PDFs.
        val isUploading = CountDownLatch(4)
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
        waitUntilRunIsPlanned()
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
        waitUntilRunIsPlanned()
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

    private fun tapBackUpNow(@StringRes button: Int = R.string.backup_now) {
        // The screen learns a little later than WorkManager that no run is going on.
        app.compose.waitUntil(10_000) {
            app.compose.onAllNodes(hasText(app.text(button)) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        app.compose.onNodeWithText(app.text(button)).performScrollTo().performClick()
    }

    @Test
    fun aChangeDuringARun_startsAnotherOne() {
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        waitUntilRunIsPlanned()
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
    fun anotherPhonesBackup_isOfferedAndBroughtIntoTheArchive() {
        putOtherPhonesBackup()
        app.openSampleArchive()
        openSettings()
        app.compose.onNodeWithText(app.text(R.string.backup_can_be_restored)).performScrollTo().assertExists()

        // Declined at first: nothing is set up.
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText(app.text(R.string.backup_restore_title))
        app.compose.onNodeWithText("Documents in the backup: 3").assertExists()
        app.compose.waitForIdle()
        app.screenshot("restore-offer")
        app.compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        app.compose.onNodeWithText(app.text(R.string.backup_choose)).assertExists()
        assertTrue(runs().isEmpty())

        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText(app.text(R.string.backup_restore_title))
        app.compose.onNodeWithText(app.text(R.string.backup_restore)).performClick()
        app.waitForText(app.text(R.string.backup_restore_unfinished))
        waitUntilLocationIsSetUp()
        val gate = CountDownLatch(1)
        val isRestoring = CountDownLatch(2)
        app.archive.storage.onWrite = {
            isRestoring.countDown()
            if (isRestoring.count == 0L) gate.await(30, TimeUnit.SECONDS)
        }
        connect()
        app.waitForText("Restoring: document 2 of 3")
        app.compose.waitForIdle()
        app.screenshot("restore-running")
        gate.countDown()

        app.waitForText(app.text(R.string.backup_restore_missing))
        app.waitForText("No documents waiting")
        app.compose.onNodeWithText("Home/Lost letter.pdf").assertExists()
        waitUntil { runs().none { it.state == WorkInfo.State.RUNNING } }
        app.compose.waitForIdle()
        app.screenshot("restore-done")
        app.compose.onNodeWithText(app.text(R.string.ok)).performScrollTo().performClick()
        waitUntil {
            app.compose.onAllNodes(hasText("Home/Lost letter.pdf")).fetchSemanticsNodes().isEmpty()
        }

        // The list shows the documents without a restart of the app.
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        app.waitForText("Home")
        app.compose.onNodeWithText("Home").performClick()
        app.waitForText("Rental contract")
        app.compose.waitForIdle()
        app.screenshot("restore-documents")
        assertTrue(app.archive.file("Home/Rental contract.pdf").exists())
        // What was on the phone has joined the backup.
        assertTrue(app.backupLocation.file("Taxes/Tax return 2024.pdf").exists())
    }

    @Test
    fun aRestoreHeldUpByOnePdf_canBeFinishedWithoutIt() {
        putOtherPhonesBackup()
        val blocked = "Home/Power bill.pdf"
        app.backupLocation.storage.unreadable += blocked
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText(app.text(R.string.backup_restore_title))
        app.compose.onNodeWithText(app.text(R.string.backup_restore)).performClick()
        app.waitForText(app.text(R.string.backup_restore_unfinished))
        waitUntilLocationIsSetUp()
        connect()

        app.waitForText(blocked)
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 1 } }
        app.waitForText(app.text(R.string.backup_problem_restore_failed))
        // The message about the start covers the button.
        app.compose.mainClock.advanceTimeBy(20_000)
        app.compose.onNodeWithText(app.text(R.string.backup_restore_skip)).performScrollTo()
        app.screenshot("restore-failed")
        app.switchLanguage("de")
        app.compose.onNodeWithText("Ohne sie fortfahren").performScrollTo()
        app.screenshot("de-restore-failed")
        app.compose.onNodeWithText("Ohne sie fortfahren").performClick()
        app.waitForText("Ohne diese Dokumente fortfahren?")
        app.screenshot("de-restore-skip")
        app.compose.onNodeWithText("Abbrechen").performClick()
        app.switchLanguage(null)
        app.compose.onNodeWithText(app.text(R.string.backup_restore_skip)).performScrollTo().performClick()
        app.waitForText(app.text(R.string.backup_restore_skip_title))
        app.compose.onNodeWithText("The date, kind and sender of these documents", substring = true).assertExists()
        app.compose.onNodeWithText("Their PDFs stay in the backup location", substring = true).assertExists()
        app.screenshot("restore-skip")
        app.compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        app.compose.onNodeWithText(blocked).assertExists()

        app.compose.onNodeWithText(app.text(R.string.backup_restore_skip)).performScrollTo().performClick()
        app.compose.onNode(hasText(app.text(R.string.backup_restore_skip)) and hasAnyAncestor(isDialog())).performClick()
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } }
        connect()
        app.waitForText("No documents waiting")
        app.compose.onNodeWithText(blocked).assertDoesNotExist()
        app.compose.waitForIdle()
        app.screenshot("restore-skipped")
        assertTrue(app.backupLocation.file(blocked).exists())
        assertTrue(app.backupLocation.file("Taxes/Tax return 2024.pdf").exists())
    }

    /** The run before is copying to the phone's own backup and needs a while to stop. */
    @Test
    fun aRestoreThatWaitsForTheRunBefore_keepsWhatTheUserDoesMeanwhile() {
        val newLocation = app.otherBackupLocation("Backup of my old phone")
        putOtherPhonesBackup(newLocation)
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText("5 documents waiting")
        waitUntilRunIsPlanned()
        val mobileData = app.compose.onNode(hasText(app.text(R.string.backup_mobile_data)))
        mobileData.performScrollTo().performClick()
        waitUntil { waitingRun().constraints.requiredNetworkType == NetworkType.CONNECTED }
        holdUpRun()
        app.pickDirectory(R.string.backup_change, newLocation.uri)
        app.waitForText(app.text(R.string.backup_restore_title))
        app.compose.onNodeWithText(app.text(R.string.backup_restore)).performClick()
        waitUntil { runs().all { it.state.isFinished } }

        mobileData.performScrollTo().assertIsOn().performClick()
        waitUntil { runBlocking { !backupDao().allLocations().single().allowsMobileData } }
        app.compose.onNodeWithText(app.text(R.string.backup_checking)).assertExists()
        app.screenshot("restore-waits")
        app.compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        app.restartApp()
        openSettings()
        letRunContinue()

        app.waitForText(app.text(R.string.backup_restore_unfinished))
        app.compose.onNodeWithText("Backup of my old phone").assertExists()
        mobileData.performScrollTo().assertIsOff()
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED } }
        assertEquals(NetworkType.UNMETERED, waitingRun().constraints.requiredNetworkType)
        app.screenshot("restore-waited")
        connect()
        app.waitForText("No documents waiting")
        assertTrue(app.archive.file("Home/Rental contract.pdf").exists())
        waitUntil { newLocation.file("Taxes/Tax return 2024.pdf").exists() }
        mobileData.performScrollTo().assertIsOff()
    }

    /** What the run has restored counts as something new, and the app may notice it only afterwards. */
    @Test
    fun whatAFailedRestoreHasBrought_doesNotReplaceItsNextTry() {
        putOtherPhonesBackup()
        app.backupLocation.storage.unreadable += "Home/Power bill.pdf"
        app.openSampleArchive()
        openSettings()
        app.pickDirectory(R.string.backup_choose, app.backupLocation.uri)
        app.waitForText(app.text(R.string.backup_restore_title))
        app.compose.onNodeWithText(app.text(R.string.backup_restore)).performClick()
        app.waitForText(app.text(R.string.backup_restore_unfinished))
        waitUntilLocationIsSetUp()
        connect()
        waitUntil { runs().any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 1 } }
        val nextTry = runs().single { it.runAttemptCount == 1 }.id

        runBlocking { ArchiveBackup(RuntimeEnvironment.getApplication()).scheduleRun() }

        assertEquals(nextTry, waitingRun().id)
        // The user can still start it by hand.
        // The message about the start covers the button.
        app.compose.mainClock.advanceTimeBy(20_000)
        tapBackUpNow(R.string.backup_restore_now)
        waitUntil { waitingRun().runAttemptCount == 0 }
    }

    /** Two documents that the sample archive lacks, and one whose PDF someone has deleted. */
    private fun putOtherPhonesBackup(location: SampleBackupLocation = app.backupLocation) {
        val names = listOf("Rental contract", "Power bill", "Lost letter")
        val documents = names.mapIndexed { index, name ->
            val path = "Home/$name.pdf"
            val pdf = samplePdf(name)
            if (name != "Lost letter") {
                location.file(path).apply { parentFile!!.mkdirs() }.writeBytes(pdf)
            }
            BackupDocument(
                id = index + 1L, folder = "Home", name = "$name.pdf", path = path, size = pdf.size.toLong(),
                documentDate = LocalDate.of(2026, 4, 1 + index), kind = name, sender = "Example Homes",
                addedAt = 1_780_000_000_000, updatedAt = 1_780_000_000_000, fileModifiedAt = null
            )
        }
        val data = BackupData("another phone", listOf(BackupFolder("Home", FolderColor.PURPLE)), documents)
        location.file(BackupData.FILE_NAME).writeText(data.toJson(Instant.EPOCH))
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
        waitUntilRunIsPlanned()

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

    /**
     * Until the app has planned the run for the documents that wait, both times: for the chosen location
     * and for what the screen has counted. It notes since when they wait only after the second. A run
     * that starts earlier can get another one queued behind it, which nothing here would start, or be
     * replaced.
     */
    private fun waitUntilRunIsPlanned() {
        waitUntilLocationIsSetUp()
        val dao = backupDao()
        waitUntil { runBlocking { dao.allLocations().single().waitingSince != null } }
    }

    /** The app plans a run at the end of this, which can be after the screen shows what it has stored. */
    private fun waitUntilLocationIsSetUp() = waitUntil {
        app.compose.onAllNodes(hasText(app.text(R.string.backup_checking))).fetchSemanticsNodes().isEmpty()
    }

    private fun backupDao() = ArchiveDatabase.getInstance(RuntimeEnvironment.getApplication()).backupDao()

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
