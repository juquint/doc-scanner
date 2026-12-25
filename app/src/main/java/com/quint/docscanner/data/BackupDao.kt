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
        "UPDATE backup_location SET lastSuccessAt = :at, problem = NULL " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setSuccess(archiveUri: String, locationUri: String, at: Long)

    @Query(
        "UPDATE backup_location SET problem = :problem " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setProblem(archiveUri: String, locationUri: String, problem: String)

    @Query(
        "UPDATE backup_location SET savedFolderColors = :colors " +
            "WHERE archiveUri = :archiveUri AND locationUri = :locationUri"
    )
    suspend fun setSavedFolderColors(archiveUri: String, locationUri: String, colors: String)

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

    @Query("DELETE FROM backed_up_document WHERE locationUri = :locationUri")
    suspend fun deleteDocuments(locationUri: String)

    /** Starts [location] with only the copies that are known to be there. */
    @Transaction
    suspend fun startLocation(location: BackupLocationEntity, documents: List<BackedUpDocumentEntity>) {
        location(location.archiveUri)?.let { deleteDocuments(it.locationUri) }
        deleteDocuments(location.locationUri)
        putDocuments(documents)
        putLocation(location)
    }

    @Transaction
    suspend fun removeLocation(archiveUri: String) {
        location(archiveUri)?.let { deleteDocuments(it.locationUri) }
        deleteLocation(archiveUri)
    }
}
