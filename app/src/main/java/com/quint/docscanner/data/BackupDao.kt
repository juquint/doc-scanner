package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BackupDao {
    @Query("SELECT * FROM backup_location WHERE archiveUri = :archiveUri")
    suspend fun location(archiveUri: String): BackupLocationEntity?

    @Query("SELECT * FROM backup_location WHERE archiveUri = :archiveUri")
    fun observeLocation(archiveUri: String): Flow<BackupLocationEntity?>

    @Query("SELECT * FROM backup_location")
    suspend fun allLocations(): List<BackupLocationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putLocation(location: BackupLocationEntity)

    @Query("DELETE FROM backup_location WHERE archiveUri = :archiveUri")
    suspend fun deleteLocation(archiveUri: String)

    @Query("UPDATE backup_location SET allowsMobileData = :allowed WHERE archiveUri = :archiveUri")
    suspend fun setMobileData(archiveUri: String, allowed: Boolean)

    // The updates below name the location too: the user may have chosen another one during a run.

    @Query(
        "UPDATE backup_location SET lastSuccessAt = :at, problem = NULL, problemDetail = NULL " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setSuccess(archiveUri: String, locationUri: String, at: Long)

    @Query(
        "UPDATE backup_location SET problem = :problem, problemDetail = :detail " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setProblem(archiveUri: String, locationUri: String, problem: String, detail: String?)

    @Query(
        "UPDATE backup_location SET waitingSince = :at " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setWaitingSince(archiveUri: String, locationUri: String, at: Long?)

    @Query(
        "UPDATE backup_location SET savedFolderColors = :colors " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setSavedFolderColors(archiveUri: String, locationUri: String, colors: String)

    @Query(
        "UPDATE backup_location SET savedPageVersion = :version " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setSavedPageVersion(archiveUri: String, locationUri: String, version: String?)

    @Query(
        "UPDATE backup_location SET restoresFrom = NULL " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun clearRestoresFrom(archiveUri: String, locationUri: String)

    @Query("UPDATE backed_up_document SET locationUri = :to WHERE locationUri = :from")
    suspend fun moveDocuments(from: String, to: String)

    @Query(
        "UPDATE backup_location SET missingDocuments = :missing " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setMissingDocuments(archiveUri: String, locationUri: String, missing: String?)

    @Query("SELECT * FROM backed_up_document WHERE locationUri = :locationUri")
    suspend fun documents(locationUri: String): List<BackedUpDocumentEntity>

    @Query("SELECT * FROM backed_up_document WHERE locationUri = :locationUri")
    fun observeDocuments(locationUri: String): Flow<List<BackedUpDocumentEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDocument(document: BackedUpDocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDocuments(documents: List<BackedUpDocumentEntity>)

    @Query("DELETE FROM backed_up_document WHERE locationUri = :locationUri AND documentId = :documentId")
    suspend fun deleteDocument(locationUri: String, documentId: Long)

    @Query("UPDATE backed_up_document SET isComplete = 0 WHERE locationUri = :locationUri")
    suspend fun doubtDocuments(locationUri: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addUnknownDocuments(documents: List<BackedUpDocumentEntity>)

    /** Starts [location] with what may still be there from before. The next run checks each file. */
    @Transaction
    suspend fun startLocation(location: BackupLocationEntity, listed: List<BackedUpDocumentEntity>) {
        doubtDocuments(location.locationUri)
        // The rows also know the copies of an interrupted run, which the data file does not name yet.
        addUnknownDocuments(listed)
        putLocation(location)
    }

    @Query("DELETE FROM backed_up_document WHERE locationUri = :locationUri")
    suspend fun deleteDocuments(locationUri: String)

    /** Starts [location] with the backup of another phone, of which nothing is in the archive yet. */
    @Transaction
    suspend fun startRestore(location: BackupLocationEntity) {
        // Left over from an abandoned restore.
        deleteDocuments(location.copiesKey)
        deleteAllUnrestored(location.copiesKey)
        putLocation(location)
    }

    /** From now on the files in [location] are this backup's, and no longer those of the one before. */
    @Transaction
    suspend fun finishRestore(location: BackupLocationEntity) {
        deleteDocuments(location.locationUri)
        moveDocuments(from = location.copiesKey, to = location.locationUri)
        deleteAllUnrestored(location.copiesKey)
        clearRestoresFrom(location.archiveUri, location.locationUri)
    }

    @Query("SELECT * FROM unrestored_document WHERE copiesKey = :copiesKey")
    suspend fun unrestored(copiesKey: String): List<UnrestoredDocumentEntity>

    @Query("SELECT * FROM unrestored_document WHERE copiesKey = :copiesKey")
    fun observeUnrestored(copiesKey: String): Flow<List<UnrestoredDocumentEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putUnrestored(documents: List<UnrestoredDocumentEntity>)

    @Query("DELETE FROM unrestored_document WHERE copiesKey = :copiesKey AND path = :path")
    suspend fun deleteUnrestored(copiesKey: String, path: String)

    @Query("DELETE FROM unrestored_document WHERE copiesKey = :copiesKey")
    suspend fun deleteAllUnrestored(copiesKey: String)

    /** Makes [documents] all that is left to restore, and returns them with what is known from before. */
    @Transaction
    suspend fun updateUnrestored(
        copiesKey: String,
        documents: List<UnrestoredDocumentEntity>
    ): List<UnrestoredDocumentEntity> {
        val known = unrestored(copiesKey).associateBy { it.path }
        val updated = documents.map { document ->
            known[document.path]?.takeIf(document::isSameAs)?.copy(title = document.title) ?: document
        }
        deleteAllUnrestored(copiesKey)
        putUnrestored(updated)
        return updated
    }

    /** Call it before each try. The others come first in the next run, unless [putFirst] says otherwise. */
    @Query(
        "UPDATE unrestored_document SET turn = " +
            "(SELECT MAX(turn) + 1 FROM unrestored_document WHERE copiesKey = :copiesKey) " +
            "WHERE copiesKey = :copiesKey AND path = :path"
    )
    suspend fun takeTurn(copiesKey: String, path: String)

    /** The next run begins with this document, because the last one had too little time left for it. */
    @Query("UPDATE unrestored_document SET turn = -1 WHERE copiesKey = :copiesKey AND path = :path")
    suspend fun putFirst(copiesKey: String, path: String)

    /**
     * A run that began with this document was stopped while fetching it. The document counts as failed
     * when that has happened [limit] times.
     */
    @Query(
        "UPDATE unrestored_document SET stoppedRuns = stoppedRuns + 1, " +
            "state = CASE WHEN stoppedRuns + 1 >= :limit AND state != 'SKIPPED' THEN 'FAILED' ELSE state END " +
            "WHERE copiesKey = :copiesKey AND path = :path"
    )
    suspend fun countStoppedRun(copiesKey: String, path: String, limit: Int)

    /** What the user has decided meanwhile stays. */
    @Query(
        "UPDATE unrestored_document SET state = :state " +
            "WHERE copiesKey = :copiesKey AND path = :path AND state != 'SKIPPED'"
    )
    suspend fun setUnrestoredState(copiesKey: String, path: String, state: UnrestoredState)

    /** Only what still counts as failed: a PDF can have turned out to be gone since the user looked. */
    @Query(
        "UPDATE unrestored_document SET state = 'SKIPPED' " +
            "WHERE copiesKey = :copiesKey AND path = :path AND state = 'FAILED'"
    )
    suspend fun skipIfFailed(copiesKey: String, path: String)

    @Query(
        "UPDATE backup_location SET problem = NULL, problemDetail = NULL " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun clearProblem(archiveUri: String, locationUri: String)

    /** The user goes on without the documents at [paths], so what held up the restore is settled. */
    @Transaction
    suspend fun skipUnrestored(location: BackupLocationEntity, paths: List<String>) {
        paths.forEach { skipIfFailed(location.copiesKey, it) }
        clearProblem(location.archiveUri, location.locationUri)
    }
}
