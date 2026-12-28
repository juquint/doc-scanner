package com.quint.docscanner.backup

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import com.quint.docscanner.backup.BackupStorage.Companion.folderOf
import com.quint.docscanner.backup.BackupStorage.Companion.nameOf
import com.quint.docscanner.backup.BackupStorage.Companion.uniqueName
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.BackedUpDocumentEntity
import com.quint.docscanner.data.BackupLocationEntity
import com.quint.docscanner.data.CopiedFile
import com.quint.docscanner.data.DocumentMetadataEntity
import com.quint.docscanner.data.FolderColor
import com.quint.docscanner.data.FolderMetadataEntity
import com.quint.docscanner.data.UnrestoredDocumentEntity
import com.quint.docscanner.data.UnrestoredState
import com.quint.docscanner.reading.ReadingScheduler
import com.quint.docscanner.reading.WorkManagerReadingScheduler
import com.quint.docscanner.data.entryAt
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
 * its database, so an archive that cannot be read never looks like one without documents. If the
 * location still holds the backup of another phone, the run first restores that into the archive.
 */
class BackupRunner(
    context: Context,
    private val patienceMillis: Long = BackupStorage.PATIENCE_MILLIS,
    readingScheduler: ReadingScheduler = WorkManagerReadingScheduler(context.applicationContext),
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val database = ArchiveDatabase.getInstance(appContext)
    private val backupDao = database.backupDao()
    private val identity = BackupIdentity(appContext)
    private val page = BackupPage(appContext)
    private val waitingClock = WaitingClock(database, currentTimeMillis)
    private val archiveRepository = ArchiveRepository(appContext, readingScheduler = readingScheduler)
    private val archiveRootUri = archiveRepository.archiveRootUri

    /** The document that the run is restoring right now, or was when it was stopped. */
    @Volatile
    private var currentTry: RestoreTry? = null

    /**
     * False if something is left to do and it is worth trying again later. [attempt] counts the
     * tries before this one, so that each begins to send with another document than the one before, and
     * with another one of the copies that could not be moved to the trash. It starts again at 0 when a
     * new run replaces a failed one, as when the user starts it by hand.
     * [onProgress] is called before each document with its number and how many there are in this run. It
     * starts again after a restore.
     */
    suspend fun run(
        attempt: Int = 0,
        onProgress: suspend (number: Int, total: Int) -> Unit = { _, _ -> }
    ): Boolean = withContext(Dispatchers.IO) {
        oneAtATime.withLock {
            val location = currentLocation()
            location == null || run(location, attempt, onProgress)
        }
    }

    /** When the next copy has been in the trash for long enough, or null if it is empty. */
    suspend fun nextExpiry(): Long? = withContext(Dispatchers.IO) {
        val location = currentLocation() ?: return@withContext null
        backupDao.documents(location.copiesKey).mapNotNull { it.expiresAt }.minOrNull()
    }

    /**
     * Android has stopped the run because it took too long. A PDF that this happens to more than once
     * although the run began with it counts as failed. After others it had too little time, so the next
     * run begins with it.
     */
    suspend fun reportTimeout() = withContext(Dispatchers.IO) {
        currentTry?.let { (document, isFirst) ->
            if (isFirst) {
                backupDao.countStoppedRun(document.copiesKey, document.path, STOPPED_RUNS_UNTIL_FAILED)
            } else {
                backupDao.putFirst(document.copiesKey, document.path)
            }
        }
        currentLocation()?.let { store(it, BackupException(BackupProblem.TOOK_TOO_LONG)) }
    }

    private suspend fun currentLocation(): BackupLocationEntity? =
        archiveRootUri.first()?.let { backupDao.ownLocation(it.toString(), identity) }

    private suspend fun run(
        location: BackupLocationEntity,
        attempt: Int,
        onProgress: suspend (number: Int, total: Int) -> Unit
    ): Boolean {
        val storage = BackupStorage(resolver, location.locationUri.toUri(), patienceMillis)
        val isTidy = try {
            Run(location, storage).backUp(attempt, onProgress)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Only the types are logged, because messages can contain names of documents.
            Log.w(TAG, "Backup incomplete: ${error.javaClass.simpleName}, ${error.cause?.javaClass?.simpleName}")
            store(location, error as? BackupException ?: BackupException(BackupProblem.NOT_WRITABLE, error))
            return false
        }
        backupDao.setSuccess(location.archiveUri, location.locationUri, currentTimeMillis())
        waitingClock.update(location, hasSucceeded = true)
        // Everything is backed up, but another run has to delete an old copy or save the page.
        return isTidy
    }

    private suspend fun store(location: BackupLocationEntity, failure: BackupException) {
        backupDao.setProblem(location.archiveUri, location.locationUri, failure.problem.name, failure.technicalCause())
        waitingClock.update(location)
    }

    private inner class Run(private val location: BackupLocationEntity, private val storage: BackupStorage) {
        private val backupId = location.backupId
        private val copies = mutableMapOf<Long, BackedUpDocumentEntity>()
        private var savedData: BackupData? = null
        private var hasBegunToRestore = false

        /** Null before the first try. */
        private var isPageSaved: Boolean? = null

        /** False if old copies are left to delete, or if the page could not be saved. */
        suspend fun backUp(attempt: Int, onProgress: suspend (number: Int, total: Int) -> Unit): Boolean {
            if (!resolver.hasLastingAccess(location.locationUri.toUri())) {
                throw BackupException(BackupProblem.ACCESS_LOST)
            }
            savedData = readData()
            val isRestoring = location.restoresFrom != null
            when (savedData?.backupId) {
                backupId -> Unit
                // A backup that is gone may be back when the network drive is.
                null -> if (isRestoring) throw BackupException(BackupProblem.DATA_NOT_READABLE)
                location.restoresFrom -> {
                    if (!restore(onProgress)) return true
                    onProgress(0, 0)
                }
                else -> throw BackupException(BackupProblem.OTHER_BACKUP)
            }
            if (savedData != null) retryOnce { storage.finishData() }
            // Read once. What changes from here on starts another run.
            val folderColors = database.folderMetadataDao().listForArchive(location.archiveUri)
            val documents = database.documentMetadataDao().listForArchive(location.archiveUri).sortedBy { it.id }
            val folders = archiveFolders(folderColors)
            retryOnce { findCopies() }
            // Before the data file of another phone is replaced.
            if (!isLocationStillChosen()) return true
            // Before the first PDF: no other phone may take the folder for an empty one, and changed
            // details arrive even if the PDFs do not.
            saveData(folders, documents)
            // Only now the backup is this phone's own.
            if (isRestoring) {
                backupDao.finishRestore(location)
                copies.replaceAll { _, copy -> copy.copy(locationUri = location.locationUri) }
            }
            deletePreviousCopies()

            emptyTrash()
            // First, so that new documents can take the names of deleted ones.
            val trashFailure = trashDeleted(attempt)
            if (!isLocationStillChosen()) return true
            saveData(folders, documents)
            // Already now, because the first backup of a large archive takes many runs that Android stops.
            savePage()

            val failure = upload(documents, attempt, onProgress) { saveData(folders, documents) } ?: trashFailure
            if (!isLocationStillChosen()) return true
            saveData(folders, documents)
            savePage()
            // An older page may still link to the old copies. The next run deletes them at its start, even if
            // it cannot save the page either: a document that has an old copy is not sent again.
            if (isPageSaved == true) deletePreviousCopies()
            backupDao.setSavedFolderColors(location.archiveUri, location.locationUri, folderColors.signature())
            if (failure != null) throw failure
            return isPageSaved == true && copies.values.none { it.hasLeftover }
        }

        /**
         * Ends normally only when everything that is still in the backup is in the archive, except for what
         * the user goes on without. False if they have removed or changed the location meanwhile.
         */
        private suspend fun restore(onProgress: suspend (number: Int, total: Int) -> Unit): Boolean {
            val archive = BackupStorage(resolver, location.archiveUri.toUri(), patienceMillis)
            suspend fun checkArchive() = try {
                archive.checkReachable()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                throw BackupException(BackupProblem.ARCHIVE_UNAVAILABLE, error)
            }
            checkArchive()
            val restorer = BackupRestorer(resolver, database, location, storage, archive)
            while (true) {
                val data = savedData!!
                try {
                    retryOnce { restorer.restoreFolders(data.folders) }
                } catch (error: IOException) {
                    checkArchive()
                    throw BackupException(BackupProblem.RESTORE_FAILED, error)
                }
                val missing = restoreDocuments(data.documents, restorer, ::checkArchive, onProgress)
                    ?: return false
                // The other phone may have backed up something since the data file was read.
                storage.forgetListings()
                savedData = readData()
                if (savedData == data) {
                    restorer.finish(data.trash, missing.sorted())
                    return true
                }
                when (savedData?.backupId) {
                    location.restoresFrom -> Unit
                    null -> throw BackupException(BackupProblem.DATA_NOT_READABLE)
                    else -> throw BackupException(BackupProblem.OTHER_BACKUP)
                }
            }
        }

        /**
         * Returns the names of those whose PDFs are gone, or null if the location is no longer chosen. It
         * begins with the one that a stopped run had too little time for, goes on with those that no run
         * has got to yet, and then with the one whose last try is longest ago. So each gets its turn even
         * if runs end early.
         */
        private suspend fun restoreDocuments(
            documents: List<BackupDocument>,
            restorer: BackupRestorer,
            checkArchive: suspend () -> Unit,
            onProgress: suspend (number: Int, total: Int) -> Unit
        ): List<String>? {
            val restored = restorer.restoredPaths()
            val left = documents.filterNot { it.path in restored }.associateBy { it.path }
            val (skipped, toRestore) = backupDao.updateUnrestored(
                location.copiesKey,
                left.values.map {
                    UnrestoredDocumentEntity(
                        location.copiesKey, it.path, title = "${it.folder}/${it.name}", it.size, it.updatedAt
                    )
                }
            ).partition { it.state == UnrestoredState.SKIPPED }
            val missing = mutableListOf<String>()
            var failure: BackupException? = null
            var failures = 0
            for ((index, document) in toRestore.sortedBy { it.turn }.withIndex()) {
                if (!isLocationStillChosen()) return null
                onProgress(index + 1, toRestore.size)
                backupDao.takeTurn(document.copiesKey, document.path)
                val isFirst = !hasBegunToRestore
                hasBegunToRestore = true
                try {
                    val isThere = retryOnce {
                        currentTry = RestoreTry(document, isFirst)
                        try {
                            restorer.restore(left.getValue(document.path))
                        } catch (error: Exception) {
                            // A read that hangs can fail long after the run was stopped, which then still counts.
                            currentCoroutineContext().ensureActive()
                            // A run that is stopped during the checks that follow does not count, unless they
                            // succeed and the second attempt begins.
                            currentTry = null
                            throw error
                        }
                    }
                    if (isThere) {
                        // After each one, because the run can be stopped before the last.
                        archiveRepository.readUnreadDocuments(location.archiveUri.toUri())
                    } else {
                        missing += document.title
                        backupDao.setUnrestoredState(document.copiesKey, document.path, UnrestoredState.GONE)
                    }
                } catch (error: IOException) {
                    checkArchive()
                    // The connection may have been lost during the second attempt, which says nothing about the PDF.
                    checkLocation()
                    backupDao.setUnrestoredState(document.copiesKey, document.path, UnrestoredState.FAILED)
                    failure = failure ?: BackupException(BackupProblem.RESTORE_FAILED, error)
                    store(location, failure)
                    if (++failures == MAX_FAILURES) break
                }
                currentTry = null
            }
            currentTry = null
            if (failure != null) throw failure
            try {
                restorer.tidyUpAfter(skipped.map { left.getValue(it.path) })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not tidy up the archive: ${error.javaClass.simpleName}")
            }
            return missing.takeIf { isLocationStillChosen() }
        }

        /**
         * Deletes what has been in the trash for long enough. The data file follows afterwards. If the file
         * at the place that a copy has left could not be deleted yet, the copy stays as long as that file,
         * which the app would otherwise forget.
         */
        private suspend fun emptyTrash() {
            copies.values.filter { it.isExpired(currentTimeMillis()) && !it.hasLeftover }.forEach { copy ->
                try {
                    // One that someone has changed there stays, and is theirs from now on.
                    if (!isUsedByAnother(copy.file!!, copy)) storage.deleteUnchanged(copy.file)
                    forget(copy)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Could not empty the trash: ${error.javaClass.simpleName}")
                }
            }
        }

        /**
         * Moves the copies of documents to the trash that the app no longer knows in any archive. It
         * forgets one only if the user deletes it or a complete listing of the archive lacks it, never
         * because the archive cannot be read. Returns why copies are still in their place, or null. After a
         * failure it ends early if it has taken long, so that there is time left for new documents. The next
         * run begins with the copies that have not failed yet, and each [attempt] with another one of the rest.
         */
        private suspend fun trashDeleted(attempt: Int): BackupException? {
            val known = database.documentMetadataDao().allIds().toSet()
            val deleted = copies.values.filter { it.documentId !in known && !it.isInTrash }.sortedBy { it.documentId }
            // Once a renaming or move has failed, only the place that the copy should have left is known.
            val (failedBefore, others) = deleted.partition { it.file == null }
            var failure: BackupException? = null
            val start = System.nanoTime()
            for (id in (others + failedBefore.beginningWith(attempt)).map { it.documentId }) {
                if (!isLocationStillChosen()) return null
                try {
                    retryFromWhatIsThere(id) { copies[id]?.let { trash(it) } }
                } catch (error: IOException) {
                    failure = failure ?: BackupException(BackupProblem.TRASH_FAILED, error)
                    // A refused renaming takes all the patience, a refused move almost no time.
                    if ((System.nanoTime() - start) / 1_000_000 >= MAX_FAILURES * patienceMillis) return failure
                }
            }
            return failure
        }

        /**
         * The location moves the file itself, so this needs neither time nor space for its content. Each
         * step is stored before it is taken, so the next run finds the file wherever it is.
         */
        private suspend fun trash(copy: BackedUpDocumentEntity) {
            if (copy.isInTrash) return
            if (!copy.canGoToTrash) return forget(copy)
            if (copy.hasLeftover) throw IOException("An older copy could not be deleted yet")
            var file = copy.file ?: copy.previous!!
            val folder = folderOf(file.path)
            val trash = storage.ensureTrash()
            val inTrash = takenNamesIn(trash, copy.documentId)
            if (inTrash.any { it.equals(nameOf(file.path), ignoreCase = true) }) {
                // A move keeps the name, so it must be free in both folders.
                val name = uniqueName(copy.name, inTrash + takenNamesIn(folder, copy.documentId))
                val renamed = CopiedFile("$folder/$name", file.size)
                // Not in the trash yet, even if an earlier run has tried to move it.
                putCopy(copy.copy(file = renamed, isComplete = false, previous = file, trashedAt = null))
                storage.rename(file, name)
                file = renamed
            }
            val trashed = CopiedFile("$trash/${nameOf(file.path)}", file.size)
            val moving = copy.copy(file = trashed, isComplete = false, previous = file, trashedAt = currentTimeMillis())
            putCopy(moving)
            storage.move(file, trash)
            putCopy(moving.copy(isComplete = true, previous = null))
        }

        /**
         * What is in [folder], and what the copies of other documents may be called there. If a renaming or
         * move fails, its new path stays stored, and a file that another document put there meanwhile would
         * be taken for that copy.
         */
        private suspend fun takenNamesIn(folder: String, documentId: Long): List<String> =
            storage.namesIn(folder) + copies.values.filter { it.documentId != documentId }
                .flatMap { listOfNotNull(it.file, it.previous) }
                .filter { folderOf(it.path) == folder }
                .map { nameOf(it.path) }

        /** Whether another document has a copy at that path by now, perhaps even of the same size. */
        private fun isUsedByAnother(file: CopiedFile, copy: BackedUpDocumentEntity) =
            copies.values.any { it.documentId != copy.documentId && it.file?.path == file.path }

        /** Like [retryOnce] for a step with one document. After a failure, its files may be anywhere. */
        private suspend fun retryFromWhatIsThere(documentId: Long, step: suspend () -> Unit) {
            var isRepeated = false
            retryOnce {
                if (isRepeated) copies[documentId]?.let { putCopy(found(it)) }
                isRepeated = true
                step()
            }
        }

        private suspend fun forget(copy: BackedUpDocumentEntity) {
            backupDao.deleteDocument(copy.locationUri, copy.documentId)
            copies -= copy.documentId
        }

        /** Returns why documents are missing, or null. Ends early if several do not arrive, as that takes long. */
        private suspend fun upload(
            documents: List<DocumentMetadataEntity>,
            attempt: Int,
            onProgress: suspend (number: Int, total: Int) -> Unit,
            save: suspend () -> Unit
        ): BackupException? {
            val waiting = documents.filterNot { copies[it.id]?.holdsFileOf(it) == true }
            if (waiting.isEmpty()) return null
            var failure: BackupException? = null
            var failures = 0
            var lastSave = System.nanoTime()
            for ((index, document) in waiting.beginningWith(attempt).withIndex()) {
                if (!isLocationStillChosen()) return null
                onProgress(index + 1, waiting.size)
                val problem = try {
                    uploadOrFindOut(document)
                    if ((System.nanoTime() - lastSave) / 1_000_000 >= SAVE_INTERVAL_MILLIS) {
                        save()
                        lastSave = System.nanoTime()
                    }
                    continue
                } catch (_: DocumentGoneException) {
                    continue
                } catch (error: DocumentNotReadableException) {
                    BackupException(BackupProblem.DOCUMENTS_FAILED, error)
                } catch (error: IOException) {
                    failures++
                    BackupException(BackupProblem.NOT_WRITABLE, IOException("Document ${index + 1} of ${waiting.size}", error))
                }
                // The location's own problem says more than a single document that cannot be read.
                if (failure == null || failure.problem == BackupProblem.DOCUMENTS_FAILED) failure = problem
                // Now, because Android may stop the run before it ends.
                store(location, failure)
                if (failures == MAX_FAILURES) return failure
            }
            return failure
        }

        private suspend fun uploadOrFindOut(document: DocumentMetadataEntity) = retryFromWhatIsThere(document.id) {
            if (copies[document.id]?.holdsFileOf(document) != true) upload(document)
        }

        /**
         * Repeats [block] once after an access has failed, if the location answers again. It must look at
         * what is there and not rely on how far it got. Otherwise the run ends: the next one starts soon.
         */
        private suspend fun <T> retryOnce(block: suspend () -> T): T = try {
            block()
        } catch (error: Exception) {
            if (error.isFinal()) throw error
            storage.forgetListings()
            checkLocation(error)
            try {
                block()
            } catch (repeated: Exception) {
                throw if (repeated.isFinal() || repeated is IOException) repeated else IOException(repeated)
            }
        }

        private suspend fun checkLocation(cause: Exception? = null) = try {
            storage.checkReachable()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw BackupException(BackupProblem.NOT_REACHABLE, cause ?: error)
        }

        private fun Exception.isFinal() = this is CancellationException || this is BackupException ||
            this is NotArrivedException || this is DocumentGoneException || this is DocumentNotReadableException

        private suspend fun readData(): BackupData? = try {
            retryOnce { storage.readData() }
        } catch (error: IOException) {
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
            val all = backupDao.documents(location.copiesKey)
            all.forEach { stored ->
                val found = found(withoutFileOfAnother(stored, all))
                if (found == stored) copies[stored.documentId] = stored else putCopy(found)
            }
        }

        /**
         * Up to version 1.8.0, another copy could get the path that was stored for a failed renaming or move.
         * The file there is not that of a copy which is still at its previous place. An interrupted run could
         * also leave a copy marked as trashed in its folder.
         */
        private suspend fun withoutFileOfAnother(
            stored: BackedUpDocumentEntity,
            all: List<BackedUpDocumentEntity>
        ): BackedUpDocumentEntity {
            val file = stored.file ?: return stored
            val isShared = all.any { it.documentId != stored.documentId && it.file?.path == file.path }
            if (isShared && stored.previous?.let { isThere(it, orSizeUnknown = true) } == true) {
                return stored.copy(file = null, isComplete = false)
            }
            // Only for a file that is there, because this creates the trash if it is missing.
            if (stored.trashedAt != null && isThere(file, orSizeUnknown = true) &&
                folderOf(file.path) != storage.ensureTrash()
            ) {
                return stored.copy(trashedAt = null)
            }
            return stored
        }

        private suspend fun found(stored: BackedUpDocumentEntity): BackedUpDocumentEntity {
            val file = stored.file?.takeIf { isThere(it, orSizeUnknown = stored.isComplete) }
            return stored.copy(
                file = file,
                isComplete = file != null,
                previous = stored.previous?.takeIf { isThere(it, orSizeUnknown = true) }
            )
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
            val folder = copies.values.filter { it.folderName == document.folderName && it.trashedAt == null }
                .firstNotNullOfOrNull { it.file }
                ?.let { folderOf(it.path) }
                .let { storage.ensureFolder(it ?: document.folderName) }
            val present = takenNamesIn(folder, document.id).filterNot { "$folder/$it" == previous?.path }
            return "$folder/${uniqueName(document.name, present)}"
        }

        private suspend fun putCopy(copy: BackedUpDocumentEntity) {
            backupDao.putDocument(copy)
            copies[copy.documentId] = copy
        }

        /** Writes the data file unless it says the same already. */
        private suspend fun saveData(folders: List<BackupFolder>, documents: List<DocumentMetadataEntity>) {
            val entries = documents.mapNotNull { document -> copies[document.id]?.let { entryFor(document, it) } }
            val trash = copies.values.filter { it.isInTrash }.sortedBy { it.documentId }.map {
                TrashedDocument(it.documentId, it.folderName, it.name, it.file!!.path, it.file.size, it.trashedAt!!)
            }
            val data = BackupData(backupId, folders, entries, trash)
            if (data != savedData) {
                retryOnce {
                    // The last attempt may have been stopped just before the file got its name.
                    if (savedData != null) storage.finishData()
                    val savedAt = Instant.now()
                    storage.writeData(data, savedAt)
                    data.savedAt = savedAt
                }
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

        /**
         * Shows what the data file says. A failure never holds up the documents. This run does not try
         * again, because each try can take a minute, but the next one does.
         */
        private suspend fun savePage() {
            if (isPageSaved == false) return
            isPageSaved = try {
                // Fails if the name cannot be read, unlike `ArchiveRepository.rootName`.
                val archiveName = resolver.entryAt(rootOf(location.archiveUri.toUri())).name
                storage.savePage(page.showing(savedData!!, archiveName))
                true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not save the page: ${error.javaClass.simpleName}")
                // What it had listed may no longer be true.
                storage.forgetListings()
                false
            }
            backupDao.setSavedPageVersion(
                location.archiveUri, location.locationUri, page.version.takeIf { isPageSaved == true }
            )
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
         * Only after the data file names the new copies, so that it never lists a missing one as backed up. A
         * file that cannot be deleted, perhaps because it is open on a PC, waits for the next run.
         */
        private suspend fun deletePreviousCopies() {
            copies.values.filter { it.isComplete }.forEach { copy ->
                val previous = copy.previous ?: return@forEach
                try {
                    if (!isUsedByAnother(previous, copy)) storage.deleteUnchanged(previous)
                    putCopy(copy.copy(previous = null))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Could not delete an old copy: ${error.javaClass.simpleName}")
                }
            }
        }
    }

    /** [isFirst] tells whether the run began with [document]. */
    private data class RestoreTry(val document: UnrestoredDocumentEntity, val isFirst: Boolean)

    private class DocumentGoneException : Exception()
    private class DocumentNotReadableException(cause: Exception) : Exception(cause)

    companion object {
        private const val TAG = "BackupRunner"
        private const val SAVE_INTERVAL_MILLIS = 20_000L

        /** Each can take [BackupStorage.PATIENCE_MILLIS], and Android stops a run after 10 minutes. */
        private const val MAX_FAILURES = 3

        /** More than one, because a lost connection can use up a run once. */
        private const val STOPPED_RUNS_UNTIL_FAILED = 2
        private val oneAtATime = Mutex()

        /** Waits until no run is going on, and lets none begin during [block]. Cancel the run before. */
        suspend fun <T> betweenRuns(block: suspend () -> T): T = oneAtATime.withLock { block() }

        /**
         * By one further each time, because a run can end at the very first, for example a PDF that takes
         * too long.
         */
        private fun <T> List<T>.beginningWith(attempt: Int): List<T> =
            if (isEmpty()) this else (attempt % size).let { drop(it) + take(it) }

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
