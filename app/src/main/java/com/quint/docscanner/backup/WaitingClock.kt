package com.quint.docscanner.backup

import androidx.room.withTransaction
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.BackupLocationEntity
import com.quint.docscanner.data.waitingFor

/**
 * Keeps the time since when documents have been waiting without a successful run. It looks at the
 * documents each time, so that the time does not outlive them. There is one time for all of them, so a new one
 * joins those that wait already.
 */
internal class WaitingClock(private val database: ArchiveDatabase, private val currentTimeMillis: () -> Long) {
    /** Call it when documents may have begun or stopped waiting, and when a run has ended. */
    suspend fun update(location: BackupLocationEntity, hasSucceeded: Boolean = false) = database.withTransaction {
        val stored = database.backupDao().location(location.archiveUri)
            ?.takeIf { it.locationUri == location.locationUri } ?: return@withTransaction
        val isWaiting = database.documentMetadataDao().listForArchive(location.archiveUri)
            .waitingFor(database.backupDao().documents(location.locationUri)).isNotEmpty()
        val since = when {
            !isWaiting -> null
            // Saved while the run was going on.
            hasSucceeded -> currentTimeMillis()
            else -> stored.waitingSince ?: currentTimeMillis()
        }
        if (since != stored.waitingSince) {
            database.backupDao().setWaitingSince(location.archiveUri, location.locationUri, since)
        }
    }
}
