package com.quint.docscanner.backup

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import com.quint.docscanner.backup.BackupStorage.Companion.nameOf
import com.quint.docscanner.backup.BackupStorage.Companion.uniqueName
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.BackedUpDocumentEntity
import com.quint.docscanner.data.BackupLocationEntity
import com.quint.docscanner.data.CopiedFile
import com.quint.docscanner.data.DocumentMetadataEntity
import com.quint.docscanner.data.FolderMetadataEntity
import com.quint.docscanner.data.ListedEntry
import com.quint.docscanner.data.UnrestoredState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream

/**
 * Puts what another phone or archive has backed up into the archive. Nothing that is in the archive
 * already is overwritten. Each step can be repeated after an interruption: a document is done when the
 * database knows its copy, and a PDF that arrived just before that is recognised by its content.
 */
internal class BackupRestorer(
    private val resolver: ContentResolver,
    private val database: ArchiveDatabase,
    private val location: BackupLocationEntity,
    private val storage: BackupStorage,
    private val archive: BackupStorage
) {
    private val backupDao = database.backupDao()
    private val metadataDao = database.documentMetadataDao()
    private val folderDao = database.folderMetadataDao()

    /** Paths of the copies whose documents are in the archive by now. */
    suspend fun restoredPaths(): Set<String> =
        backupDao.documents(location.copiesKey).mapNotNull { it.file?.path }.toSet()

    /** A folder that is there already keeps its colour, if the app knows one for it. */
    suspend fun restoreFolders(folders: List<BackupFolder>) {
        archive.forgetListings()
        for (folder in folders) {
            val before = archive.folderNames()
            val name = archive.ensureFolder(folder.name)
            val hasColor = folderDao.listForArchive(location.archiveUri).any { it.folderName == name }
            if (name !in before || !hasColor) {
                folderDao.upsert(FolderMetadataEntity(location.archiveUri, name, folder.color.name))
            }
        }
    }

    /** False if the PDF is no longer in the backup. */
    suspend fun restore(document: BackupDocument): Boolean {
        val source = storage.find(document.path)?.takeUnless { it.size == 0L } ?: return false
        // The user may have added something to the folder since the last document.
        archive.forgetListings()
        val folder = archive.ensureFolder(document.folder)
        val existing = findSame(source, document, folder)
        val file = existing ?: archive.write("$folder/${uniqueName(document.name, archive.namesIn(folder))}") { output ->
            val size = open(source.uri).use { input ->
                input.forEachBlock { buffer, count -> output.write(buffer, 0, count) }
            }
            if (source.size != null && size != source.size) throw IOException("Read $size of ${source.size} bytes")
            size
        }
        store(document, source, folder, file, isNew = existing == null)
        return true
    }

    /**
     * The document itself, if it has survived on the phone or arrived in a run that was then stopped.
     * It may have a number in its name.
     */
    private suspend fun findSame(source: ListedEntry, document: BackupDocument, folder: String): ListedEntry? {
        val restored = backupDao.documents(location.copiesKey).map { it.documentId }.toSet()
        val taken = metadataDao.listForArchive(location.archiveUri).filter { it.id in restored }
            .map { it.documentUri }.toSet()
        val numbered = document.name.substringBeforeLast('.') + " ("
        return archive.filesIn(folder)
            .filter { it.name.equals(document.name, ignoreCase = true) || it.name.startsWith(numbered, ignoreCase = true) }
            .filter { it.size != null && it.size == source.size && it.uri.toString() !in taken }
            // The one with the very same name first: its numbered neighbour may be a document of its own.
            .sortedByDescending { it.name.equals(document.name, ignoreCase = true) }
            .firstOrNull { hasSameContent(it.uri, source.uri) }
    }

    private suspend fun hasSameContent(first: Uri, second: Uri): Boolean = open(first).use { one ->
        open(second).use { other ->
            val a = ByteArray(BLOCK)
            val b = ByteArray(BLOCK)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = one.readNBytes(a, 0, BLOCK)
                if (count != other.readNBytes(b, 0, BLOCK)) return false
                if (count == 0) return true
                if (!a.contentEquals(b)) return false
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
    }

    /** The details and the copy at once, so that the document counts as restored only with both. */
    private suspend fun store(
        document: BackupDocument,
        source: ListedEntry,
        folder: String,
        file: ListedEntry,
        isNew: Boolean
    ) = database.withTransaction {
        val uri = file.uri.toString()
        val existing = metadataDao.findByUri(location.archiveUri, uri)
        if (isNew || existing == null) {
            metadataDao.insertReplacing(
                DocumentMetadataEntity(
                    archiveUri = location.archiveUri,
                    documentUri = uri,
                    name = file.name,
                    folderName = folder,
                    documentDateEpochDay = document.documentDate?.toEpochDay(),
                    createdAt = document.addedAt,
                    createdAtFromFile = false,
                    updatedAt = document.updatedAt,
                    fileLastModifiedAt = file.lastModified,
                    kind = document.kind,
                    sender = document.sender
                )
            )
        } else {
            metadataDao.update(existing.filledFrom(document).copy(fileLastModifiedAt = file.lastModified))
        }
        val restored = checkNotNull(metadataDao.findByUri(location.archiveUri, uri))
        backupDao.putDocument(
            BackedUpDocumentEntity(
                locationUri = location.copiesKey,
                documentId = restored.id,
                folderName = document.folder,
                name = if (document.isOutdated) nameOf(document.path) else document.name,
                sourceModifiedAt = file.lastModified,
                file = CopiedFile(document.path, source.size ?: document.size),
                isComplete = true
            )
        )
        backupDao.deleteUnrestored(location.copiesKey, document.path)
    }

    /**
     * Deletes what an interrupted run has left in the folders of [skipped] documents. No other run
     * looks there again.
     */
    suspend fun tidyUpAfter(skipped: List<BackupDocument>) {
        archive.forgetListings()
        skipped.map { it.folder }.distinct().forEach { archive.deleteUnfinishedIn(archive.ensureFolder(it)) }
    }

    /** What the user has entered on this phone stays. */
    private fun DocumentMetadataEntity.filledFrom(document: BackupDocument): DocumentMetadataEntity {
        val hasDetails = documentDateEpochDay != null || kind != null || sender != null
        return copy(
            documentDateEpochDay = documentDateEpochDay ?: document.documentDate?.toEpochDay(),
            kind = kind ?: document.kind,
            sender = sender ?: document.sender,
            createdAt = if (createdAtFromFile) document.addedAt else createdAt,
            createdAtFromFile = false,
            updatedAt = if (hasDetails) updatedAt else document.updatedAt
        )
    }

    /**
     * The backup is in the archive. Its trash belongs to this phone from now on, under ids that no
     * document gets. [missing] names the documents whose PDFs were no longer there. A PDF that the user
     * goes on without stays where it is, even if the trash lists it too.
     */
    suspend fun finish(trash: List<TrashedDocument>, missing: List<String>) = database.withTransaction {
        val known = backupDao.documents(location.copiesKey)
        val paths = known.mapNotNull { it.file?.path }.toSet() +
            backupDao.unrestored(location.copiesKey).filter { it.state == UnrestoredState.SKIPPED }.map { it.path }
        val lowest = minOf(0L, known.minOfOrNull { it.documentId } ?: 0L)
        backupDao.putDocuments(
            trash.filterNot { it.path in paths }.mapIndexed { index, trashed ->
                trashed.copy(id = lowest - 1 - index).asCopyIn(location.copiesKey)
            }
        )
        backupDao.setMissingDocuments(
            location.archiveUri, location.locationUri, missing.joinToString("\n").ifEmpty { null }
        )
    }

    private fun open(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw IOException("The storage provider did not open a PDF")

    private suspend fun InputStream.forEachBlock(use: (ByteArray, Int) -> Unit): Long {
        val buffer = ByteArray(BLOCK)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = read(buffer)
            if (count < 0) return total
            use(buffer, count)
            total += count
        }
    }

    private companion object {
        const val BLOCK = 64 * 1024
    }
}

/** The next run checks whether the file is there. */
internal fun TrashedDocument.asCopyIn(locationUri: String) = BackedUpDocumentEntity(
    locationUri = locationUri,
    documentId = id,
    folderName = folder,
    name = name,
    sourceModifiedAt = null,
    file = CopiedFile(path, size),
    isComplete = false,
    trashedAt = trashedAt
)
