package com.quint.docscanner.backup

import android.content.Context
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import com.quint.docscanner.backup.BackupStorage.Companion.folderOf
import com.quint.docscanner.backup.BackupStorage.Companion.nameOf
import com.quint.docscanner.backup.BackupStorage.Companion.uniqueName
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.BackedUpDocumentEntity
import com.quint.docscanner.data.BackupLocationEntity
import com.quint.docscanner.data.DocumentMetadataEntity
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderMetadataEntity
import com.quint.docscanner.data.hasLastingAccess
import com.quint.docscanner.data.listEntriesIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate

/**
 * Brings the backup location up to date with the archive. It reads the documents the app knows from
 * its database, so an archive that cannot be read never looks like one without documents.
 */
class BackupRunner(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val database = ArchiveDatabase.getInstance(appContext)
    private val backupDao = database.backupDao()
    private val identity = BackupIdentity(appContext)
    private val archiveRootUri = ArchiveRepository(appContext).archiveRootUri

    /** False if something is left to do and it is worth trying again later. */
    suspend fun run(): Boolean = withContext(Dispatchers.IO) {
        oneAtATime.withLock {
            val archiveUri = archiveRootUri.first()?.toString()
            val location = archiveUri?.let { backupDao.ownLocation(it, identity) }
            location == null || run(location)
        }
    }

    private suspend fun run(location: BackupLocationEntity): Boolean {
        val storage = BackupStorage(resolver, location.locationUri.toUri())
        val problem = try {
            Run(location, storage).backUp()
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Only the types are logged, because messages can contain names of documents.
            Log.w(TAG, "Backup incomplete: ${error.javaClass.simpleName}, ${error.cause?.javaClass?.simpleName}")
            (error as? BackupException)?.problem ?: storage.whyItFailed()
        }
        if (problem == null) {
            backupDao.setSuccess(location.archiveUri, location.locationUri, System.currentTimeMillis())
        } else {
            backupDao.setProblem(location.archiveUri, location.locationUri, problem.name)
        }
        return problem == null
    }

    private suspend fun BackupStorage.whyItFailed(): BackupProblem = try {
        checkReachable()
        BackupProblem.NOT_WRITABLE
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        BackupProblem.NOT_REACHABLE
    }

    private inner class Run(private val location: BackupLocationEntity, private val storage: BackupStorage) {
        private val backupId = location.backupId
        private val copies = mutableMapOf<Long, BackedUpDocumentEntity>()
        private var savedData: BackupData? = null

        suspend fun backUp() {
            if (!resolver.hasLastingAccess(location.locationUri.toUri())) {
                throw BackupException(BackupProblem.ACCESS_LOST)
            }
            savedData = readData()
            if (savedData != null && savedData?.backupId != backupId) {
                throw BackupException(BackupProblem.OTHER_BACKUP)
            }
            if (savedData != null) storage.finishData()
            // Read once. What changes from here on starts another run.
            val folderColors = database.folderMetadataDao().listForArchive(location.archiveUri)
            val documents = database.documentMetadataDao().listForArchive(location.archiveUri).sortedBy { it.id }
            val folders = archiveFolders(folderColors)
            backupDao.documents(location.locationUri).associateByTo(copies) { it.documentId }
            documents.forEach { document -> copies[document.id]?.let { putCopy(checked(it)) } }
            // Before the first PDF, so that no other phone takes the folder for an empty one.
            if (savedData == null) saveData(folders, documents)

            var problem: BackupProblem? = null
            var uploads = 0
            for (document in documents) {
                if (copies[document.id]?.holdsFileOf(document) == true) continue
                if (!isLocationStillChosen()) return
                try {
                    upload(document)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: DocumentGoneException) {
                    continue
                } catch (_: DocumentNotReadableException) {
                    problem = problem ?: BackupProblem.DOCUMENTS_FAILED
                    continue
                } catch (error: Exception) {
                    Log.w(TAG, "Could not back up a document: ${error.javaClass.simpleName}")
                    storage.checkReachable()
                    problem = BackupProblem.NOT_WRITABLE
                    continue
                }
                if (++uploads % UPLOADS_BETWEEN_SAVES == 0) saveData(folders, documents)
            }
            if (!isLocationStillChosen()) return
            saveData(folders, documents)
            deletePreviousCopies()
            backupDao.setSavedFolderColors(location.archiveUri, location.locationUri, folderColors.signature())
            if (problem != null) throw BackupException(problem)
        }

        private suspend fun readData(): BackupData? = try {
            storage.readData()
        } catch (error: IOException) {
            storage.checkReachable()
            throw BackupException(BackupProblem.DATA_NOT_READABLE, error)
        }

        private suspend fun isLocationStillChosen() =
            backupDao.location(location.archiveUri)?.locationUri == location.locationUri

        /** Listed, because the database neither knows every empty folder nor notices when one is deleted. */
        private fun archiveFolders(colors: List<FolderMetadataEntity>): List<BackupFolder> {
            val colorOf = colors.associate { it.folderName to it.color }
            val listing = try {
                val treeUri = location.archiveUri.toUri()
                resolver.listEntriesIn(
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                )
            } catch (error: Exception) {
                throw BackupException(BackupProblem.ARCHIVE_UNAVAILABLE, error)
            }
            if (!listing.isComplete) throw BackupException(BackupProblem.ARCHIVE_UNAVAILABLE)
            return listing.entries.filter { it.isDirectory }.map { it.name }.sorted().map { name ->
                BackupFolder(name, FolderColor.of(colorOf[name]))
            }
        }

        /**
         * Compares what is stored about a copy with the file in the location. Afterwards a complete copy
         * is there and whole, and at the path of an incomplete one there is nothing of the app's.
         */
        private suspend fun checked(copy: BackedUpDocumentEntity): BackedUpDocumentEntity {
            val file = storage.find(copy.path)
            return when {
                copy.isComplete && file != null && (file.size == null || file.size == copy.size) -> copy
                // Cut off or changed in the location, where only the phone may change it.
                copy.isComplete -> {
                    if (file != null) storage.delete(copy.path)
                    copy.copy(isComplete = false, size = NO_FILE)
                }
                else -> copy.copy(isComplete = file?.size == copy.size)
            }
        }

        private suspend fun upload(document: DocumentMetadataEntity) {
            open(document).use { source ->
                val existing = copies[document.id]
                // The good copy that the new one replaces. It stays until the data file names the new one.
                val previousPath = existing?.let { if (it.isComplete) it.path else it.previousPath }
                val path = choosePath(document, previousPath)
                // The two cannot be there at once. A file system may ignore case.
                val makesRoom = previousPath.equals(path, ignoreCase = true)
                val older = existing?.previousPath?.takeIf { it != previousPath }
                var copy = BackedUpDocumentEntity(
                    locationUri = location.locationUri,
                    documentId = document.id,
                    folderName = document.folderName,
                    name = document.name,
                    sourceModifiedAt = document.fileLastModifiedAt,
                    path = path,
                    size = NO_FILE,
                    isComplete = false,
                    previousPath = previousPath.takeUnless { makesRoom }
                )
                val file = storage.write(
                    path,
                    replaces = listOfNotNull(older, previousPath.takeIf { makesRoom }),
                    beforeNaming = { size ->
                        // If the app is stopped from here on, the next run recognises the file.
                        copy = copy.copy(size = size)
                        putCopy(copy)
                    }
                ) { output -> source.copyWhileActive(output) }
                putCopy(copy.copy(path = "${folderOf(path)}/${file.name}", isComplete = true))
            }
        }

        private suspend fun open(document: DocumentMetadataEntity): InputStream = try {
            resolver.openInputStream(document.documentUri.toUri())
                ?: throw IllegalStateException("The storage provider did not open the document")
        } catch (error: Exception) {
            // Renamed or deleted since the run has started. The change itself starts another one.
            val current = database.documentMetadataDao().findByUri(location.archiveUri, document.documentUri)
            throw if (current == null) DocumentGoneException() else DocumentNotReadableException(error)
        }

        /** Avoids the user's own files and other documents' copies, but may be [previousPath]. */
        private suspend fun choosePath(document: DocumentMetadataEntity, previousPath: String?): String {
            val folder = copies.values.firstOrNull { it.folderName == document.folderName }
                ?.let { folderOf(it.path) }
                .let { storage.ensureFolder(it ?: document.folderName) }
            val present = storage.namesIn(folder).filterNot { "$folder/$it" == previousPath }
            val planned = copies.values.filter { it.documentId != document.id }
                .flatMap { listOfNotNull(it.path, it.previousPath) }
                .filter { folderOf(it) == folder }
                .map(::nameOf)
            return "$folder/${uniqueName(document.name, present + planned)}"
        }

        private suspend fun putCopy(copy: BackedUpDocumentEntity) {
            backupDao.putDocument(copy)
            copies[copy.documentId] = copy
        }

        /** Writes the data file unless it says the same already. */
        private suspend fun saveData(folders: List<BackupFolder>, documents: List<DocumentMetadataEntity>) {
            val entries = documents.mapNotNull { document -> copies[document.id]?.let { entryFor(document, it) } }
            val data = BackupData(backupId, folders, entries)
            if (data != savedData) {
                storage.writeData(data, Instant.now())
                savedData = data
            }
            val savedAt = documents.associate { it.id to it.updatedAt }
            val changed = entries.mapNotNull { entry ->
                copies.getValue(entry.id).takeIf { it.savedDetailsAt != savedAt[entry.id] }
                    ?.copy(savedDetailsAt = savedAt[entry.id])
            }
            backupDao.putDocuments(changed)
            changed.associateByTo(copies) { it.documentId }
        }

        /** Null while no copy is there. */
        private suspend fun entryFor(document: DocumentMetadataEntity, copy: BackedUpDocumentEntity): BackupDocument? {
            val path = if (copy.isComplete) copy.path else copy.previousPath ?: return null
            val file = storage.find(path) ?: return null
            val isCurrent = copy.holdsFileOf(document)
            return BackupDocument(
                id = document.id,
                folder = document.folderName,
                name = document.name,
                path = path,
                size = file.size ?: copy.size,
                documentDate = document.documentDateEpochDay?.let(LocalDate::ofEpochDay),
                kind = document.kind,
                sender = document.sender,
                addedAt = document.createdAt,
                updatedAt = document.updatedAt,
                fileModifiedAt = copy.sourceModifiedAt.takeIf { isCurrent },
                isOutdated = !isCurrent
            )
        }

        /** Only after the data file names the new copies, so that it never points to a missing one. */
        private suspend fun deletePreviousCopies() {
            copies.values.filter { it.isComplete && it.previousPath != null }.forEach { copy ->
                storage.delete(copy.previousPath!!)
                putCopy(copy.copy(previousPath = null))
            }
        }
    }

    private class DocumentGoneException : Exception()
    private class DocumentNotReadableException(cause: Exception) : Exception(cause)

    companion object {
        private const val TAG = "BackupRunner"
        private const val UPLOADS_BETWEEN_SAVES = 20
        private val oneAtATime = Mutex()

        private suspend fun InputStream.copyWhileActive(output: OutputStream): Long {
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = try {
                    read(buffer)
                } catch (error: IOException) {
                    throw DocumentNotReadableException(error)
                }
                if (count < 0) return total
                output.write(buffer, 0, count)
                total += count
            }
        }
    }
}

/** What to compare to notice that a folder was added or has changed its colour. */
internal fun List<FolderMetadataEntity>.signature(): String =
    sortedBy { it.folderName }.joinToString("\n") { "${it.folderName}/${it.color}" }
