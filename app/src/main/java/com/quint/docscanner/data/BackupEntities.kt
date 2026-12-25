package com.quint.docscanner.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Where an archive is backed up to, and how that is going. An archive without a row has no backup. */
@Entity(tableName = "backup_location")
data class BackupLocationEntity(
    @PrimaryKey
    val archiveUri: String,
    val locationUri: String,
    /** Tells whose backup it is. A new phone receives this row from the old one, but not its id. */
    val backupId: String,
    /** Taken once, because the location may be unreachable when the name is shown. */
    val name: String?,
    val allowsMobileData: Boolean = false,
    /** When a run last found or left nothing to do. */
    val lastSuccessAt: Long? = null,
    /** What went wrong in the last run, as the name of a `BackupProblem`. */
    val problem: String? = null,
    /** The folder colours in the last saved data file, to notice when they change. */
    val savedFolderColors: String? = null
)

/**
 * The copy of a document that the app has put, or is about to put, in a backup location. It is kept
 * when the user removes the location, to recognise the app's own files if they choose it again.
 */
@Entity(tableName = "backed_up_document", primaryKeys = ["locationUri", "documentId"])
data class BackedUpDocumentEntity(
    val locationUri: String,
    /** The id of the [DocumentMetadataEntity], which stays the same when a document is renamed. */
    val documentId: Long,
    /** Folder, name and modification time that the document had in the archive when it was copied. */
    val folderName: String,
    val name: String,
    val sourceModifiedAt: Long?,
    /** Where the copy is, relative to the backup location. It can differ from folder and name. */
    val path: String,
    val size: Long,
    /**
     * Whether the copy is known to be there. If not, a file at [path] is the app's only if it has
     * exactly this [size]: the app was stopped after naming it, or the location was chosen again.
     */
    val isComplete: Boolean,
    /** An older copy, kept until the data file names the new one. */
    val previousPath: String? = null,
    /** `updatedAt` of the document when its details were last saved in the data file. */
    val savedDetailsAt: Long? = null
) {
    /** Whether the PDF of [document] is in the backup location under its current name. */
    fun holdsFileOf(document: DocumentMetadataEntity) = isComplete &&
        folderName == document.folderName &&
        name == document.name &&
        sourceModifiedAt == document.fileLastModifiedAt

    fun isUpToDateWith(document: DocumentMetadataEntity) =
        holdsFileOf(document) && savedDetailsAt == document.updatedAt
}
