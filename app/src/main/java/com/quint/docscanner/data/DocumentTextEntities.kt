package com.quint.docscanner.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ReadingState {
    /** Pages are still to be read. Those stored already count in the search. */
    UNREAD,
    READ,

    /** The PDF itself cannot be read, so trying again helps only once the file has changed. */
    UNREADABLE
}

/**
 * How far the app is with reading the text of a document. Apart from its details, because storing it
 * is no change of the document. It goes with the document when that is deleted.
 *
 * [fileSize] and [fileModifiedAt] say which version of the file the stored pages are from. Both are
 * null before the first try, and each if the storage provider does not know it.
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
    val fileModifiedAt: Long? = null
)

/**
 * The text of a page as the app read it, line by line. [number] counts from 1. A page that is read
 * again gets a new [id].
 */
@Entity(
    tableName = "document_page",
    indices = [Index(value = ["documentId", "number"], unique = true)],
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
    val text: String
)

/** A document whose text is to be read, and where it was stored last. */
data class UnreadDocument(val documentId: Long, val documentUri: String)

/** Which page of which document, without its text. */
data class StoredPage(val id: Long, val documentId: Long)

/** What tells whether a PDF is still the same file. Null for what the storage provider does not know. */
data class FileVersion(val size: Long?, val modifiedAt: Long?)
