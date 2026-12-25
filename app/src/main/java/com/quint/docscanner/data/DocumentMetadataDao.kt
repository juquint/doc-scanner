package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentMetadataDao {
    @Query(
        "SELECT * FROM document_metadata " +
            "WHERE archiveUri = :archiveUri AND documentUri = :documentUri LIMIT 1"
    )
    suspend fun findByUri(archiveUri: String, documentUri: String): DocumentMetadataEntity?

    @Query("SELECT * FROM document_metadata WHERE archiveUri = :archiveUri")
    suspend fun listForArchive(archiveUri: String): List<DocumentMetadataEntity>

    @Query("SELECT * FROM document_metadata WHERE archiveUri = :archiveUri")
    fun observeArchive(archiveUri: String): Flow<List<DocumentMetadataEntity>>

    /** In every archive the user has ever chosen. */
    @Query("SELECT id FROM document_metadata")
    suspend fun allIds(): List<Long>

    @Query("SELECT id FROM document_metadata")
    fun observeAllIds(): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: DocumentMetadataEntity): Long

    /** For a new document. A row with its URI is left over from one that was deleted outside the app. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReplacing(entity: DocumentMetadataEntity)

    @Update
    suspend fun update(entity: DocumentMetadataEntity)

    /** For a document whose URI may be new. Another row with it is left over, as in [insertReplacing]. */
    @Update(onConflict = OnConflictStrategy.REPLACE)
    suspend fun updateReplacing(entity: DocumentMetadataEntity)

    @Query("DELETE FROM document_metadata WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query(
        "DELETE FROM document_metadata " +
            "WHERE archiveUri = :archiveUri AND documentUri = :documentUri"
    )
    suspend fun deleteByUri(archiveUri: String, documentUri: String)
}
