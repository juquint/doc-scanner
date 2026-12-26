package com.quint.docscanner

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.quint.docscanner.backup.BackupActivity
import com.quint.docscanner.backup.BackupControl
import com.quint.docscanner.backup.BackupStatus
import com.quint.docscanner.backup.OtherBackup
import com.quint.docscanner.backup.OutstandingChange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class BackupViewModelTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val control = FakeControl()
    private var now = 1_000L
    private var reloads = 0

    @Test
    fun waitingDocuments_areNotedOnceAndWhenTheyAreGone() = runTest {
        BackupViewModel(control, {}, { reloads++ }) { now }
        advanceUntilIdle()
        assertEquals(0, control.notes)

        control.status.value = status(waiting = 1, since = null)
        advanceUntilIdle()
        assertEquals(1, control.notes)
        control.status.value = status(waiting = 2, since = 1_000)
        advanceUntilIdle()
        assertEquals(1, control.notes)
        control.status.value = status(waiting = 0, since = 1_000)
        advanceUntilIdle()
        assertEquals(2, control.notes)
    }

    @Test
    fun aFailureInTheBackground_doesNotStopTheAppFromWatching() = runTest {
        control.fails = true
        val viewModel = BackupViewModel(control, {}, { reloads++ }) { now }
        control.status.value = status(waiting = 1, since = null)
        advanceUntilIdle()
        control.status.value = status(waiting = 2, since = null)
        advanceUntilIdle()
        viewModel.appOpened()
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.status?.waitingDocuments)
    }

    @Test
    fun theNotice_appearsWhenTheUserReturnsAfter7Days() = runTest {
        val viewModel = BackupViewModel(control, {}, { reloads++ }) { now }
        viewModel.appOpened()
        advanceUntilIdle()
        control.status.value = status(waiting = 1, since = 1_000)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.isStalled)

        now += 7 * 24 * 60 * 60 * 1_000L
        viewModel.appOpened()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.isStalled)
    }

    @Test
    fun anotherPhonesBackup_isOfferedUntilTheUserDecides() = runTest {
        val viewModel = BackupViewModel(control, {}, { reloads++ }) { now }
        val uri = Uri.parse("content://nas/tree/backup")
        viewModel.chooseLocation(uri)
        advanceUntilIdle()
        assertEquals(OtherBackup(uri, 5, ARCHIVE), viewModel.uiState.otherBackup)
        assertFalse(viewModel.uiState.isChecking)

        viewModel.declineRestore()
        advanceUntilIdle()
        assertEquals(null, viewModel.uiState.otherBackup)
        assertEquals(uri, control.declined)

        viewModel.chooseLocation(uri)
        advanceUntilIdle()
        viewModel.restoreOtherBackup()
        advanceUntilIdle()
        assertEquals(OtherBackup(uri, 5, ARCHIVE), control.restored)
        assertEquals(null, viewModel.uiState.otherBackup)
    }

    @Test
    fun theDocuments_areReloadedWhenARestoreEndsOrIsInterrupted() = runTest {
        BackupViewModel(control, {}, { reloads++ }) { now }
        control.status.value = status(waiting = 0, since = null).copy(isRestoring = true)
        control.activity.value = BackupActivity.Running(1, 2)
        advanceUntilIdle()
        assertEquals(0, reloads)

        control.activity.value = BackupActivity.Waiting(0)
        advanceUntilIdle()
        assertEquals(1, reloads)

        control.status.value = status(waiting = 0, since = null)
        advanceUntilIdle()
        assertEquals(2, reloads)
    }

    private fun status(waiting: Int, since: Long?) = BackupStatus(
        locationName = "NAS",
        allowsMobileData = false,
        lastSuccessAt = null,
        problem = null,
        problemDetail = null,
        outstanding = (1L..waiting).map { OutstandingChange.Document(it, 1) }.toSet(),
        waitingSince = since,
        hasLeftovers = false
    )

    private class FakeControl : BackupControl {
        override val status = MutableStateFlow<BackupStatus?>(null)
        override val activity = MutableStateFlow<BackupActivity?>(null)
        var fails = false
        var notes = 0
        var declined: Uri? = null
        var restored: OtherBackup? = null

        override suspend fun chooseLocation(uri: Uri): OtherBackup? = OtherBackup(uri, 5, ARCHIVE)

        override suspend fun restore(backup: OtherBackup) {
            restored = backup
        }

        override suspend fun declineRestore(uri: Uri) {
            declined = uri
        }

        override suspend fun forgetMissingDocuments() = Unit
        override suspend fun skipFailedDocuments(paths: List<String>) = Unit
        override suspend fun removeLocation() = Unit
        override suspend fun allowMobileData(allowed: Boolean) = Unit
        override suspend fun scheduleRun() = check(!fails)
        override suspend fun retryNow() = check(!fails)
        override suspend fun backUpNow() = Unit
        override suspend fun noteWaiting() {
            check(!fails)
            notes++
        }
    }

    private companion object {
        val ARCHIVE: Uri = Uri.parse("content://phone/tree/archive")
    }
}
