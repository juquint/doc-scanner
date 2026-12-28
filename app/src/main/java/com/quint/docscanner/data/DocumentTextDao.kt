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
        "SELECT document_metadata.id AS documentId, documentUri, COALESCE(failures, 0) AS failures, " +
            "COALESCE(failedCopies, 0) AS failedCopies, triedAt, rejectedAt " +
            "FROM document_metadata " +
            "LEFT JOIN document_reading ON documentId = document_metadata.id " +
            "WHERE archiveUri = :archiveUri AND (state IS NULL OR state = 'UNREAD') " +
            "ORDER BY COALESCE(isNewScan, 0) DESC, createdAt DESC, document_metadata.id DESC"
    )
    abstract suspend fun unreadDocuments(archiveUri: String): List<UnreadDocument>

    /**
     * Has the documents read again whose file is another one than the one that was read, or than the
     * one that could not be read. [versions] has what the folder was listed with, by the id of the
     * document. Until then their old text counts.
     */
    @Transaction
    open suspend fun noteVersions(archiveUri: String, folderName: String, versions: Map<Long, FileVersion>) {
        for (reading in triedReadings(archiveUri, folderName)) {
            val listed = versions[reading.documentId] ?: continue
            val noted =
                if (listed.canBe(reading.version)) reading.withVersion(reading.version.filledFrom(listed))
                else reading.withoutTries().copy(state = ReadingState.UNREAD)
            if (noted != reading) update(noted)
        }
    }

    /**
     * Call it before the app renames or moves a document, which was [listed] just now. This can change the
     * date of the file, on a network drive for example, and that is no reason to read it again.
     */
    @Transaction
    open suspend fun expectNewDate(archiveUri: String, documentUri: String, listed: FileVersion) {
        val reading = reading(archiveUri, documentUri) ?: return
        // Otherwise the file was changed too, and has to be read again.
        if (listed.canBe(reading.version)) update(reading.copy(fileModifiedAt = null))
    }

    /**
     * Notes that a try begins, before anything is done with the document: a PDF can end the whole app. It
     * goes on until one of the functions below says how it ended. Returns false if the document is gone or
     * does not have to be read any more.
     */
    @Transaction
    open suspend fun beginTry(documentId: Long, now: Long): Boolean {
        if (!exists(documentId)) return false
        if (reading(documentId) == null) insert(DocumentReadingEntity(documentId))
        val reading = unread(documentId) ?: return false
        update(reading.copy(begunAt = now, wasOpened = false))
        return true
    }

    /** The PDF is on the phone and about to be opened, so a failure is no longer that of the connection. */
    @Query("UPDATE document_reading SET wasOpened = 1 WHERE documentId = :documentId")
    abstract suspend fun noteOpening(documentId: Long)

    /** The try ended for a reason outside the document, and does not count. */
    @Query("UPDATE document_reading SET begunAt = NULL WHERE documentId = :documentId")
    abstract suspend fun endTryUncounted(documentId: Long)

    @Transaction
    open suspend fun noteFailure(documentId: Long, now: Long) {
        val reading = unread(documentId) ?: return
        update(reading.afterFailure(now))
    }

    /** Call it while nothing is being read. A try that is still going on then has ended with the app. */
    @Transaction
    open suspend fun noteInterruptedTries() {
        for (reading in interruptedReadings()) update(reading.afterFailure(reading.begunAt ?: continue))
    }

    /**
     * The PDF itself cannot be read. That is final only if the same version could not be read some minutes
     * earlier either. What was read of it, or of an earlier version, then says nothing reliable about it
     * any more. Does nothing if the document is gone.
     */
    @Transaction
    open suspend fun noteUnreadable(documentId: Long, now: Long) {
        val reading = unread(documentId) ?: return
        val rejectedAt = reading.rejectedAt?.takeIf { it <= now } ?: now
        val ended = reading.withoutTries().copy(begunAt = null)
        if (now - rejectedAt < UnreadDocument.CONFIRMATION_MILLIS) {
            update(ended.copy(triedAt = now, rejectedAt = rejectedAt))
            return
        }
        deletePages(documentId, isCurrent = true)
        deletePages(documentId, isCurrent = false)
        update(ended.copy(state = ReadingState.UNREADABLE, isNewScan = false, replacesText = false))
    }

    /**
     * When the PDFs were last tried whose latest try failed after they were opened, since the last one
     * that was read. If these are several different ones, the reason is probably none of them. A PDF
     * that was rejected as unreadable is not one of them, nor is one that could not be copied last.
     */
    @Query(
        "SELECT triedAt FROM document_reading " +
            "WHERE state = 'UNREAD' AND failures > 0 AND failedCopies = 0 AND triedAt > " +
            "COALESCE((SELECT MAX(triedAt) FROM document_reading WHERE state = 'READ' AND triedAt <= :now), 0)"
    )
    abstract suspend fun failuresInARow(now: Long): List<Long>

    /** Null if the document is gone or does not have to be read any more. */
    @Query(
        "SELECT documentUri, fileSize, fileModifiedAt FROM document_reading " +
            "JOIN document_metadata ON document_metadata.id = documentId " +
            "WHERE documentId = :documentId AND state = 'UNREAD'"
    )
    abstract suspend fun inReading(documentId: Long): DocumentInReading?

    /**
     * Prepares for reading [version] of a document. Pages of another version are deleted, or kept until
     * all new ones are there if they are its current text. Returns how many pages of [version] are
     * stored already, or null if the document is gone or does not have to be read any more.
     */
    @Transaction
    open suspend fun beginReading(documentId: Long, version: FileVersion): Int? {
        val reading = unread(documentId) ?: return null
        if (version.canBe(reading.version)) {
            update(reading.withVersion(version.filledFrom(reading.version)))
            return countPages(documentId, isCurrent = !reading.replacesText)
        }
        deletePages(documentId, isCurrent = false)
        val replacesText = countPages(documentId, isCurrent = true) > 0
        // Earlier tries say nothing about this file. Failed copies still count, or one that changes all the
        // time would be copied all the time.
        update(reading.withVersion(version).copy(replacesText = replacesText, failures = 0, rejectedAt = null))
        return 0
    }

    /** False if the document is gone or does not have to be read any more. Nothing is stored then. */
    @Transaction
    open suspend fun storePage(documentId: Long, number: Int, text: String): Boolean {
        val reading = unread(documentId) ?: return false
        insert(DocumentPageEntity(documentId = documentId, number = number, text = text, isCurrent = !reading.replacesText))
        // It is getting somewhere, but the next page can still stop it.
        val progressed = reading.withoutTries()
        if (progressed != reading) update(progressed)
        return true
    }

    /** All pages are stored. Does nothing if the document is gone. */
    @Transaction
    open suspend fun finishReading(documentId: Long, now: Long) {
        val reading = unread(documentId) ?: return
        if (reading.replacesText) {
            deletePages(documentId, isCurrent = true)
            makePagesCurrent(documentId)
        }
        update(
            reading.withoutTries().copy(
                state = ReadingState.READ, isNewScan = false, replacesText = false, triedAt = now, begunAt = null
            )
        )
    }

    /** The unreadable documents one by one, the others counted by their state. */
    @Query(
        "SELECT COALESCE(state, 'UNREAD') AS state, name, folderName, COUNT(*) AS count FROM document_metadata " +
            "LEFT JOIN document_reading ON documentId = document_metadata.id " +
            "WHERE archiveUri = :archiveUri " +
            "GROUP BY COALESCE(state, 'UNREAD'), CASE WHEN state = 'UNREADABLE' THEN document_metadata.id END " +
            "ORDER BY name COLLATE NOCASE, folderName COLLATE NOCASE"
    )
    abstract fun observeCounts(archiveUri: String): Flow<List<ReadingCount>>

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

    /** Null if the document is gone or does not have to be read any more. */
    private suspend fun unread(documentId: Long): DocumentReadingEntity? =
        reading(documentId)?.takeIf { it.state == ReadingState.UNREAD }

    @Query("SELECT * FROM document_reading WHERE begunAt IS NOT NULL")
    protected abstract suspend fun interruptedReadings(): List<DocumentReadingEntity>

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
            "WHERE archiveUri = :archiveUri AND folderName = :folderName AND (state != 'UNREAD' OR triedAt IS NOT NULL)"
    )
    protected abstract suspend fun triedReadings(archiveUri: String, folderName: String): List<DocumentReadingEntity>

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
}
