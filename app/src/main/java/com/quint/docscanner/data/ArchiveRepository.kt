package com.quint.docscanner.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import com.quint.docscanner.R
import com.quint.docscanner.UiText
import com.quint.docscanner.backup.BackupStorage
import com.quint.docscanner.reading.ReadingScheduler
import com.quint.docscanner.reading.WorkManagerReadingScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate

private val Context.archiveDataStore by preferencesDataStore(name = "archive_settings")

class ArchiveRepository(
    context: Context,
    private val metadataDao: DocumentMetadataDao =
        ArchiveDatabase.getInstance(context).documentMetadataDao(),
    private val folderMetadataDao: FolderMetadataDao =
        ArchiveDatabase.getInstance(context).folderMetadataDao(),
    private val textDao: DocumentTextDao = ArchiveDatabase.getInstance(context).documentTextDao(),
    private val readingScheduler: ReadingScheduler = WorkManagerReadingScheduler(context.applicationContext),
    /** How long a PDF that is being saved may show no progress. */
    private val savePatienceMillis: Long = BackupStorage.PATIENCE_MILLIS,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) : ArchiveDataSource {
    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver

    /** Renames whose outcome is unknown, until the next complete listing of the folder shows it. */
    private val unconfirmedRenames = mutableListOf<Rename>()

    private val settings = appContext.archiveDataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }

    /** Only says something when the archive changes, not when something else is stored. */
    override val archiveRootUri: Flow<Uri?> = settings
        .map { preferences -> preferences[ARCHIVE_ROOT_URI]?.let(Uri::parse) }
        .distinctUntilChanged()

    override suspend fun selectArchiveRoot(uri: Uri) {
        appContext.archiveDataStore.edit { preferences ->
            preferences[ARCHIVE_ROOT_URI] = uri.toString()
        }
    }

    override suspend fun rootName(rootUri: Uri): String? = withContext(Dispatchers.IO) {
        root(rootUri).name
    }

    override suspend fun listFolders(rootUri: Uri): Listing<ArchiveFolder> = withContext(Dispatchers.IO) {
        val colors = folderMetadataDao.listForArchive(rootUri.toString())
            .associate { it.folderName to it.color }
        val listing = listRoot(rootUri)
        val folders = listing.entries
            .filter(ListedEntry::isDirectory)
            .map { ArchiveFolder(it.name, FolderColor.of(colors[it.name])) }
            // `assets/backup-page.html` has the same order.
            .sortedBy { folder -> folder.name.lowercase() }
        Listing(folders, listing.isComplete)
    }

    override suspend fun createFolder(
        rootUri: Uri,
        requestedName: String,
        color: FolderColor,
        earlierAttempt: FolderAttempt?
    ): ArchiveFolder = withContext(Dispatchers.IO) {
        val name = requestedName.trim()
        if (name.isEmpty()) throw ArchiveException(R.string.cause_folder_name_empty)
        if ('/' in name || '\\' in name) throw ArchiveException(R.string.cause_folder_name_slash)

        suspend fun storeColor(folderName: String) =
            folderMetadataDao.upsert(FolderMetadataEntity(rootUri.toString(), folderName, color.name))

        val listing = listRoot(rootUri)
        earlierAttempt?.takeIf { it.name == name }?.findFolder(listing)?.let { folderName ->
            storeColor(folderName)
            return@withContext ArchiveFolder(folderName, color)
        }
        // Phones and network drives do not tell upper and lower case apart.
        val namesakes = listing.entries.filter { it.name.equals(name, ignoreCase = true) }
        namesakes.find(ListedEntry::isDirectory)?.let { throw FolderExistsException(it.name) }
        if (namesakes.isNotEmpty()) throw ArchiveException(R.string.cause_folder_name_is_document)

        val root = root(rootUri)
        val attempt = FolderAttempt(name, listing.entries.map { it.name }.toSet())
        // Once the folder is there, its colour follows even if the app is just being closed.
        withContext(NonCancellable) {
            // The storage provider may have replaced characters it does not allow.
            val folderName = root.createDirectory(name)?.name ?: confirmedName(rootUri, attempt)
            // A folder deleted outside the app may have left its colour under this name. But if one
            // called so was listed, or may be missing from the listing, the colour belongs to it.
            // Not stored before the folder is known to be there: that starts a backup, which would miss it,
            // and another folder of that name could get the colour later.
            if (listing.isComplete && listing.entries.none { it.name == folderName }) storeColor(folderName)
            ArchiveFolder(folderName, color)
        }
    }

    /** Looks for the folder when the storage has not answered with its name. */
    private fun confirmedName(rootUri: Uri, attempt: FolderAttempt): String {
        val listing = try {
            listRoot(rootUri)
        } catch (_: ArchiveException) {
            throw FolderUnconfirmedException(R.string.cause_folder_unconfirmed, attempt)
        }
        return attempt.findFolder(listing)
            ?: throw FolderUnconfirmedException(R.string.cause_folder_not_created, attempt)
    }

    private fun FolderAttempt.findFolder(listing: Listing<ListedEntry>): String? =
        listing.entries.find { it.isDirectory && hasCreated(it.name) }?.name

    override suspend fun updateFolderColor(
        rootUri: Uri,
        folder: ArchiveFolder,
        color: FolderColor
    ) = withContext(Dispatchers.IO) {
        resolveFolder(rootUri, folder)
        folderMetadataDao.upsert(
            FolderMetadataEntity(rootUri.toString(), folder.name, color.name)
        )
    }

    override suspend fun listDocuments(
        rootUri: Uri,
        folder: ArchiveFolder
    ): Listing<ArchiveDocument> = withContext(Dispatchers.IO) {
        val archiveUri = rootUri.toString()
        val (unfinished, listing) = listWithUnfinished(resolveFolder(rootUri, folder))
        unfinished.forEach { BackupStorage.deleteLeftover(contentResolver, it) }
        if (listing.isComplete) settleUnconfirmedRenames(archiveUri, folder.name, listing.entries)
        val versions = mutableMapOf<Long, FileVersion>()
        val documents = listing.entries
            .filter { document ->
                !document.isDirectory &&
                    (document.mimeType == PDF_MIME_TYPE || document.name.endsWith(".pdf", true))
            }
            .map { document ->
                val metadata = metadataFor(
                    archiveUri = archiveUri,
                    documentUri = document.uri.toString(),
                    name = document.name,
                    folderName = folder.name,
                    fileLastModifiedAt = document.lastModified
                )
                versions[metadata.id] = document.version
                metadata.toArchiveDocument(document.uri, document.lastModified ?: 0L)
            }
            .sortedByDescending(ArchiveDocument::lastModified)
        textDao.noteVersions(archiveUri, folder.name, versions)
        Listing(documents, listing.isComplete)
    }

    override suspend fun lastScanFolder(rootUri: Uri): String? = settings.first()[lastScanFolderKey(rootUri)]

    /**
     * The document is saved by then. A failure only means that the next start suggests another folder, or
     * offers the scan again if Android has ended the app meanwhile.
     */
    private suspend fun rememberSavedScan(sourceUri: Uri, rootUri: Uri, folderName: String) {
        try {
            appContext.archiveDataStore.edit {
                it[lastScanFolderKey(rootUri)] = folderName
                it[LAST_SAVED_SCAN] = sourceUri.toString()
            }
        } catch (error: IOException) {
            Log.w(TAG, "Could not remember the saved scan: ${error.javaClass.simpleName}")
        }
    }

    /**
     * Noted before a scan gets its name, so that saving it again finds the PDF: after the app was ended
     * or the answer got lost, and after a save that was still going on. A failure only means that such a
     * save can make a second PDF.
     */
    private suspend fun noteNaming(naming: Naming) {
        try {
            appContext.archiveDataStore.edit {
                it[NAMING_SCAN] = naming.scan
                it[NAMING_ROOT] = naming.root
                it[NAMING_FOLDER] = naming.folderName
            }
        } catch (error: IOException) {
            Log.w(TAG, "Could not note where the scan goes: ${error.javaClass.simpleName}")
        }
    }

    /**
     * The PDF in the archive if an earlier try to save this scan has got that far. It is found by its
     * content, because the storage provider may have altered the name.
     */
    private suspend fun findEarlierSave(sourceUri: Uri, rootUri: Uri): SavedPdf? {
        val noted = settings.first()
        if (noted[NAMING_SCAN] != sourceUri.toString() || noted[NAMING_ROOT] != rootUri.toString()) return null
        val folder = listRoot(rootUri).entries.find { it.isDirectory && it.name == noted[NAMING_FOLDER] }
            ?: return null
        val files = listFolder(folder).entries.filterNot { it.isDirectory }
        return translatingFailures {
            val size = contentResolver.openFileDescriptor(sourceUri, "r")?.use { it.statSize }
            files.filter { it.size == null || it.size == size }
                .firstOrNull { contentResolver.haveSameContent(sourceUri, it.uri) }
                ?.let { SavedPdf(folder.name, it) }
        }
    }

    /** Only an [ArchiveException] has a text for the user. Of anything else, the type is logged. */
    private inline fun <T> translatingFailures(block: () -> T): T = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: ArchiveException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Could not save the scan: ${error.javaClass.simpleName}")
        throw ArchiveException(UiText(R.string.cause_pdf_not_saved), error)
    }

    override suspend fun fateOfScan(sourceUri: Uri): ScanFate = withContext(Dispatchers.IO) {
        try {
            if (settings.first()[LAST_SAVED_SCAN] == sourceUri.toString()) return@withContext ScanFate.SAVED
            contentResolver.openInputStream(sourceUri).use { input ->
                if (input == null) ScanFate.GONE else ScanFate.UNSAVED
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not open the unsaved scan: ${error.javaClass.simpleName}")
            ScanFate.GONE
        }
    }

    /** One for each archive, because a folder of the same name in another one has nothing to do with it. */
    private fun lastScanFolderKey(rootUri: Uri) = stringPreferencesKey("last_scan_folder:$rootUri")

    /**
     * Cannot be cancelled, so that the PDF, its details and the reading follow even if the app is just
     * being closed. Saves take turns: one that goes on after its screen is gone finishes before the same
     * scan is saved again.
     */
    override suspend fun savePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        requestedName: String,
        details: DocumentDetails
    ): SavedScan = withContext(Dispatchers.IO + NonCancellable) {
        // A network drive would refuse some characters only when the finished PDF is to get the name.
        val fileName = DocumentNamePolicy.normalizePdfName(requestedName.withoutForbiddenCharacters())
        savingScans.withLock {
            // The details of a document whose move is not settled are still at its old address, which is free now.
            settleMove(rootUri)
            val earlier = findEarlierSave(sourceUri, rootUri)
            val (folderName, file) = earlier
                ?: SavedPdf(folder.name, writePdf(sourceUri, rootUri, folder, fileName))
            val now = currentTimeMillis()
            // Loading the archive may have added a PDF that was found, and its text may be read by now.
            val isKnown = earlier != null && metadataDao.change(rootUri.toString(), file.uri.toString()) {
                it.copy(
                    documentDateEpochDay = details.date?.toEpochDay(),
                    kind = details.kind,
                    sender = details.sender,
                    updatedAt = now
                )
            } != null
            if (!isKnown) metadataDao.insertScan(
                DocumentMetadataEntity(
                    archiveUri = rootUri.toString(),
                    documentUri = file.uri.toString(),
                    name = file.name,
                    folderName = folderName,
                    documentDateEpochDay = details.date?.toEpochDay(),
                    createdAt = now,
                    createdAtFromFile = false,
                    updatedAt = now,
                    fileLastModifiedAt = file.lastModified,
                    kind = details.kind,
                    sender = details.sender
                )
            )
            rememberSavedScan(sourceUri, rootUri, folderName)
            readUnreadDocuments(rootUri)
            SavedScan(
                name = file.name,
                folderName = folderName,
                isElsewhere = earlier != null && (folderName != folder.name || file.name != fileName)
            )
        }
    }

    /** The PDF gets its name only once all of it has arrived. Until then it is an unfinished file. */
    private suspend fun writePdf(
        sourceUri: Uri,
        rootUri: Uri,
        folder: ArchiveFolder,
        fileName: String
    ): ListedEntry {
        val archiveFolder = resolveFolder(rootUri, folder)
        settleRenamesAndCheckName(rootUri, archiveFolder, fileName)
        return translatingFailures {
            contentResolver.openInputStream(sourceUri).use { input ->
                if (input == null) throw ArchiveException(R.string.cause_scan_not_readable)
                BackupStorage(contentResolver, rootUri, savePatienceMillis).write(
                    path = "${folder.name}/$fileName",
                    beforeNaming = {
                        // Sending can take minutes.
                        settleRenamesAndCheckName(rootUri, archiveFolder, fileName)
                        noteNaming(Naming(sourceUri.toString(), rootUri.toString(), folder.name))
                    }
                ) { output -> input.copyTo(output) }
            }
        }
    }

    override suspend fun readUnreadDocuments(rootUri: Uri): Unit = withContext(Dispatchers.IO) {
        try {
            // The work for the archive that the user has chosen meanwhile must stay.
            if (archiveRootUri.first() != rootUri) return@withContext
            if (textDao.unreadDocuments(rootUri.toString()).isNotEmpty()) readingScheduler.schedule(rootUri)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not schedule the reading: ${error.javaClass.simpleName}")
        }
    }

    override fun readingProgress(rootUri: Uri): Flow<ReadingProgress> =
        textDao.observeCounts(rootUri.toString())
            .map(ReadingProgress::of)
            // Each try and each page of a document changes its row too.
            .distinctUntilChanged()

    /** Cannot be cancelled in between, or the file would have its new name and the details the old URI. */
    override suspend fun renameDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument,
        requestedName: String
    ): String = withContext(Dispatchers.IO + NonCancellable) {
        // As before saving a scan.
        settleMove(rootUri)
        val fileName = DocumentNamePolicy.normalizePdfName(requestedName)
        val archiveFolder = resolveFolder(rootUri, folder)
        val before = settleRenamesAndCheckName(rootUri, archiveFolder, fileName, document.uri)
        // The name on screen may be outdated.
        val listed = before.entries.firstOrNull { it.uri == document.uri }
        val nameBefore = listed?.name ?: document.name
        // Before anything is renamed, so that it holds however this ends.
        if (listed != null) textDao.expectNewDate(rootUri.toString(), document.uri.toString(), listed.version)
        val rename = Rename(
            archiveUri = rootUri.toString(),
            folderName = folder.name,
            documentUri = document.uri,
            nameBefore = nameBefore,
            requestedName = fileName,
            otherUris = knownUris(rootUri, before) - document.uri,
            startedAt = currentTimeMillis()
        )
        if (fileName.equals(nameBefore, ignoreCase = true)) {
            return@withContext changeCase(archiveFolder, before.entries, rename)
        }

        val renamedUri = renameNatively(document.uri, fileName) ?: run {
            // If rename actually succeeded despite reporting failure, the refreshed folder reveals it.
            val listing = runCatching { listFolder(archiveFolder) }.getOrNull()
            // While the folder is loading, the document itself may be missing and others may show up.
            val renamed = listing?.entries?.findRenamed(rename)
                ?.takeIf { listing.isComplete || it.name == fileName }
            if (renamed == null && listing?.isComplete != true) {
                unconfirmedRenames += rename
                throw ChangeUnconfirmedException(UiText(R.string.cause_rename_unconfirmed))
            }
            if (renamed == null && listing.entries.none { it.uri == document.uri }) {
                throw DocumentChangedException(UiText(R.string.cause_document_moved))
            }
            renamed?.uri
        }
        // Some document providers allow create/read/delete but do not implement native rename.
        val renamedTarget = renamedUri?.let { DocumentFile.fromSingleUri(appContext, it) }
            ?: copyDocumentAndDeleteOriginal(archiveFolder, rename)

        val renamedName = renamedTarget.name ?: fileName
        updateMetadataAfterRename(
            rename, renamedTarget.uri, renamedName, renamedTarget.lastModified().takeIf { it > 0L }
        )
        renamedName
    }

    /**
     * Never copies the document instead: an interruption could leave half of it or two. What is about to
     * happen is stored first, so that the details still find the document after the app was ended.
     */
    override suspend fun moveDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument,
        target: ArchiveFolder
    ): Unit = withContext(Dispatchers.IO + NonCancellable) {
        // A move goes on after its screen is gone. A load of the next screen waits for it.
        movingDocument.withLock { moveNow(rootUri, folder, document, target) }
    }

    private suspend fun moveNow(rootUri: Uri, folder: ArchiveFolder, document: ArchiveDocument, target: ArchiveFolder) {
        // There is one note for each archive.
        settleNotedMove(rootUri)
        val source = resolveFolder(rootUri, folder)
        val targetFolder = resolveFolder(rootUri, target)
        val listed = listAll(source).firstOrNull { it.uri == document.uri }
            ?: throw DocumentChangedException(UiText(R.string.cause_document_moved))
        settleRenamesAndCheckName(rootUri, targetFolder, listed.name)
        textDao.expectNewDate(rootUri.toString(), document.uri.toString(), listed.version)
        val move = Move(document.uri, listed.name, from = folder.name, to = target.name)
        // Without the note, nothing is moved.
        try {
            appContext.archiveDataStore.edit { it[moveKey(rootUri)] = move.toJson() }
        } catch (error: IOException) {
            throw ArchiveException(UiText(R.string.cause_move_not_noted), error)
        }

        val reportedUri = try {
            DocumentsContract.moveDocument(contentResolver, document.uri, source.uri, targetFolder.uri)
        } catch (error: Exception) {
            Log.w(TAG, "Moving a file was reported as failed: ${error.javaClass.simpleName}")
            null
        }
        val outcome = try {
            settle(rootUri, move, reportedUri)
        } catch (error: Exception) {
            Log.w(TAG, "Could not confirm a move: ${error.javaClass.simpleName}")
            throw ChangeUnconfirmedException(UiText(R.string.cause_move_unconfirmed))
        }
        when (outcome) {
            MoveOutcome.MOVED -> Unit
            MoveOutcome.NOT_MOVED -> throw ArchiveException(R.string.cause_document_not_moved)
            MoveOutcome.GONE -> throw DocumentChangedException(UiText(R.string.cause_document_moved))
        }
    }

    override suspend fun settleMove(rootUri: Uri): Unit = withContext(Dispatchers.IO) {
        movingDocument.withLock { settleNotedMove(rootUri) }
    }

    private suspend fun settleNotedMove(rootUri: Uri) {
        val move = settings.first()[moveKey(rootUri)]?.let(Move::fromJson) ?: return
        settle(rootUri, move)
    }

    /**
     * Looks where the document of [move] is, takes its details there and forgets the note. As with a
     * deletion, only the listings are trusted, not the answer of the storage provider: that is just another
     * way to recognise the document, as [reportedUri]. Fails if a folder cannot be read, and keeps the note.
     */
    private suspend fun settle(rootUri: Uri, move: Move, reportedUri: Uri? = null): MoveOutcome {
        val folders = listAll(root(rootUri).uri, UiText(R.string.cause_archive_not_read)).filter { it.isDirectory }
        // A folder can have been deleted or renamed meanwhile.
        suspend fun entriesIn(name: String) = folders.find { it.name == name }?.let { listAll(it) }.orEmpty()

        val outcome = if (entriesIn(move.from).any { it.uri == move.documentUri }) MoveOutcome.NOT_MOVED else {
            val inTarget = entriesIn(move.to)
            // Its URI can be the same as before. Its name was free there.
            val moved = inTarget.find { it.uri == move.documentUri || it.uri == reportedUri }
                ?: inTarget.find { !it.isDirectory && it.name.equals(move.name, ignoreCase = true) }
            if (moved == null) MoveOutcome.GONE else {
                changeAddress(
                    rootUri.toString(),
                    from = move.documentUri,
                    to = moved.uri,
                    name = moved.name,
                    folderName = move.to,
                    fileLastModifiedAt = moved.lastModified
                )
                MoveOutcome.MOVED
            }
        }
        try {
            appContext.archiveDataStore.edit { it -= moveKey(rootUri) }
        } catch (error: IOException) {
            // Settling it once more changes nothing.
            Log.w(TAG, "Could not forget a move: ${error.javaClass.simpleName}")
        }
        return outcome
    }

    private fun moveKey(rootUri: Uri) = stringPreferencesKey("move:$rootUri")

    override suspend fun deleteDocument(
        rootUri: Uri,
        folder: ArchiveFolder,
        document: ArchiveDocument
    ) = withContext(Dispatchers.IO) {
        val archiveFolder = resolveFolder(rootUri, folder)
        if (listFolder(archiveFolder).entries.none { it.uri == document.uri }) {
            throw ArchiveException(R.string.cause_document_gone)
        }
        when (deleteFile(archiveFolder, document.uri)) {
            Deletion.DONE -> metadataDao.deleteByUri(rootUri.toString(), document.uri.toString())
            Deletion.FAILED -> throw ArchiveException(R.string.cause_document_not_deleted)
            // The details stay. If the document is gone, the next complete load deletes them.
            Deletion.UNCONFIRMED -> throw ChangeUnconfirmedException(UiText(R.string.cause_deletion_unconfirmed))
        }
    }

    override suspend fun updateDocumentDetails(
        rootUri: Uri,
        document: ArchiveDocument,
        details: DocumentDetails
    ) = withContext(Dispatchers.IO) {
        // What the user has left alone may have been restored from a backup since they saw it.
        metadataDao.change(rootUri.toString(), document.uri.toString()) { existing ->
            existing.copy(
                documentDateEpochDay =
                    if (details.date == document.documentDate) existing.documentDateEpochDay else details.date?.toEpochDay(),
                kind = if (details.kind == document.kind) existing.kind else details.kind,
                sender = if (details.sender == document.sender) existing.sender else details.sender,
                updatedAt = currentTimeMillis()
            )
        } ?: throw ArchiveException(R.string.cause_metadata_missing)
        Unit
    }

    override suspend fun knownDocumentIds(rootUri: Uri): Set<Long> = withContext(Dispatchers.IO) {
        metadataDao.listForArchive(rootUri.toString()).map { it.id }.toSet()
    }

    override suspend fun reconcileArchive(
        rootUri: Uri,
        existingDocumentUris: Set<String>,
        knownBefore: Set<Long>
    ) = withContext(Dispatchers.IO) {
        metadataDao.listForArchive(rootUri.toString())
            .filter { it.id in knownBefore && it.documentUri !in existingDocumentUris }
            .forEach { metadataDao.deleteById(it.id) }
    }

    private fun root(rootUri: Uri): DocumentFile {
        if (!contentResolver.hasLastingAccess(rootUri)) {
            throw ArchiveException(R.string.cause_access_lost)
        }
        val root = DocumentFile.fromTreeUri(appContext, rootUri)
            ?: throw ArchiveException(R.string.cause_archive_gone)
        if (!root.isDirectory) throw ArchiveException(R.string.cause_archive_unavailable)
        return root
    }

    private fun listRoot(rootUri: Uri): Listing<ListedEntry> =
        listOrFail(root(rootUri).uri, UiText(R.string.cause_archive_not_read))

    private fun listFolder(folder: ListedEntry): Listing<ListedEntry> = listWithUnfinished(folder).second

    /** The unfinished files apart from the rest, which is all that counts as being in the folder. */
    private fun listWithUnfinished(folder: ListedEntry): Pair<List<ListedEntry>, Listing<ListedEntry>> {
        val listing = listOrFail(folder.uri, UiText(R.string.cause_folder_not_read, folder.name))
        val (unfinished, entries) = listing.entries.partition(BackupStorage::isUnfinished)
        return unfinished to Listing(entries, listing.isComplete)
    }

    private fun listOrFail(uri: Uri, whatFailed: UiText): Listing<ListedEntry> = try {
        contentResolver.listEntriesIn(uri)
    } catch (error: Exception) {
        throw ArchiveException(whatFailed, error)
    }

    private fun resolveFolder(rootUri: Uri, folder: ArchiveFolder): ListedEntry {
        val result = listRoot(rootUri).entries.firstOrNull { it.name == folder.name }
            ?: throw ArchiveException(R.string.cause_folder_gone, folder.name)
        if (!result.isDirectory) throw ArchiveException(R.string.cause_not_a_folder, folder.name)
        return result
    }

    /** Returns what is in the folder. Fails if another document has the name. */
    private suspend fun settleRenamesAndCheckName(
        rootUri: Uri,
        folder: ListedEntry,
        fileName: String,
        currentDocumentUri: Uri? = null
    ): Listing<ListedEntry> {
        val listing = listFolder(folder)
        // Before a new document can take the old name or be taken for the renamed one.
        if (listing.isComplete) settleUnconfirmedRenames(rootUri.toString(), folder.name, listing.entries)
        if (currentDocumentUri != null && listing.isComplete && listing.entries.none { it.uri == currentDocumentUri }) {
            // As after a rename that was not confirmed. The document may be in its own way then.
            throw DocumentChangedException(UiText(R.string.cause_document_moved))
        }
        val duplicate = listing.entries.firstOrNull { candidate ->
            candidate.name.equals(fileName, ignoreCase = true) && candidate.uri != currentDocumentUri
        }
        if (duplicate != null) throw ArchiveException(R.string.cause_name_taken, fileName)
        return listing
    }

    /**
     * What is in the folder before a rename. A document that is still missing from the listing must
     * not be taken for the renamed one later, so the stored ones count too then.
     */
    private suspend fun knownUris(rootUri: Uri, listing: Listing<ListedEntry>): Set<Uri> {
        val listed = listing.entries.map { it.uri }.toSet()
        if (listing.isComplete) return listed
        return listed + metadataDao.listForArchive(rootUri.toString()).map { Uri.parse(it.documentUri) }
    }

    /** The document if [rename] was applied. The storage provider may have adjusted the name. */
    private fun List<ListedEntry>.findRenamed(rename: Rename): ListedEntry? {
        firstOrNull { it.uri == rename.documentUri }?.let { listed ->
            return listed.takeIf { it.name != rename.nameBefore }
        }
        firstOrNull { it.uri == rename.reportedUri }?.let { return it }
        val added = filter { !it.isDirectory && it.uri !in rename.otherUris }
        return added.firstOrNull { it.name.equals(rename.requestedName, ignoreCase = true) }
            ?: added.singleOrNull()
    }

    /** Moves the details of documents that turn out to be renamed to where they are now. */
    private suspend fun settleUnconfirmedRenames(
        archiveUri: String,
        folderName: String,
        entries: List<ListedEntry>
    ) {
        unconfirmedRenames.filter { it.archiveUri == archiveUri && it.folderName == folderName }.forEach { rename ->
            val renamedUri = entries.findRenamed(rename)?.uri
            if (renamedUri != null && renamedUri != rename.documentUri) moveMetadata(rename, renamedUri)
            unconfirmedRenames -= rename
        }
    }

    private suspend fun moveMetadata(rename: Rename, renamedUri: Uri) {
        val new = metadataDao.findByUri(rename.archiveUri, renamedUri.toString())
        // An older row is left over from a deleted document. In a newer one the user has entered the
        // details, unless they are the copied ones.
        val hasNewDetails = new != null && new.updatedAt >= rename.startedAt &&
            new.details() != DocumentDetails() && new.details() != rename.copiedDetails
        if (!hasNewDetails) {
            metadataDao.change(rename.archiveUri, rename.documentUri.toString()) { it.copy(documentUri = renamedUri.toString()) }
        }
    }

    /** Null if the storage provider reports no success. The file can be there all the same. */
    private fun createPdf(folderUri: Uri, fileName: String): DocumentFile? =
        runCatching { DocumentsContract.createDocument(contentResolver, folderUri, PDF_MIME_TYPE, fileName) }
            .getOrNull()
            ?.let { DocumentFile.fromSingleUri(appContext, it) }

    /**
     * The answer of the storage provider is not trusted: CIFS Documents Provider reports success even if
     * the file is still there, and the answer to a deletion that has worked can get lost.
     */
    private suspend fun deleteFile(folder: ListedEntry, file: Uri): Deletion {
        try {
            DocumentsContract.deleteDocument(contentResolver, file)
        } catch (error: Exception) {
            Log.w(TAG, "Deleting a file was reported as failed: ${error.javaClass.simpleName}")
        }
        val entries = listAllOrNull(folder) ?: return Deletion.UNCONFIRMED
        return if (entries.none { it.uri == file }) Deletion.DONE else Deletion.FAILED
    }

    private suspend fun listAll(folder: ListedEntry) =
        listAll(folder.uri, UiText(R.string.cause_folder_not_read, folder.name))

    /** Fails if the folder cannot be read completely. */
    private suspend fun listAll(folder: Uri, whatFailed: UiText): List<ListedEntry> = try {
        contentResolver.listAllEntriesIn(folder)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        throw ArchiveException(whatFailed, error)
    }

    /** Null if the folder cannot be read completely right now. */
    private suspend fun listAllOrNull(folder: ListedEntry): List<ListedEntry>? = try {
        listAll(folder)
    } catch (_: ArchiveException) {
        null
    }

    /** The URI the document has then, or null if the storage provider reports no success. */
    private fun renameNatively(documentUri: Uri, fileName: String): Uri? =
        runCatching { DocumentsContract.renameDocument(contentResolver, documentUri, fileName) }.getOrNull()

    /**
     * Applies [requested], which changes only upper and lower case in the name of the document, or
     * nothing if the file has the name already.
     *
     * On storage that does not tell upper from lower case, the document itself takes the new name.
     * The provider then numbers it, refuses it or changes nothing, so the document gets another name
     * in between. It is never copied, because there a file created under the new name could be the
     * original. For the same reason only the listing of the folder tells what it is called.
     */
    private suspend fun changeCase(
        archiveFolder: ListedEntry,
        entriesBefore: List<ListedEntry>,
        requested: Rename
    ): String {
        val fileName = requested.requestedName
        var entries = entriesBefore
        var lastRename = requested
        // The document as the folder last listed it for certain.
        var confirmed = entries.firstOrNull { it.uri == requested.documentUri }
            ?: throw ArchiveException(R.string.cause_document_gone)
        val originalName = confirmed.name
        // Where the storage provider says the document is. If that is not confirmed, nothing more is tried.
        var uri = requested.documentUri
        var isConfirmed = true

        fun rename(newName: String) {
            uri = renameNatively(uri, newName) ?: uri
            lastRename = requested.copy(documentUri = uri, requestedName = newName)
            val listing = runCatching { listFolder(archiveFolder) }.getOrNull()
            entries = listing?.entries.orEmpty()
            val listed = entries.firstOrNull { it.uri == uri }
                ?: entries.findRenamed(lastRename)
            // While the folder is loading, it may still be listed as it was before.
            isConfirmed = listed != null && (listing?.isComplete == true || listed.name == newName)
            if (listed != null && isConfirmed) {
                confirmed = listed
                uri = listed.uri
            }
        }

        fun isHalfway() = isConfirmed && confirmed.name != fileName && confirmed.name != originalName

        if (originalName != fileName) rename(fileName)
        if (isConfirmed && confirmed.name != fileName && confirmed.name.equals(fileName, ignoreCase = true)) {
            val nameInBetween = firstFreeName(fileName.dropLast(PDF_EXTENSION.length), entries.map { it.name })
            rename(DocumentNamePolicy.normalizePdfName(nameInBetween))
        }
        if (isHalfway()) rename(fileName)
        if (isHalfway()) rename(originalName)

        val isUnchanged = confirmed.uri == requested.documentUri && confirmed.name == originalName
        if (!isUnchanged) {
            updateMetadataAfterRename(requested, confirmed.uri, confirmed.name, confirmed.lastModified)
        }
        if (!isConfirmed) {
            unconfirmedRenames += if (uri == confirmed.uri) lastRename else lastRename.copy(
                documentUri = confirmed.uri,
                reportedUri = uri,
                copiedDetails = copyMetadata(requested.archiveUri, from = confirmed.uri, to = uri)
            )
            throw ChangeUnconfirmedException(UiText(R.string.cause_rename_unconfirmed))
        }
        return when {
            confirmed.name == fileName -> fileName
            isUnchanged -> throw ArchiveException(R.string.cause_rename_not_applied)
            else -> throw DocumentChangedException(UiText(R.string.cause_rename_halfway, confirmed.name))
        }
    }

    /**
     * For a document that is probably at [to] now, or a copy of it. Unlike the noted rename, this is still
     * there after the app was closed. The next complete load deletes the row of a file that is not there.
     */
    private suspend fun copyMetadata(archiveUri: String, from: Uri, to: Uri): DocumentDetails? {
        val existing = metadataDao.findByUri(archiveUri, from.toString()) ?: return null
        metadataDao.insertCopy(existing, to.toString())
        return existing.details()
    }

    private suspend fun copyDocumentAndDeleteOriginal(folder: ListedEntry, rename: Rename): DocumentFile {
        val copy = createPdf(folder.uri, rename.requestedName) ?: removeEmptyCopyAndFail(folder, rename)
        // The storage provider may have adjusted it.
        val copyName = copy.name ?: rename.requestedName

        try {
            // Never shown: the exception below replaces these two.
            contentResolver.openInputStream(rename.documentUri).use { input ->
                contentResolver.openOutputStream(copy.uri).use { output ->
                    requireNotNull(input) { "Could not open the original PDF" }
                    requireNotNull(output) { "Could not open the renamed PDF" }
                    input.copyTo(output)
                }
            }
        } catch (error: Exception) {
            val failure = ArchiveException(UiText(R.string.cause_rename_copy_failed), error)
            removeCopyAndFail(folder, copy.uri, copyName, failure)
        }

        val deletion = deleteFile(folder, rename.documentUri)
        if (deletion == Deletion.DONE) return copy
        // One that is still listed but cannot be read any more may go once a program on a PC closes it.
        if (deletion == Deletion.FAILED && canRead(rename.documentUri)) {
            removeCopyAndFail(folder, copy.uri, copyName, ArchiveException(R.string.cause_rename_original_kept))
        }
        // The copy may be all that is left, so it stays, and both have the details. A complete load deletes
        // those of the original if that is gone.
        unconfirmedRenames += rename.copy(
            reportedUri = copy.uri,
            copiedDetails = copyMetadata(rename.archiveUri, from = rename.documentUri, to = copy.uri)
        )
        throw ChangeUnconfirmedException(
            UiText(R.string.cause_rename_original_unconfirmed, rename.nameBefore, copyName)
        )
    }

    private fun canRead(file: Uri): Boolean =
        runCatching { contentResolver.openInputStream(file).use { it != null && it.read() >= 0 } }.getOrDefault(false)

    /** Fails with [failure], or with the [name] of the [copy] if that may still be there. */
    private suspend fun removeCopyAndFail(
        folder: ListedEntry,
        copy: Uri,
        name: String,
        failure: ArchiveException
    ): Nothing {
        if (deleteFile(folder, copy) == Deletion.DONE) throw failure
        failWithCopyLeft(name, failure)
    }

    /** The user learns about the copy, which matters more to them than the [failure] before. */
    private fun failWithCopyLeft(name: String, failure: ArchiveException): Nothing {
        val cause = failure.cause?.javaClass?.simpleName ?: "the storage provider refused it"
        Log.w(TAG, "A copy may be left after a failed rename: $cause")
        throw DocumentChangedException(UiText(R.string.cause_rename_copy_left, name))
    }

    /** The storage provider has reported that it could not create the copy, but only the answer may be lost. */
    private suspend fun removeEmptyCopyAndFail(folder: ListedEntry, rename: Rename): Nothing {
        val failure = ArchiveException(R.string.cause_rename_unsupported)
        val name = rename.requestedName
        val entries = listAllOrNull(folder)
            ?: failWithCopyLeft(name, failure)
        // The name was free just before.
        val created = entries.find { it.name == name } ?: throw failure
        if (created.size == 0L) removeCopyAndFail(folder, created.uri, name, failure)
        failWithCopyLeft(name, failure)
    }

    private suspend fun metadataFor(
        archiveUri: String,
        documentUri: String,
        name: String,
        folderName: String,
        fileLastModifiedAt: Long?
    ): DocumentMetadataEntity {
        metadataDao.change(archiveUri, documentUri) { existing ->
            val detailsChanged = existing.name != name || existing.folderName != folderName
            existing.copy(
                name = name,
                folderName = folderName,
                updatedAt = if (detailsChanged) currentTimeMillis() else existing.updatedAt,
                fileLastModifiedAt = fileLastModifiedAt
            )
        }?.let { return it }

        val initialTimestamp = fileLastModifiedAt ?: currentTimeMillis()
        val inserted = DocumentMetadataEntity(
            archiveUri = archiveUri,
            documentUri = documentUri,
            name = name,
            folderName = folderName,
            documentDateEpochDay = null,
            createdAt = initialTimestamp,
            createdAtFromFile = fileLastModifiedAt != null,
            updatedAt = initialTimestamp,
            fileLastModifiedAt = fileLastModifiedAt
        )
        val id = metadataDao.insert(inserted)
        return if (id > 0L) inserted.copy(id = id) else {
            metadataDao.findByUri(archiveUri, documentUri)
                ?: throw ArchiveException(R.string.cause_metadata_not_indexed)
        }
    }

    private suspend fun updateMetadataAfterRename(
        rename: Rename,
        renamedUri: Uri,
        renamedName: String,
        fileLastModifiedAt: Long?
    ) {
        val isKnown = changeAddress(
            rename.archiveUri,
            from = rename.documentUri,
            to = renamedUri,
            name = renamedName,
            folderName = rename.folderName,
            fileLastModifiedAt = fileLastModifiedAt
        )
        if (!isKnown) {
            metadataFor(
                rename.archiveUri,
                renamedUri.toString(),
                renamedName,
                rename.folderName,
                fileLastModifiedAt
            )
        }
    }

    /** The details of the document that was at [from] follow it to [to]. False if none are stored. */
    private suspend fun changeAddress(
        archiveUri: String,
        from: Uri,
        to: Uri,
        name: String,
        folderName: String,
        fileLastModifiedAt: Long?
    ): Boolean = metadataDao.change(archiveUri, from.toString()) {
        it.copy(
            documentUri = to.toString(),
            name = name,
            folderName = folderName,
            updatedAt = currentTimeMillis(),
            fileLastModifiedAt = fileLastModifiedAt
        )
    } != null

    private fun DocumentMetadataEntity.toArchiveDocument(uri: Uri, lastModified: Long) =
        ArchiveDocument(
            name = name,
            uri = uri,
            lastModified = lastModified,
            folderName = folderName,
            metadataId = id,
            documentDate = documentDateEpochDay?.let(LocalDate::ofEpochDay),
            kind = kind,
            sender = sender,
            createdAt = createdAt,
            updatedAt = updatedAt
        )

    private fun DocumentMetadataEntity.details() =
        DocumentDetails(documentDateEpochDay?.let(LocalDate::ofEpochDay), kind, sender)

    /** A scan that is about to get its name, and where. */
    private data class Naming(val scan: String, val root: String, val folderName: String)

    private data class SavedPdf(val folderName: String, val file: ListedEntry)

    private enum class Deletion {
        DONE,

        /** The file is still listed. It may go once a program on a PC closes it. */
        FAILED,

        /** The folder cannot be read, so the file may be there or not. */
        UNCONFIRMED
    }

    private data class Rename(
        val archiveUri: String,
        val folderName: String,
        /** Where the document was last listed for certain, or during a case change where it should be. */
        val documentUri: Uri,
        val nameBefore: String,
        val requestedName: String,
        /** The other documents that were in the folder before. */
        val otherUris: Set<Uri>,
        val startedAt: Long,
        /** Where the document is now according to the storage provider, or its copy, if there is one. */
        val reportedUri: Uri? = null,
        /** What was stored for [reportedUri] then. */
        val copiedDetails: DocumentDetails? = null
    )

    /** A document that is about to be moved from one folder to another, or was, until that is settled. */
    private data class Move(val documentUri: Uri, val name: String, val from: String, val to: String) {
        fun toJson(): String = JSONObject()
            .put("uri", documentUri.toString()).put("name", name).put("from", from).put("to", to).toString()

        companion object {
            fun fromJson(json: String) = JSONObject(json).run {
                Move(Uri.parse(getString("uri")), getString("name"), getString("from"), getString("to"))
            }
        }
    }

    private enum class MoveOutcome { MOVED, NOT_MOVED, GONE }

    private companion object {
        const val TAG = "ArchiveRepository"
        val ARCHIVE_ROOT_URI = stringPreferencesKey("archive_root_uri")

        /** The URI of the scan that was saved last. The scanner gives every scan a file of its own. */
        val LAST_SAVED_SCAN = stringPreferencesKey("last_saved_scan")
        const val PDF_MIME_TYPE = "application/pdf"
        const val PDF_EXTENSION = ".pdf"

        /** The last [Naming]. */
        val NAMING_SCAN = stringPreferencesKey("naming_scan")
        val NAMING_ROOT = stringPreferencesKey("naming_scan_root")
        val NAMING_FOLDER = stringPreferencesKey("naming_scan_folder")

        val savingScans = Mutex()
        val movingDocument = Mutex()
    }
}
