package com.quint.docscanner.backup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Starts no backup, like [IdleScheduler], but notes what it was asked for. */
class RecordingScheduler : BackupScheduler {
    /** What the last [restart] was told. */
    @Volatile
    var lastAllowsMobileData: Boolean? = null

    @Volatile
    var schedules = 0

    @Volatile
    var retries = 0

    @Volatile
    var cancellations = 0

    override val activity: Flow<BackupActivity?> = flowOf(null)

    override suspend fun schedule(allowsMobileData: Boolean, keepsNextTry: Boolean) {
        schedules++
    }

    override suspend fun retry(allowsMobileData: Boolean) {
        retries++
    }

    override suspend fun restart(allowsMobileData: Boolean) {
        lastAllowsMobileData = allowsMobileData
    }

    override fun cancel() {
        cancellations++
    }
}
