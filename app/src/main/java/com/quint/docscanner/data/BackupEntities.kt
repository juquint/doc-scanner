package com.quint.docscanner.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.concurrent.TimeUnit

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
    /** The technical cause of [problem], if there is one. */
    val problemDetail: String? = null,
    /** The folder colours in the last saved data file, to notice when they change. */
    val savedFolderColors: String? = null,
    /** Since when documents have been waiting without a successful run. Null if none are known to. */
    val waitingSince: Long? = null,
    /**
     * Whose backup is there and still has to be put into the archive, or null. The data file stays
     * that of the other phone until then, so that an abandoned restore changes nothing.
     */
    val restoresFrom: String? = null,
    /** The documents whose PDFs were missing when the backup was restored, one per line. */
    val missingDocuments: String? = null,
    /** Which version of the backup page the last run left there. Null if it could not, or before the first. */
    val savedPageVersion: String? = null
) {
    /**
     * The [BackedUpDocumentEntity.locationUri] of this backup's copies. Until a restore is finished,
     * they have a key of their own: the files in the location still belong to another backup, perhaps
     * to that of another archive on this phone, whose copies are stored under [locationUri].
     */
    val copiesKey: String get() = if (restoresFrom == null) locationUri else "restore into $archiveUri"
}

/**
 * The copy of a document that the app has put, or is about to put, in a backup location. It is kept
 * when the user removes the location, to recognise the app's own files if they choose it again.
 */
@Entity(tableName = "backed_up_document", primaryKeys = ["locationUri", "documentId"])
data class BackedUpDocumentEntity(
    /** See [BackupLocationEntity.copiesKey]. */
    val locationUri: String,
    /**
     * The id of the [DocumentMetadataEntity], which stays the same when a document is renamed or moved. Negative
     * for what was in the trash of a restored backup, because the document was never in this archive.
     */
    val documentId: Long,
    /** Folder, name and modification time that the document had in the archive when it was copied. */
    val folderName: String,
    val name: String,
    val sourceModifiedAt: Long?,
    /** The copy, or null if there is none. */
    @Embedded
    val file: CopiedFile?,
    /**
     * Whether [file] is known to be there. If not, the app was stopped while naming it, or the user
     * has chosen the location again. The next run then looks.
     */
    val isComplete: Boolean,
    /**
     * An older copy, kept until the data file names the new one and it can be deleted. While a copy is
     * renamed or moved, the place that it leaves.
     */
    @Embedded(prefix = "previous_")
    val previous: CopiedFile? = null,
    /** `updatedAt` of the document when its details were last saved in the data file. */
    val savedDetailsAt: Long? = null,
    /**
     * When [file] was to be moved to the trash, because the document was deleted on the phone. Stored
     * before the move, and kept if that fails, until the copy has to be renamed first: only [isInTrash]
     * says that it is there.
     */
    val trashedAt: Long? = null
) {
    val isInTrash get() = isComplete && trashedAt != null

    /** Whether there is something of a document that no longer exists to move to the trash. */
    val canGoToTrash get() = !isInTrash && (file != null || previous != null)

    /** Whether an older copy is left beside the current one. */
    val hasLeftover get() = isComplete && previous != null

    fun isExpired(now: Long) = expiresAt?.let { it <= now } == true

    /** When it has been in the trash for long enough. Null if it is not there. */
    val expiresAt get() = trashedAt?.takeIf { isInTrash }?.plus(TimeUnit.DAYS.toMillis(DAYS_IN_TRASH))

    /** Whether the PDF of [document] is in the backup location under its current name. */
    fun holdsFileOf(document: DocumentMetadataEntity) = isComplete &&
        folderName == document.folderName &&
        name == document.name &&
        sourceModifiedAt == document.fileLastModifiedAt

    fun isUpToDateWith(document: DocumentMetadataEntity) =
        holdsFileOf(document) && savedDetailsAt == document.updatedAt

    companion object {
        const val DAYS_IN_TRASH = 30L
    }
}

/** A document of the backup that is being restored and is not in the archive yet. */
@Entity(tableName = "unrestored_document", primaryKeys = ["copiesKey", "path"])
data class UnrestoredDocumentEntity(
    /** See [BackupLocationEntity.copiesKey]. */
    val copiesKey: String,
    /** Where its PDF is, relative to the backup location. */
    val path: String,
    /** Folder and name, for the user. */
    val title: String,
    /** With [updatedAt], tells whether the backup still has the same document there. */
    val size: Long,
    val updatedAt: Long,
    val state: UnrestoredState = UnrestoredState.UNDECIDED,
    /**
     * A run begins with the lowest. Each try gets the highest before it starts, so that a document
     * that ends the run in whatever way does not hold up the others. See also `BackupDao.putFirst`.
     */
    val turn: Long = 0,
    /** How many runs began with this document and took too long, so that Android stopped them while fetching it. */
    val stoppedRuns: Int = 0
) {
    fun isSameAs(other: UnrestoredDocumentEntity) =
        path == other.path && size == other.size && updatedAt == other.updatedAt
}

/** Stored by name. */
enum class UnrestoredState {
    /** Not tried yet, or cut short, for example because the connection was lost. */
    UNDECIDED,

    /**
     * Fetching its PDF failed while the backup location and the archive answered, or two runs that began
     * with it were stopped while fetching it.
     */
    FAILED,

    /** Its PDF is no longer in the backup location. This does not hold up the restore. */
    GONE,

    /** The user goes on without it. */
    SKIPPED
}

/** The documents whose current PDF or details are not among [copies]. */
fun List<DocumentMetadataEntity>.waitingFor(copies: List<BackedUpDocumentEntity>): List<DocumentMetadataEntity> {
    val copyOf = copies.associateBy { it.documentId }
    return filterNot { copyOf[it.id]?.isUpToDateWith(it) == true }
}

/**
 * A PDF that the app has put in a backup location. A file with another size at [path] is not the
 * app's: the user has changed it or put it there, so it must stay. If the storage provider reports
 * no sizes, the app trusts the path of a complete or previous copy, and makes a new one beside an
 * incomplete one.
 */
data class CopiedFile(
    /** Relative to the backup location. It can differ from the document's folder and name. */
    val path: String,
    val size: Long
)
