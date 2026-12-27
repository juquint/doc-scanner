package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
abstract class DocumentTextDao {
    /** The newest first. */
    @Query(
        "SELECT documentId, documentUri FROM document_reading " +
            "JOIN document_metadata ON document_metadata.id = documentId " +
            "WHERE archiveUri = :archiveUri AND state = 'UNREAD' ORDER BY createdAt DESC, documentId DESC"
    )
    abstract suspend fun unreadDocuments(archiveUri: String): List<UnreadDocument>

    /**
     * Prepares for reading [version] of a document. Pages of another version are deleted. Returns how
     * many are stored already, or null if the document is gone or does not have to be read any more.
     */
    @Transaction
    open suspend fun beginReading(documentId: Long, version: FileVersion): Int? {
        val reading = unread(documentId) ?: return null
        if (FileVersion(reading.fileSize, reading.fileModifiedAt) != version) {
            deletePages(documentId)
            update(reading.copy(fileSize = version.size, fileModifiedAt = version.modifiedAt))
        }
        return countPages(documentId)
    }

    /** False if the document is gone or does not have to be read any more. Nothing is stored then. */
    @Transaction
    open suspend fun storePage(documentId: Long, number: Int, text: String): Boolean {
        unread(documentId) ?: return false
        insert(DocumentPageEntity(documentId = documentId, number = number, text = text))
        return true
    }

    /** Does nothing if the document is gone. */
    @Query("UPDATE document_reading SET state = :state WHERE documentId = :documentId AND state = 'UNREAD'")
    abstract suspend fun finishReading(documentId: Long, state: ReadingState)

    /** Emits again whenever a page was stored or deleted. */
    @Query(
        "SELECT document_page.id, documentId FROM document_page " +
            "JOIN document_metadata ON document_metadata.id = documentId WHERE archiveUri = :archiveUri"
    )
    abstract fun observePages(archiveUri: String): Flow<List<StoredPage>>

    /** At most 900 at once, which is what SQLite takes. */
    @Query("SELECT * FROM document_page WHERE id IN (:ids)")
    abstract suspend fun pages(ids: List<Long>): List<DocumentPageEntity>

    @Query("SELECT * FROM document_reading WHERE documentId = :documentId AND state = 'UNREAD'")
    protected abstract suspend fun unread(documentId: Long): DocumentReadingEntity?

    @Query("SELECT COUNT(*) FROM document_page WHERE documentId = :documentId")
    protected abstract suspend fun countPages(documentId: Long): Int

    @Query("DELETE FROM document_page WHERE documentId = :documentId")
    protected abstract suspend fun deletePages(documentId: Long)

    @Insert
    protected abstract suspend fun insert(page: DocumentPageEntity)

    @Update
    protected abstract suspend fun update(reading: DocumentReadingEntity)
}
