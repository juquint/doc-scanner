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
    val replacesText: Boolean = false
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
data class UnreadDocument(val documentId: Long, val documentUri: String)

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
