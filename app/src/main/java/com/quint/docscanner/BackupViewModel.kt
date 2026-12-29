package com.quint.docscanner

import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quint.docscanner.backup.BackupActivity
import com.quint.docscanner.backup.BackupControl
import com.quint.docscanner.backup.BackupStatus
import com.quint.docscanner.backup.OtherBackup
import com.quint.docscanner.backup.OutstandingChange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

data class BackupUiState(
    /** Null without a backup location. */
    val status: BackupStatus? = null,
    val activity: BackupActivity? = null,
    /** While a chosen location is being checked, which can take a while over a network. */
    val isChecking: Boolean = false,
    val canChoose: Boolean = false,
    /** The backup in the folder that the user has just chosen, until they decide about it. */
    val otherBackup: OtherBackup? = null,
    /** When the user last opened the app. */
    val openedAt: Long = System.currentTimeMillis()
) {
    val isStalled: Boolean get() = status?.isStalled(openedAt) == true
}

class BackupViewModel(
    private val backup: BackupControl,
    private val showMessage: (UiText) -> Unit,
    /** Called when a run has restored documents, or when it was interrupted and may have. */
    private val onRestored: () -> Unit = {},
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) : ViewModel() {
    var uiState by mutableStateOf(BackupUiState())
        private set

    init {
        viewModelScope.launch {
            backup.activity
                .catch { error -> Log.w(TAG, "Could not read what the backup is doing", error) }
                .collect {
                    val hasStopped = uiState.activity is BackupActivity.Running && it !is BackupActivity.Running
                    uiState = uiState.copy(activity = it)
                    if (hasStopped && uiState.status?.isRestoring == true) onRestored()
                }
        }
        viewModelScope.launch {
            var known = emptySet<OutstandingChange>()
            backup.status
                .catch { error -> Log.w(TAG, "Could not read the backup's state", error) }
                .collect { status ->
                    val wasRestoring = uiState.status?.isRestoring == true
                    uiState = uiState.copy(status = status)
                    if (wasRestoring && status?.isRestoring != true) onRestored()
                    // Covers every change, whether made in the app or noticed when loading the archive.
                    // What only disappears has been backed up by a run.
                    val outstanding = status?.outstanding.orEmpty()
                    if (!known.containsAll(outstanding)) tryTo("start the backup") { backup.scheduleRun() }
                    // Stays after scheduleRun(): tests take the noted time as the sign that the run is planned.
                    if (status != null && (status.waitingDocuments > 0) != (status.waitingSince != null)) {
                        tryTo("note since when documents wait") { backup.noteWaiting() }
                    }
                    known = outstanding
                }
        }
    }

    fun appOpened() {
        uiState = uiState.copy(openedAt = currentTimeMillis())
        viewModelScope.launch { tryTo("start the backup again") { backup.retryNow() } }
    }

    /** For what the user has not asked for. It must neither end the app nor stop watching the state. */
    private suspend fun tryTo(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not $what", error)
        }
    }

    fun chooseLocation(uri: Uri) = check {
        val otherBackup = backup.chooseLocation(uri)
        uiState = uiState.copy(otherBackup = otherBackup)
        if (otherBackup == null) showMessage(UiText(R.string.backup_location_set))
    }

    fun restoreOtherBackup() {
        val otherBackup = uiState.otherBackup ?: return
        uiState = uiState.copy(otherBackup = null)
        check {
            backup.restore(otherBackup)
            showMessage(UiText(R.string.backup_restore_started))
        }
    }

    fun declineRestore() {
        val uri = uiState.otherBackup?.uri ?: return
        uiState = uiState.copy(otherBackup = null)
        viewModelScope.launch { tryTo("give back the access") { backup.declineRestore(uri) } }
    }

    fun forgetMissingDocuments() = change(R.string.failed_change_backup) { backup.forgetMissingDocuments() }

    fun skipFailedDocuments(paths: List<String>) = change(R.string.failed_change_backup) {
        backup.skipFailedDocuments(paths)
    }

    private fun check(block: suspend () -> Unit) {
        if (uiState.isChecking) return
        uiState = uiState.copy(isChecking = true)
        change(R.string.failed_choose_backup) {
            try {
                block()
            } finally {
                uiState = uiState.copy(isChecking = false)
            }
        }
    }

    fun removeLocation() = change(R.string.failed_change_backup, R.string.backup_location_removed) {
        backup.removeLocation()
    }

    fun backUpNow() = change(R.string.failed_start_backup) { backup.backUpNow() }

    fun allowMobileData(allowed: Boolean) = change(R.string.failed_change_backup) {
        backup.allowMobileData(allowed)
    }

    private fun change(@StringRes whatFailed: Int, @StringRes done: Int? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                if (done != null) showMessage(UiText(done))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                showMessage(failureText(whatFailed, error))
            }
        }
    }

    class Factory(
        private val backup: BackupControl,
        private val showMessage: (UiText) -> Unit,
        private val onRestored: () -> Unit
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            BackupViewModel(backup, showMessage, onRestored) as T
    }

    private companion object {
        const val TAG = "BackupViewModel"
    }
}
