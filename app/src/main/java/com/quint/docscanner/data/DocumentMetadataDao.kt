package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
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
    suspend fun insertReplacing(entity: DocumentMetadataEntity): Long

    /** Like [insertReplacing], and notes that its text is to be read before that of other documents. */
    @Transaction
    suspend fun insertScan(entity: DocumentMetadataEntity) {
        insert(DocumentReadingEntity(documentId = insertReplacing(entity), isNewScan = true))
    }

    /** Stores [document] a second time with another URI, together with its text. */
    @Transaction
    suspend fun insertCopy(document: DocumentMetadataEntity, documentUri: String) {
        val id = insertReplacing(document.copy(id = 0, documentUri = documentUri))
        copyReading(from = document.id, to = id)
        copyPages(from = document.id, to = id)
    }

    /** Without a try that is going on, because that is one of the document at the old address. */
    @Query(
        "INSERT INTO document_reading (documentId, state, fileSize, fileModifiedAt, isNewScan, replacesText, " +
            "failures, failedCopies, triedAt, rejectedAt, wasOpened) " +
            "SELECT :to, state, fileSize, fileModifiedAt, isNewScan, replacesText, " +
            "failures, failedCopies, triedAt, rejectedAt, 0 " +
            "FROM document_reading WHERE documentId = :from"
    )
    suspend fun copyReading(from: Long, to: Long)

    @Query(
        "INSERT INTO document_page (documentId, number, text, isCurrent) " +
            "SELECT :to, number, text, isCurrent FROM document_page WHERE documentId = :from"
    )
    suspend fun copyPages(from: Long, to: Long)

    @Insert
    suspend fun insert(reading: DocumentReadingEntity)

    @Update
    suspend fun update(entity: DocumentMetadataEntity)

    /**
     * Changes the stored row, which a restore may have changed since the caller last read it. Returns
     * the new one, or null if there is none. If its URI changes, another row with the new one is left
     * over, as in [insertReplacing].
     */
    @Transaction
    suspend fun change(
        archiveUri: String,
        documentUri: String,
        change: (DocumentMetadataEntity) -> DocumentMetadataEntity
    ): DocumentMetadataEntity? {
        val existing = findByUri(archiveUri, documentUri) ?: return null
        val changed = change(existing)
        if (changed != existing) updateReplacing(changed)
        return changed
    }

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
