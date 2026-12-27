package com.quint.docscanner.reading

import android.content.Context
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class DocumentReadingWorker(
    context: Context,
    parameters: WorkerParameters,
    private val pdfs: PdfTextReader
) : CoroutineWorker(context, parameters) {
    /** The one that Android uses. */
    constructor(context: Context, parameters: WorkerParameters) : this(context, parameters, MlKitPdfTextReader())

    override suspend fun doWork(): Result =
        if (DocumentReader(applicationContext, pdfs).run(inputData.getBoolean(IS_ON_FREE_NETWORK, false))) {
            Result.success()
        } else {
            Result.retry()
        }

    companion object {
        /** Whether Android starts the run only on a network without a data limit. */
        const val IS_ON_FREE_NETWORK = "isOnFreeNetwork"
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
    override suspend fun schedule(archive: Uri) {
        val network = if (archive.isOnPhone) NetworkType.NOT_REQUIRED else NetworkType.UNMETERED
        val workManager = WorkManager.getInstance(context)
        val work = workManager.getWorkInfosForUniqueWorkFlow(NAME).first().filterNot { it.state.isFinished }
        val policy = when {
            // Left over from another archive.
            work.any { it.constraints.requiredNetworkType != network } -> ExistingWorkPolicy.REPLACE
            // It may have looked for documents for the last time already.
            work.any { it.state == WorkInfo.State.RUNNING } ->
                if (work.any { it.state == WorkInfo.State.BLOCKED }) return else ExistingWorkPolicy.APPEND_OR_REPLACE
            work.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } -> return
            // One that waits for its next try after a failure would keep a new scan waiting too.
            else -> ExistingWorkPolicy.REPLACE
        }
        val request = OneTimeWorkRequestBuilder<DocumentReadingWorker>()
            .setConstraints(
                Constraints.Builder().setRequiresBatteryNotLow(true).setRequiredNetworkType(network).build()
            )
            .setInputData(
                workDataOf(DocumentReadingWorker.IS_ON_FREE_NETWORK to (network == NetworkType.UNMETERED))
            )
            .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
            .build()
        // Until it is stored. The archive is loaded right after a scan was saved, and would not see it.
        workManager.enqueueUniqueWork(NAME, policy, request).await()
    }

    companion object {
        const val NAME = "reading"
        private const val RETRY_MINUTES = 5L
    }
}
