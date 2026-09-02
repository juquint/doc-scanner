package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface FolderMetadataDao {
    @Query("SELECT * FROM folder_metadata WHERE archiveUri = :archiveUri")
    suspend fun listForArchive(archiveUri: String): List<FolderMetadataEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FolderMetadataEntity)
}
