package com.quint.docscanner.backup

import android.content.Context
import com.quint.docscanner.data.BackupDao
import com.quint.docscanner.data.BackupLocationEntity
import java.io.File
import java.util.UUID

/**
 * Tells this phone's backups from those of other phones. The phone's part is kept where Android never
 * transfers it to a new phone, which would otherwise take the old one's backup for its own.
 */
class BackupIdentity(context: Context) {
    private val file = File(context.noBackupFilesDir, "backup-phone-id")

    /** Always the same for one archive on one phone, so that a backup location can be chosen again. */
    fun idFor(archiveUri: String): String =
        UUID.nameUUIDFromBytes("${phoneId()} $archiveUri".toByteArray()).toString()

    /** False on a new phone that Android has transferred the old one's data to. */
    fun owns(location: BackupLocationEntity) = location.backupId == idFor(location.archiveUri)

    private fun phoneId(): String = synchronized(LOCK) {
        if (!file.exists()) file.writeText(UUID.randomUUID().toString())
        file.readText()
    }

    private companion object {
        val LOCK = Any()
    }
}

/** The backup location of an archive, unless it belongs to the phone this one received its data from. */
internal suspend fun BackupDao.ownLocation(archiveUri: String, identity: BackupIdentity): BackupLocationEntity? =
    location(archiveUri)?.takeIf(identity::owns)
