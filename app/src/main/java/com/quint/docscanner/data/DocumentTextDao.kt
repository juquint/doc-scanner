package com.quint.docscanner.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
abstract class DocumentTextDao {
    /** New scans first, then the rest, each with the newest first. */
    @Query(
        "SELECT document_metadata.id AS documentId, documentUri FROM document_metadata " +
            "LEFT JOIN document_reading ON documentId = document_metadata.id " +
            "WHERE archiveUri = :archiveUri AND (state IS NULL OR state = 'UNREAD') " +
            "ORDER BY COALESCE(isNewScan, 0) DESC, createdAt DESC, document_metadata.id DESC"
    )
    abstract suspend fun unreadDocuments(archiveUri: String): List<UnreadDocument>

    /**
     * Has the documents read again whose file is another one than the one that was read. [versions]
     * has what the folder was listed with, by the id of the document. Until then their old text counts.
     */
    @Transaction
    open suspend fun noteVersions(archiveUri: String, folderName: String, versions: Map<Long, FileVersion>) {
        for (reading in finishedReadings(archiveUri, folderName)) {
            val listed = versions[reading.documentId] ?: continue
            val noted =
                if (listed.canBe(reading.version)) reading.withVersion(reading.version.filledFrom(listed))
                else reading.copy(state = ReadingState.UNREAD)
            if (noted != reading) update(noted)
        }
    }

    /**
     * Call it before the app renames a document, which was [listed] just now. Renaming can change the
     * date of the file, on a network drive for example, and that is no reason to read it again.
     */
    @Transaction
    open suspend fun expectNewDate(archiveUri: String, documentUri: String, listed: FileVersion) {
        val reading = reading(archiveUri, documentUri) ?: return
        // Otherwise the file was changed too, and has to be read again.
        if (listed.canBe(reading.version)) update(reading.copy(fileModifiedAt = null))
    }

    /**
     * Prepares for reading [version] of a document. Pages of another version are deleted, or kept until
     * all new ones are there if they are its current text. Returns how many pages of [version] are
     * stored already, or null if the document is gone or does not have to be read any more.
     */
    @Transaction
    open suspend fun beginReading(documentId: Long, version: FileVersion): Int? {
        if (!exists(documentId)) return null
        val reading = reading(documentId) ?: DocumentReadingEntity(documentId).also { insert(it) }
        if (reading.state != ReadingState.UNREAD) return null
        if (version.canBe(reading.version)) {
            update(reading.withVersion(version.filledFrom(reading.version)))
            return countPages(documentId, isCurrent = !reading.replacesText)
        }
        deletePages(documentId, isCurrent = false)
        val replacesText = countPages(documentId, isCurrent = true) > 0
        update(reading.withVersion(version).copy(replacesText = replacesText))
        return 0
    }

    /** False if the document is gone or does not have to be read any more. Nothing is stored then. */
    @Transaction
    open suspend fun storePage(documentId: Long, number: Int, text: String): Boolean {
        val reading = reading(documentId)?.takeIf { it.state == ReadingState.UNREAD } ?: return false
        insert(DocumentPageEntity(documentId = documentId, number = number, text = text, isCurrent = !reading.replacesText))
        return true
    }

    /** All pages are stored. Does nothing if the document is gone. */
    @Transaction
    open suspend fun finishReading(documentId: Long) {
        val reading = reading(documentId)?.takeIf { it.state == ReadingState.UNREAD } ?: return
        if (reading.replacesText) {
            deletePages(documentId, isCurrent = true)
            makePagesCurrent(documentId)
        }
        update(reading.copy(state = ReadingState.READ, isNewScan = false, replacesText = false))
    }

    /**
     * The PDF itself cannot be read. What was read of it, or of an earlier version, says nothing
     * reliable about it any more. Does nothing if the document is gone.
     */
    @Transaction
    open suspend fun markUnreadable(documentId: Long) {
        val reading = reading(documentId)?.takeIf { it.state == ReadingState.UNREAD } ?: return
        deletePages(documentId, isCurrent = true)
        deletePages(documentId, isCurrent = false)
        update(reading.copy(state = ReadingState.UNREADABLE, isNewScan = false, replacesText = false))
    }

    /** The pages that count in the search. Emits again whenever that changes. */
    @Query(
        "SELECT document_page.id, documentId FROM document_page " +
            "JOIN document_metadata ON document_metadata.id = documentId " +
            "WHERE archiveUri = :archiveUri AND isCurrent = 1"
    )
    abstract fun observePages(archiveUri: String): Flow<List<StoredPage>>

    /** At most 900 at once, which is what SQLite takes. */
    @Query("SELECT * FROM document_page WHERE id IN (:ids)")
    abstract suspend fun pages(ids: List<Long>): List<DocumentPageEntity>

    @Query("SELECT COUNT(*) > 0 FROM document_metadata WHERE id = :documentId")
    protected abstract suspend fun exists(documentId: Long): Boolean

    @Query("SELECT * FROM document_reading WHERE documentId = :documentId")
    protected abstract suspend fun reading(documentId: Long): DocumentReadingEntity?

    @Query(
        "SELECT document_reading.* FROM document_reading " +
            "JOIN document_metadata ON document_metadata.id = documentId " +
            "WHERE archiveUri = :archiveUri AND documentUri = :documentUri"
    )
    protected abstract suspend fun reading(archiveUri: String, documentUri: String): DocumentReadingEntity?

    @Query(
        "SELECT document_reading.* FROM document_reading " +
            "JOIN document_metadata ON document_metadata.id = documentId " +
            "WHERE archiveUri = :archiveUri AND folderName = :folderName AND state != 'UNREAD'"
    )
    protected abstract suspend fun finishedReadings(archiveUri: String, folderName: String): List<DocumentReadingEntity>

    @Query("SELECT COUNT(*) FROM document_page WHERE documentId = :documentId AND isCurrent = :isCurrent")
    protected abstract suspend fun countPages(documentId: Long, isCurrent: Boolean): Int

    @Query("DELETE FROM document_page WHERE documentId = :documentId AND isCurrent = :isCurrent")
    protected abstract suspend fun deletePages(documentId: Long, isCurrent: Boolean)

    @Query("UPDATE document_page SET isCurrent = 1 WHERE documentId = :documentId")
    protected abstract suspend fun makePagesCurrent(documentId: Long)

    @Insert
    protected abstract suspend fun insert(page: DocumentPageEntity)

    @Insert
    protected abstract suspend fun insert(reading: DocumentReadingEntity)

    @Update
    protected abstract suspend fun update(reading: DocumentReadingEntity)

    private fun DocumentReadingEntity.withVersion(version: FileVersion) =
        copy(fileSize = version.size, fileModifiedAt = version.modifiedAt)
}
