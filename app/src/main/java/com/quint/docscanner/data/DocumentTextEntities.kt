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
     * How often the app has tried to read it since the file changed or a page was stored last. Noted
     * before each try, because a PDF can end the whole app. A try that ended for a reason outside the
     * document is taken back.
     */
    val tries: Int = 0,
    /** When the last try began, or when the document was read completely. */
    val triedAt: Long? = null,
    /** Whether the last try got as far as opening the PDF, so that it says something about the reading. */
    val wasOpened: Boolean = false
) {
    val version get() = FileVersion(fileSize, fileModifiedAt)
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

/** A document whose text is to be read, and where it was stored last. */
data class UnreadDocument(
    val documentId: Long,
    val documentUri: String,
    val tries: Int,
    val triedAt: Long?
) {
    /**
     * It has stopped the reading more than once and waits, so that the others get their turn. Not for
     * good: the reason can be gone after an update, for example.
     */
    val isHeldBack get() = tries >= MAX_TRIES

    /** From when on it may be tried. A last try in the future was noted while the clock was wrong. */
    fun isDueAt(now: Long): Long {
        if (!isHeldBack || triedAt == null || triedAt > now) return 0
        return triedAt + (DAY_MILLIS shl (tries - MAX_TRIES).coerceAtMost(MAX_DOUBLINGS))
    }

    private companion object {
        const val MAX_TRIES = 2
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L

        /** 32 days. */
        const val MAX_DOUBLINGS = 5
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
