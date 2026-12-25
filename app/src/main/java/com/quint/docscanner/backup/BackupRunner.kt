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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
            val location = archiveUri?.let { backupDao.location(it) }
            location == null || !identity.owns(location) || run(location)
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
            savedData = storage.readData()
            if (savedData != null && savedData?.backupId != backupId) {
                throw BackupException(BackupProblem.OTHER_BACKUP)
            }
            storage.finishData()
            // Read once. What changes from here on starts another run.
            val folderColors = database.folderMetadataDao().listForArchive(location.archiveUri)
            val documents = database.documentMetadataDao().listForArchive(location.archiveUri).sortedBy { it.id }
            val folders = archiveFolders(folderColors)
            backupDao.documents(location.locationUri).associateByTo(copies) { it.documentId }
            // Before the first PDF, so that no other phone takes the folder for an empty one.
            if (savedData == null) saveData(folders, documents)

            var allCopied = true
            var uploads = 0
            for (document in documents) {
                if (copies[document.id].isWhole(document)) continue
                if (!isLocationStillChosen()) return
                try {
                    upload(document)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: DocumentGoneException) {
                    continue
                } catch (error: Exception) {
                    Log.w(TAG, "Could not back up a document: ${error.javaClass.simpleName}")
                    storage.checkReachable()
                    allCopied = false
                    continue
                }
                if (++uploads % UPLOADS_BETWEEN_SAVES == 0) saveData(folders, documents)
            }
            if (!isLocationStillChosen()) return
            saveData(folders, documents)
            deletePreviousCopies()
            backupDao.setSavedFolderColors(location.archiveUri, location.locationUri, folderColors.signature())
            if (!allCopied) throw BackupException(BackupProblem.DOCUMENTS_FAILED)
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

        /** Also looks at the file itself, which may have been damaged or deleted in the location. */
        private suspend fun BackedUpDocumentEntity?.isWhole(document: DocumentMetadataEntity): Boolean {
            if (this == null || !holdsFileOf(document)) return false
            val file = storage.find(path) ?: return false
            return file.size == null || file.size == size
        }

        private suspend fun upload(document: DocumentMetadataEntity) {
            open(document).use { source ->
                val existing = copies[document.id]
                val planned = plan(document, existing)
                var isPlanStored = false
                var size = 0L
                val file = try {
                    storage.write(
                        planned.path,
                        // A file system that ignores case cannot hold both names at once.
                        replacing = planned.previousPath?.takeIf { it.equals(planned.path, ignoreCase = true) },
                        beforePublishing = {
                            existing?.let { deleteSuperseded(it, planned) }
                            // If the app is stopped from here on, the next run knows a file at that
                            // path as its own and may replace it.
                            putCopy(planned)
                            isPlanStored = true
                        }
                    ) { output -> source.copyWhileActive(output).also { size = it } }
                } catch (error: Exception) {
                    // Without a file there, the path is free for one of the user's own again.
                    if (isPlanStored) withContext(NonCancellable) { withdraw(planned, existing) }
                    throw error
                }
                putCopy(
                    planned.copy(
                        path = "${folderOf(planned.path)}/${file.name}",
                        size = size,
                        isComplete = true
                    )
                )
            }
        }

        private suspend fun withdraw(planned: BackedUpDocumentEntity, existing: BackedUpDocumentEntity?) {
            if (runCatching { storage.isMissing(planned.path) }.getOrDefault(false)) {
                if (existing != null) {
                    putCopy(existing)
                } else {
                    backupDao.deleteDocument(planned.locationUri, planned.documentId)
                    copies -= planned.documentId
                }
            }
        }

        private suspend fun open(document: DocumentMetadataEntity): InputStream = try {
            resolver.openInputStream(document.documentUri.toUri())
                ?: throw IllegalStateException("The storage provider did not open the document")
        } catch (error: Exception) {
            // Renamed or deleted since the run has started. The change itself starts another one.
            val current = database.documentMetadataDao().findByUri(location.archiveUri, document.documentUri)
            if (current == null) throw DocumentGoneException()
            throw error
        }

        /** Chooses where the new copy goes, and keeps in mind the good one that it will replace. */
        private suspend fun plan(
            document: DocumentMetadataEntity,
            existing: BackedUpDocumentEntity?
        ): BackedUpDocumentEntity {
            val folder = copies.values.firstOrNull { it.folderName == document.folderName }
                ?.let { folderOf(it.path) }
                .let { storage.ensureFolder(it ?: document.folderName) }

            val keepsPath = existing != null && folderOf(existing.path) == folder &&
                existing.folderName == document.folderName && existing.name == document.name
            val previousPath =
                if (keepsPath || existing?.isComplete != true) existing?.previousPath else existing.path
            val path =
                if (keepsPath) existing.path
                else "$folder/${uniqueName(document.name, takenNames(folder, document.id, previousPath))}"
            return BackedUpDocumentEntity(
                locationUri = location.locationUri,
                documentId = document.id,
                folderName = document.folderName,
                name = document.name,
                sourceModifiedAt = document.fileLastModifiedAt,
                path = path,
                size = 0,
                isComplete = false,
                previousPath = previousPath.takeIf { it != path }
            )
        }

        /** Deletes the copies of [existing] that [planned] no longer remembers. */
        private suspend fun deleteSuperseded(existing: BackedUpDocumentEntity, planned: BackedUpDocumentEntity) {
            listOfNotNull(existing.path, existing.previousPath)
                .filter { it != planned.path && it != planned.previousPath }
                .forEach { storage.delete(it) }
        }

        /** Names of the user's own files and of other documents' copies. */
        private suspend fun takenNames(folder: String, documentId: Long, previousPath: String?): List<String> {
            val present = storage.namesIn(folder)
                .filterNot { "$folder/$it" == previousPath }
            val planned = copies.values.filter { it.documentId != documentId }
                .flatMap { listOfNotNull(it.path, it.previousPath) }
                .filter { folderOf(it) == folder }
                .map(::nameOf)
            return present + planned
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

        /** Null while no copy is there. A file at the final path is always whole. */
        private suspend fun entryFor(document: DocumentMetadataEntity, copy: BackedUpDocumentEntity): BackupDocument? {
            val file = listOfNotNull(copy.path, copy.previousPath).firstNotNullOfOrNull { path ->
                storage.find(path)?.let { path to (it.size ?: copy.size) }
            } ?: return null
            val isCurrent = copy.holdsFileOf(document)
            return BackupDocument(
                id = document.id,
                folder = document.folderName,
                name = document.name,
                path = file.first,
                size = file.second,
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

    companion object {
        private const val TAG = "BackupRunner"
        private const val UPLOADS_BETWEEN_SAVES = 20
        private val oneAtATime = Mutex()

        private suspend fun InputStream.copyWhileActive(output: OutputStream): Long {
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = read(buffer)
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
