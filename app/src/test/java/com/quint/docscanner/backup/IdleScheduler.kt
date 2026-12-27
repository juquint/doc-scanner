package com.quint.docscanner.backup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Never starts a backup by itself, for tests that run it themselves. */
object IdleScheduler : BackupScheduler {
    override val activity: Flow<BackupActivity?> = flowOf(null)
    override suspend fun schedule(allowsMobileData: Boolean, keepsNextTry: Boolean) = Unit
    override suspend fun retry(allowsMobileData: Boolean) = Unit
    override suspend fun restart(allowsMobileData: Boolean) = Unit
    override fun cancel() = Unit
}
