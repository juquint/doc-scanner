package com.quint.docscanner.reading

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
        if (DocumentReader(applicationContext, pdfs).run()) Result.success() else Result.retry()
}

fun interface ReadingScheduler {
    /** Makes sure that a run begins after this, which reads all documents that are waiting for it now. */
    suspend fun schedule()
}

/** Android keeps the work when the app is closed or the phone restarts. It has nothing to do with the backup. */
class WorkManagerReadingScheduler(private val context: Context) : ReadingScheduler {
    override suspend fun schedule() {
        val workManager = WorkManager.getInstance(context)
        val work = workManager.getWorkInfosForUniqueWorkFlow(NAME).first().filterNot { it.state.isFinished }
        val policy = when {
            // It may have looked for documents for the last time already.
            work.any { it.state == WorkInfo.State.RUNNING } ->
                if (work.any { it.state == WorkInfo.State.BLOCKED }) return else ExistingWorkPolicy.APPEND_OR_REPLACE
            work.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 } -> return
            // One that waits for its next try after a failure would keep a new scan waiting too.
            else -> ExistingWorkPolicy.REPLACE
        }
        val request = OneTimeWorkRequestBuilder<DocumentReadingWorker>()
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniqueWork(NAME, policy, request)
    }

    companion object {
        const val NAME = "reading"
        private const val RETRY_MINUTES = 5L
    }
}
