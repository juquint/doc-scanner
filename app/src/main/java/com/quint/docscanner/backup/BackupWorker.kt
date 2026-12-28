package com.quint.docscanner.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class BackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val runner = BackupRunner(applicationContext)
        val isDone = try {
            runner.run(runAttemptCount) { number, total -> setProgress(workDataOf(NUMBER to number, TOTAL to total)) }
        } catch (error: CancellationException) {
            // Android can also end a long run by saying that the app has used up its time.
            val tookTooLong = stopReason == WorkInfo.STOP_REASON_TIMEOUT || stopReason == WorkInfo.STOP_REASON_QUOTA
            if (tookTooLong) withContext(NonCancellable) { runner.reportTimeout() }
            throw error
        }
        runner.nextExpiry()?.let { WorkManagerBackupScheduler(applicationContext).scheduleCleanup(it) }
        return if (isDone) Result.success() else Result.retry()
    }

    companion object {
        const val NUMBER = "number"
        const val TOTAL = "total"
    }
}

/** Plans a run when a copy has been in the trash for long enough, even if nothing else has changed. */
class TrashCleanupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        ArchiveBackup(applicationContext).scheduleRun()
        return Result.success()
    }
}

/** What Android is doing with the backup right now. */
sealed interface BackupActivity {
    /**
     * [number] and [total] count the documents that this run restores, and then those that it sends.
     * Both are 0 before the first one of each.
     */
    data class Running(val number: Int, val total: Int) : BackupActivity

    /**
     * Starts when the network allows, but not before [notBefore]. That is in the past unless the last
     * run has failed or could not delete an old copy or save the backup page.
     */
    data class Waiting(val notBefore: Long) : BackupActivity
}

interface BackupScheduler {
    /**
     * Starts a run as soon as the network allows. It does so instead of waiting for the next try after a
     * failure, unless [keepsNextTry].
     */
    suspend fun schedule(allowsMobileData: Boolean, keepsNextTry: Boolean = false)

    /**
     * Starts a run at once if none is planned, or if the planned one waits for its next try after a
     * failure. Leaves any other run alone.
     */
    suspend fun retry(allowsMobileData: Boolean)

    /** Like [schedule], but also replaces a run that waits for another network or has already started. */
    suspend fun restart(allowsMobileData: Boolean)

    fun cancel()

    /** Null while no run is planned. */
    val activity: Flow<BackupActivity?>
}

/** Android keeps the work when the app is closed or the phone restarts. */
class WorkManagerBackupScheduler(context: Context) : BackupScheduler {
    private val workManager = WorkManager.getInstance(context)

    override val activity: Flow<BackupActivity?> = workManager.getWorkInfosForUniqueWorkFlow(NAME).map { work ->
        val running = work.find { it.state == WorkInfo.State.RUNNING }
        val waiting = work.find { it.state == WorkInfo.State.ENQUEUED }
        when {
            running != null -> BackupActivity.Running(
                number = running.progress.getInt(BackupWorker.NUMBER, 0),
                total = running.progress.getInt(BackupWorker.TOTAL, 0)
            )
            waiting != null -> BackupActivity.Waiting(waiting.nextScheduleTimeMillis)
            else -> null
        }
    }.distinctUntilChanged()

    override suspend fun schedule(allowsMobileData: Boolean, keepsNextTry: Boolean) {
        val work = unfinishedWork()
        when {
            // Left over from another archive, which has a setting of its own.
            work.any { it.constraints.requiredNetworkType != networkFor(allowsMobileData) } ->
                enqueue(allowsMobileData, ExistingWorkPolicy.REPLACE)
            // A run that has not started yet will see the latest change. One that is running may not.
            work.any { it.state == WorkInfo.State.RUNNING } ->
                if (work.none { it.state == WorkInfo.State.BLOCKED }) {
                    enqueue(allowsMobileData, ExistingWorkPolicy.APPEND_OR_REPLACE)
                }
            work.any { it.state == WorkInfo.State.ENQUEUED && (it.runAttemptCount == 0 || keepsNextTry) } -> Unit
            else -> enqueue(allowsMobileData, ExistingWorkPolicy.REPLACE)
        }
    }

    override suspend fun retry(allowsMobileData: Boolean) {
        // One that is queued behind a failed run waits as long as that one, and is replaced with it.
        val work = unfinishedWork().filterNot { it.state == WorkInfo.State.BLOCKED }
        if (work.all { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }) restart(allowsMobileData)
    }

    override suspend fun restart(allowsMobileData: Boolean) = enqueue(allowsMobileData, ExistingWorkPolicy.REPLACE)

    /** Replaces the last plan. The run at that time makes the next one. */
    fun scheduleCleanup(at: Long) {
        val delay = maxOf(at - System.currentTimeMillis(), MIN_CLEANUP_DELAY_MILLIS)
        val request = OneTimeWorkRequestBuilder<TrashCleanupWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()
        workManager.enqueueUniqueWork(CLEANUP_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    private suspend fun unfinishedWork(): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWorkFlow(NAME).first().filterNot { it.state.isFinished }

    override fun cancel() {
        workManager.cancelUniqueWork(NAME)
    }

    private fun enqueue(allowsMobileData: Boolean, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(networkFor(allowsMobileData)).build())
            // Soon after a short interruption, and still often enough when the user comes home hours later.
            .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniqueWork(NAME, policy, request)
    }

    /** Wi-Fi with a data limit, such as another phone's hotspot, counts as mobile data. */
    private fun networkFor(allowsMobileData: Boolean) =
        if (allowsMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED

    companion object {
        const val NAME = "backup"
        const val CLEANUP_NAME = "backup-trash"

        /** For a copy that could not be deleted when it was due. */
        private val MIN_CLEANUP_DELAY_MILLIS = TimeUnit.DAYS.toMillis(1)
        private const val RETRY_MINUTES = 5L
    }
}
