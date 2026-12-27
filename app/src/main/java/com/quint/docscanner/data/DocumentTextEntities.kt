package com.quint.docscanner.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ReadingState {
    /** Pages are still to be read, for the first time or again. The same as having no state at all. */
    UNREAD,
    READ,

    /** The PDF itself cannot be read, so trying again helps only once the file has changed. */
    UNREADABLE
}

/**
 * How far the app is with reading the text of a document. Apart from its details, because storing it
 * is no change of the document. It goes with the document when that is deleted. A document without one
 * is still to be read, so nothing has to be stored for those that were there before or are restored.
 *
 * [fileSize] and [fileModifiedAt] say which version of the file was read last, completely or not. Each
 * is null if it is not known: before the first try, or if the storage provider does not say. The date is
 * also forgotten when the app renames the document, until the archive is listed again.
 */
@Entity(
    tableName = "document_reading",
    foreignKeys = [
        ForeignKey(
            entity = DocumentMetadataEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class DocumentReadingEntity(
    @PrimaryKey
    val documentId: Long,
    val state: ReadingState = ReadingState.UNREAD,
    val fileSize: Long? = null,
    val fileModifiedAt: Long? = null,
    /** Whether it was scanned with the app and not read since. Those come first. */
    val isNewScan: Boolean = false,
    /** Whether the pages that are being read are to replace the text of an earlier version. */
    val replacesText: Boolean = false,
    /**
     * How many tries in a row have ended after the PDF was opened and before another page was stored.
     * That says something about the document, unlike [failedCopies].
     */
    val failures: Int = 0,
    /** How many tries in a row have ended before the PDF was opened, for example because the connection is bad. */
    val failedCopies: Int = 0,
    /** When the last try failed, or when the document was read completely. */
    val triedAt: Long? = null,
    /** When this version of the file first turned out to be unreadable. It may still have been arriving. */
    val rejectedAt: Long? = null,
    /**
     * When the try began that is going on. It counts only once it has ended, so there is nothing to undo
     * if the reason lies outside the document. One that is there when a run starts was ended together
     * with the app.
     */
    val begunAt: Long? = null,
    /** Whether the try that is going on got as far as opening the PDF. */
    val wasOpened: Boolean = false
) {
    val version get() = FileVersion(fileSize, fileModifiedAt)

    fun withVersion(version: FileVersion) = copy(fileSize = version.size, fileModifiedAt = version.modifiedAt)

    /** As if nothing had been tried yet. A try that is going on goes on. */
    fun withoutTries() = copy(failures = 0, failedCopies = 0, triedAt = null, rejectedAt = null)

    /** After the try that is going on has failed. */
    fun afterFailure(now: Long) =
        if (wasOpened) copy(failures = failures + 1, failedCopies = 0, triedAt = now, begunAt = null)
        else copy(failedCopies = failedCopies + 1, triedAt = now, begunAt = null)
}

/**
 * The text of a page as the app read it, line by line. [number] counts from 1. A page that is read
 * again gets a new [id]. Only the pages that are [isCurrent] count in the search. The others are from
 * a changed PDF that is not read completely yet.
 */
@Entity(
    tableName = "document_page",
    indices = [Index(value = ["documentId", "isCurrent", "number"], unique = true)],
    foreignKeys = [
        ForeignKey(
            entity = DocumentMetadataEntity::class,
            parentColumns = ["id"],
            childColumns = ["documentId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class DocumentPageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val documentId: Long,
    val number: Int,
    val text: String,
    val isCurrent: Boolean = true
)

/** A document whose text is to be read, and where it was stored last. The rest is as in [DocumentReadingEntity]. */
data class UnreadDocument(
    val documentId: Long,
    val documentUri: String,
    val failures: Int,
    val failedCopies: Int,
    val triedAt: Long?,
    val rejectedAt: Long?
) {
    /**
     * From when on it may be tried again. Nothing is given up for good: the reason can be gone after an
     * update, for example. A last try in the future was noted while the clock was wrong.
     */
    fun dueAt(now: Long): Long {
        if (triedAt == null || triedAt > now) return 0
        return triedAt + when {
            // Not the fault of the document, but each copy costs time and data.
            failedCopies > 0 -> COPY_WAIT_MILLIS shl (failedCopies - 1).coerceAtMost(MAX_COPY_DOUBLINGS)
            // It has stopped the reading more than once and waits, so that the others get their turn.
            failures >= MAX_FAILURES -> DAY_MILLIS shl (failures - MAX_FAILURES).coerceAtMost(MAX_DOUBLINGS)
            rejectedAt != null -> CONFIRMATION_MILLIS
            else -> 0
        }
    }

    companion object {
        /**
         * A PDF is unreadable if it still is after this time. Until then it can be on its way to a network
         * drive, which takes minutes for a large one and need not show in its size and date.
         */
        const val CONFIRMATION_MILLIS = 10 * 60 * 1000L

        private const val COPY_WAIT_MILLIS = 5 * 60 * 1000L

        /** Almost 11 hours. */
        private const val MAX_COPY_DOUBLINGS = 7

        private const val MAX_FAILURES = 2
        private const val DAY_MILLIS = 24 * 60 * 60 * 1000L

        /** 32 days. */
        private const val MAX_DOUBLINGS = 5
    }
}

/** Where a document is stored now, and which version of its file is being read. */
data class DocumentInReading(val documentUri: String, val fileSize: Long?, val fileModifiedAt: Long?) {
    val version get() = FileVersion(fileSize, fileModifiedAt)
}

/** Which page of which document, without its text. */
data class StoredPage(val id: Long, val documentId: Long)

/** What tells whether a PDF is still the same file. Null for what the storage provider does not know. */
data class FileVersion(val size: Long?, val modifiedAt: Long?) {
    /** Whether nothing that is known of both speaks against it. */
    fun canBe(other: FileVersion) = agree(size, other.size) && agree(modifiedAt, other.modifiedAt)

    /** Fills in from [other] what is not known. */
    fun filledFrom(other: FileVersion) = FileVersion(size ?: other.size, modifiedAt ?: other.modifiedAt)

    private fun agree(one: Long?, another: Long?) = one == null || another == null || one == another
}

/** How many documents are in [state]. [name] and [folderName] are those of any of them. */
data class ReadingCount(val state: ReadingState, val name: String, val folderName: String, val count: Int)

/** How much of an archive the search in the texts covers. Each document is in one of the three. */
data class ReadingProgress(
    val read: Int,
    /** Also those that have to be read again, and those that wait because they stopped the reading. */
    val unread: Int,
    /** By name. */
    val unreadable: List<UnreadableDocument> = emptyList()
) {
    val total get() = read + unread + unreadable.size

    companion object {
        fun of(counts: List<ReadingCount>) = ReadingProgress(
            read = counts.filter { it.state == ReadingState.READ }.sumOf { it.count },
            unread = counts.filter { it.state == ReadingState.UNREAD }.sumOf { it.count },
            unreadable = counts.filter { it.state == ReadingState.UNREADABLE }
                .map { UnreadableDocument(it.name, it.folderName) }
        )
    }
}

data class UnreadableDocument(val name: String, val folderName: String)
