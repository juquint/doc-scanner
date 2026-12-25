package com.quint.docscanner.backup

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import com.quint.docscanner.backup.BackupStorage.Companion.folderOf
import com.quint.docscanner.backup.BackupStorage.Companion.uniqueName
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.BackedUpDocumentEntity
import com.quint.docscanner.data.BackupLocationEntity
import com.quint.docscanner.data.CopiedFile
import com.quint.docscanner.data.DocumentMetadataEntity
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderMetadataEntity
import com.quint.docscanner.data.hasLastingAccess
import com.quint.docscanner.data.listAllEntriesIn
import com.quint.docscanner.data.rootOf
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

    /**
     * False if something is left to do and it is worth trying again later. [onUpload] is called before
     * each document with its number and how many there are in this run.
     */
    suspend fun run(onUpload: suspend (number: Int, total: Int) -> Unit = { _, _ -> }): Boolean = withContext(Dispatchers.IO) {
        oneAtATime.withLock {
            val archiveUri = archiveRootUri.first()?.toString()
            val location = archiveUri?.let { backupDao.ownLocation(it, identity) }
            location == null || run(location, onUpload)
        }
    }

    private suspend fun run(
        location: BackupLocationEntity,
        onUpload: suspend (number: Int, total: Int) -> Unit
    ): Boolean {
        val storage = BackupStorage(resolver, location.locationUri.toUri())
        var detail: String? = null
        val problem = try {
            Run(location, storage).backUp(onUpload)
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Only the types are logged, because messages can contain names of documents.
            Log.w(TAG, "Backup incomplete: ${error.javaClass.simpleName}, ${error.cause?.javaClass?.simpleName}")
            detail = error.technicalCause()
            (error as? BackupException)?.problem ?: storage.whyItFailed()
        }
        if (problem == null) {
            backupDao.setSuccess(location.archiveUri, location.locationUri, System.currentTimeMillis())
        } else {
            backupDao.setProblem(location.archiveUri, location.locationUri, problem.name, detail)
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

        suspend fun backUp(onUpload: suspend (number: Int, total: Int) -> Unit) {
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
            findCopies()
            // Before the first PDF, so that no other phone takes the folder for an empty one.
            if (savedData == null) saveData(folders, documents)
            if (copies.values.any { it.isComplete && it.previous != null }) {
                // The last run could not do this, because it was interrupted or a file was still open.
                saveData(folders, documents)
                deletePreviousCopies()
            }

            var problem: BackupProblem? = null
            var firstError: Exception? = null
            var uploads = 0
            val waiting = documents.filterNot { copies[it.id]?.holdsFileOf(it) == true }
            for ((index, document) in waiting.withIndex()) {
                if (!isLocationStillChosen()) return
                onUpload(index + 1, waiting.size)
                try {
                    upload(document)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: DocumentGoneException) {
                    continue
                } catch (error: DocumentNotReadableException) {
                    problem = problem ?: BackupProblem.DOCUMENTS_FAILED
                    firstError = firstError ?: error
                    continue
                } catch (error: Exception) {
                    Log.w(TAG, "Could not back up a document: ${error.javaClass.simpleName}")
                    val described = IOException("Document ${index + 1} of ${waiting.size}", error)
                    try {
                        storage.checkReachable()
                    } catch (_: IOException) {
                        throw BackupException(BackupProblem.NOT_REACHABLE, described)
                    }
                    problem = BackupProblem.NOT_WRITABLE
                    firstError = firstError ?: described
                    continue
                }
                if (++uploads % UPLOADS_BETWEEN_SAVES == 0) saveData(folders, documents)
            }
            if (!isLocationStillChosen()) return
            saveData(folders, documents)
            deletePreviousCopies()
            backupDao.setSavedFolderColors(location.archiveUri, location.locationUri, folderColors.signature())
            if (problem != null) throw BackupException(problem, firstError)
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
        private suspend fun archiveFolders(colors: List<FolderMetadataEntity>): List<BackupFolder> {
            val colorOf = colors.associate { it.folderName to it.color }
            val entries = try {
                resolver.listAllEntriesIn(rootOf(location.archiveUri.toUri()))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                throw BackupException(BackupProblem.ARCHIVE_UNAVAILABLE, error)
            }
            return entries.filter { it.isDirectory }.map { it.name }.sorted().map { name ->
                BackupFolder(name, FolderColor.of(colorOf[name]))
            }
        }

        /**
         * Fills [copies] with what is really there: a complete copy and each previous one is the app's
         * own file, and an incomplete one has no [BackedUpDocumentEntity.file].
         */
        private suspend fun findCopies() {
            backupDao.documents(location.locationUri).forEach { stored ->
                val file = stored.file?.takeIf { isThere(it, orSizeUnknown = stored.isComplete) }
                val found = stored.copy(
                    file = file,
                    isComplete = file != null,
                    previous = stored.previous?.takeIf { isThere(it, orSizeUnknown = true) }
                )
                if (found == stored) copies[stored.documentId] = stored else putCopy(found)
            }
        }

        private suspend fun isThere(file: CopiedFile, orSizeUnknown: Boolean): Boolean {
            val found = storage.find(file.path) ?: return false
            return found.size?.equals(file.size) ?: orSizeUnknown
        }

        private suspend fun upload(document: DocumentMetadataEntity) {
            open(document).use { source ->
                val existing = copies[document.id]
                if (existing?.file != null && existing.previous != null) {
                    throw IOException("An older copy could not be deleted yet")
                }
                // The good copy that the new one replaces. It stays until the data file names the new one.
                val previous = existing?.file ?: existing?.previous
                val path = choosePath(document, previous)
                // The two cannot be there at once. A file system may ignore case.
                val makesRoom = previous?.path.equals(path, ignoreCase = true)
                var copy = BackedUpDocumentEntity(
                    locationUri = location.locationUri,
                    documentId = document.id,
                    folderName = document.folderName,
                    name = document.name,
                    sourceModifiedAt = document.fileLastModifiedAt,
                    file = null,
                    isComplete = false,
                    previous = previous.takeUnless { makesRoom }
                )
                var size = 0L
                val file = storage.write(
                    path,
                    replaces = previous.takeIf { makesRoom },
                    beforeNaming = {
                        size = it
                        // If the app is stopped from here on, the next run finds the file.
                        copy = copy.copy(file = CopiedFile(path, size))
                        putCopy(copy)
                    }
                ) { output -> source.copyWhileActive(output) }
                putCopy(copy.copy(file = CopiedFile("${folderOf(path)}/${file.name}", size), isComplete = true))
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

        /** Avoids the user's own files and other documents' copies, but may be that of [previous]. */
        private suspend fun choosePath(document: DocumentMetadataEntity, previous: CopiedFile?): String {
            val folder = copies.values.filter { it.folderName == document.folderName }
                .firstNotNullOfOrNull { it.file }
                ?.let { folderOf(it.path) }
                .let { storage.ensureFolder(it ?: document.folderName) }
            val present = storage.namesIn(folder).filterNot { "$folder/$it" == previous?.path }
            return "$folder/${uniqueName(document.name, present)}"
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
        private fun entryFor(document: DocumentMetadataEntity, copy: BackedUpDocumentEntity): BackupDocument? {
            val file = (if (copy.isComplete) copy.file else copy.previous) ?: return null
            val isCurrent = copy.holdsFileOf(document)
            return BackupDocument(
                id = document.id,
                folder = document.folderName,
                name = document.name,
                path = file.path,
                size = file.size,
                documentDate = document.documentDateEpochDay?.let(LocalDate::ofEpochDay),
                kind = document.kind,
                sender = document.sender,
                addedAt = document.createdAt,
                updatedAt = document.updatedAt,
                fileModifiedAt = copy.sourceModifiedAt.takeIf { isCurrent },
                isOutdated = !isCurrent
            )
        }

        /**
         * Only after the data file names the new copies, so that it never points to a missing one. A
         * file that cannot be deleted, perhaps because it is open on a PC, waits for the next run.
         */
        private suspend fun deletePreviousCopies() {
            copies.values.filter { it.isComplete }.forEach { copy ->
                val previous = copy.previous ?: return@forEach
                try {
                    storage.deleteUnchanged(previous)
                    putCopy(copy.copy(previous = null))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Could not delete an old copy: ${error.javaClass.simpleName}")
                }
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

/** For a problem that only the technical text can explain. Shown on the phone and never logged. */
private fun Throwable.technicalCause(): String? = generateSequence(this) { it.cause }
    .filterNot { it is BackupException }
    .map { error -> listOfNotNull(error.javaClass.simpleName, error.message).joinToString(": ") }
    .joinToString(" / ")
    .take(400)
    .ifEmpty { null }

/** What to compare to notice that a folder was added or has changed its colour. */
internal fun List<FolderMetadataEntity>.signature(): String =
    sortedBy { it.folderName }.joinToString("\n") { "${it.folderName}/${it.color}" }
