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
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class BackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (BackupRunner(applicationContext).run()) Result.success() else Result.retry()
}

interface BackupScheduler {
    /** Starts a run as soon as the network allows, instead of waiting for the next try after a failure. */
    suspend fun schedule(allowsMobileData: Boolean)

    /** Like [schedule], but also replaces a run that waits for another network or has already started. */
    suspend fun restart(allowsMobileData: Boolean)

    fun cancel()
}

/** Android keeps the work when the app is closed or the phone restarts. */
class WorkManagerBackupScheduler(context: Context) : BackupScheduler {
    private val workManager = WorkManager.getInstance(context)

    override suspend fun schedule(allowsMobileData: Boolean) {
        val work = workManager.getWorkInfosForUniqueWorkFlow(NAME).first().filterNot { it.state.isFinished }
        when {
            // Left over from another archive, which has a setting of its own.
            work.any { it.constraints.requiredNetworkType != networkFor(allowsMobileData) } ->
                enqueue(allowsMobileData, ExistingWorkPolicy.REPLACE)
            // A run that has not started yet will see the latest change. One that is running may not.
            work.any { it.state == WorkInfo.State.RUNNING } ->
                if (work.none { it.state == WorkInfo.State.BLOCKED }) {
                    enqueue(allowsMobileData, ExistingWorkPolicy.APPEND_OR_REPLACE)
                }
            work.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } -> Unit
            else -> enqueue(allowsMobileData, ExistingWorkPolicy.REPLACE)
        }
    }

    override suspend fun restart(allowsMobileData: Boolean) = enqueue(allowsMobileData, ExistingWorkPolicy.REPLACE)

    override fun cancel() {
        workManager.cancelUniqueWork(NAME)
    }

    private fun enqueue(allowsMobileData: Boolean, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(networkFor(allowsMobileData)).build())
            // Linear, because an unreachable location is often back when the user comes home.
            .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniqueWork(NAME, policy, request)
    }

    /** Wi-Fi with a data limit, such as another phone's hotspot, counts as mobile data. */
    private fun networkFor(allowsMobileData: Boolean) =
        if (allowsMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED

    companion object {
        const val NAME = "backup"
        private const val RETRY_MINUTES = 15L
    }
}
