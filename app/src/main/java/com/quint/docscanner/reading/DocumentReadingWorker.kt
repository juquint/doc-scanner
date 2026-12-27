package com.quint.docscanner.reading

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

class DocumentReadingWorker(
    context: Context,
    parameters: WorkerParameters,
    private val pdfs: PdfTextReader,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) : CoroutineWorker(context, parameters) {
    /** The one that Android uses. */
    constructor(context: Context, parameters: WorkerParameters) : this(context, parameters, MlKitPdfTextReader())

    /**
     * Plans the next run itself instead of asking for a retry: Android would wait longer after each
     * run it has stopped, up to 5 hours, and a run queued behind this one would wait too.
     */
    override suspend fun doWork(): Result {
        val isOnFreeNetwork = inputData.getBoolean(IS_ON_FREE_NETWORK, false)
        val reader = DocumentReader(
            applicationContext,
            pdfs,
            wasOutOfTime = { stopReason == WorkInfo.STOP_REASON_TIMEOUT || stopReason == WorkInfo.STOP_REASON_QUOTA },
            currentTimeMillis = currentTimeMillis
        )
        return try {
            planNext(reader.run(isOnFreeNetwork), isOnFreeNetwork)
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // The database, for example. Only the type, because WorkManager would log the message.
            Log.w(TAG, "A run has failed: ${error.javaClass.simpleName}")
            Result.retry()
        }
    }

    private suspend fun planNext(result: ReadingResult, isOnFreeNetwork: Boolean) {
        val scheduler = WorkManagerReadingScheduler(applicationContext)
        when (result) {
            ReadingResult.Done -> Unit
            ReadingResult.OutOfTime -> scheduler.scheduleNext(isOnFreeNetwork, delayMillis = 0)
            is ReadingResult.Failed -> {
                val failedRuns = if (result.hasRead) 0 else inputData.getInt(FAILED_RUNS, 0)
                val minutes = (FIRST_RETRY_MINUTES shl failedRuns.coerceAtMost(MAX_DOUBLINGS))
                    .coerceAtMost(LAST_RETRY_MINUTES)
                scheduler.scheduleNext(isOnFreeNetwork, TimeUnit.MINUTES.toMillis(minutes), failedRuns + 1)
            }
            is ReadingResult.Waiting ->
                scheduler.scheduleNext(isOnFreeNetwork, (result.until - currentTimeMillis()).coerceAtLeast(1))
        }
    }

    companion object {
        /** Whether Android starts the run only on a network without a data limit. */
        const val IS_ON_FREE_NETWORK = "isOnFreeNetwork"

        /** How many runs in a row before this one have failed without reading anything. */
        const val FAILED_RUNS = "failedRuns"

        private const val TAG = "DocumentReadingWorker"
        private const val FIRST_RETRY_MINUTES = 5L
        private const val LAST_RETRY_MINUTES = 60L
        private const val MAX_DOUBLINGS = 4
    }
}

/** Whether this archive is on the phone's own storage. Anything else may cost mobile data. */
internal val Uri.isOnPhone get() = authority == "com.android.externalstorage.documents"

fun interface ReadingScheduler {
    /**
     * Makes sure that a run begins after this, or goes on, which reads all documents of [archive] that
     * are waiting for it now. A run that is already reading them is not disturbed.
     */
    suspend fun schedule(archive: Uri)
}

/** Android keeps the work when the app is closed or the phone restarts. It has nothing to do with the backup. */
class WorkManagerReadingScheduler(private val context: Context) : ReadingScheduler {
    override suspend fun schedule(archive: Uri) = planning.withLock {
        val network = if (archive.isOnPhone) NetworkType.NOT_REQUIRED else NetworkType.UNMETERED
        val work = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NAME).first()
            .filterNot { it.state.isFinished }
        val policy = when {
            // Left over from another archive.
            work.any { it.constraints.requiredNetworkType != network } -> ExistingWorkPolicy.REPLACE
            // One that waits for its next try after a failure would keep a new scan waiting too. If it
            // is planned already, the run before it has nothing left to do.
            work.any { it.initialDelayMillis > 0 && it.state != WorkInfo.State.RUNNING } -> ExistingWorkPolicy.REPLACE
            // It may have looked for documents for the last time already.
            work.any { it.state == WorkInfo.State.RUNNING } ->
                if (work.any { it.state == WorkInfo.State.BLOCKED }) return@withLock else ExistingWorkPolicy.APPEND_OR_REPLACE
            work.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } -> return@withLock
            // It was stopped.
            else -> ExistingWorkPolicy.REPLACE
        }
        enqueue(policy, network)
    }

    /** Called by a run that is about to end. Another one that follows it anyway is enough. */
    suspend fun scheduleNext(isOnFreeNetwork: Boolean, delayMillis: Long, failedRuns: Int = 0) = planning.withLock {
        val work = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(NAME).first()
        if (work.any { it.state == WorkInfo.State.BLOCKED }) return@withLock
        val network = if (isOnFreeNetwork) NetworkType.UNMETERED else NetworkType.NOT_REQUIRED
        enqueue(ExistingWorkPolicy.APPEND_OR_REPLACE, network, delayMillis, failedRuns)
    }

    private suspend fun enqueue(
        policy: ExistingWorkPolicy,
        network: NetworkType,
        delayMillis: Long = 0,
        failedRuns: Int = 0
    ) {
        val request = OneTimeWorkRequestBuilder<DocumentReadingWorker>()
            .setConstraints(
                Constraints.Builder().setRequiresBatteryNotLow(true).setRequiredNetworkType(network).build()
            )
            .setInputData(
                workDataOf(
                    DocumentReadingWorker.IS_ON_FREE_NETWORK to (network == NetworkType.UNMETERED),
                    DocumentReadingWorker.FAILED_RUNS to failedRuns
                )
            )
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            // Only for a run that Android has stopped, which is no failure. It counts from when the run
            // was planned.
            .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
            .build()
        // Until it is stored. The archive is loaded right after a scan was saved, and would not see it.
        WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request).await()
    }

    companion object {
        const val NAME = "reading"

        /** Held while looking at the planned work and adding to it, which belong together. */
        private val planning = Mutex()
    }
}
