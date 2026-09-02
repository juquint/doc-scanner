package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface DocumentMetadataDao {
    @Query(
        "SELECT * FROM document_metadata " +
            "WHERE archiveUri = :archiveUri AND documentUri = :documentUri LIMIT 1"
    )
    suspend fun findByUri(archiveUri: String, documentUri: String): DocumentMetadataEntity?

    @Query("SELECT * FROM document_metadata WHERE archiveUri = :archiveUri")
    suspend fun listForArchive(archiveUri: String): List<DocumentMetadataEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: DocumentMetadataEntity): Long

    @Update
    suspend fun update(entity: DocumentMetadataEntity)

    @Query("DELETE FROM document_metadata WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query(
        "DELETE FROM document_metadata " +
            "WHERE archiveUri = :archiveUri AND documentUri = :documentUri"
    )
    suspend fun deleteByUri(archiveUri: String, documentUri: String)
}
