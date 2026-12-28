package com.quint.docscanner.acceptance

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import com.quint.docscanner.backup.BackupStorage
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Serves a directory on disk through Android's document storage protocol, in place of the storage
 * app the system folder picker would hand us.
 *
 * Robolectric queries providers with the pre-Android-O signature, which [DocumentsProvider]
 * rejects. This wrapper translates that one call and forwards the rest.
 */
class SampleArchiveProvider : ContentProvider() {
    private lateinit var documents: DocumentsProvider

    override fun attachInfo(context: Context?, info: ProviderInfo?) {
        super.attachInfo(context, info)
        documents = DirectoryDocumentsProvider(storages.getValue(info!!.authority))
        documents.attachInfo(context, info)
    }

    override fun onCreate() = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = documents.query(uri, projection, null as Bundle?, null)

    override fun getType(uri: Uri) = documents.getType(uri)
    override fun call(method: String, arg: String?, extras: Bundle?) =
        documents.call(method, arg, extras)
    override fun openFile(uri: Uri, mode: String) = documents.openFile(uri, mode)

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        args: Array<out String>?
    ) = 0

    companion object {
        const val AUTHORITY = "com.quint.docscanner.samplearchive"
        const val ROOT_ID = "root"
        private val storages = mutableMapOf<String, SampleStorage>()

        /** Ends the name on disk of a second folder with the same name, which a directory cannot hold otherwise. */
        const val DUPLICATE_SUFFIX = "~2"

        /** Serves [storage] under [authority] until the test ends. */
        fun start(authority: String, storage: SampleStorage) {
            storages[authority] = storage
            Robolectric.buildContentProvider(SampleArchiveProvider::class.java).create(
                ProviderInfo().apply {
                    this.authority = authority
                    exported = true
                    grantUriPermissions = true
                    readPermission = "android.permission.MANAGE_DOCUMENTS"
                    writePermission = readPermission
                }
            )
        }
    }
}

/** What a [SampleArchiveProvider] serves, and how it misbehaves. */
class SampleStorage(val directory: File) {
    /** Whether every access fails, as when a network drive is gone. */
    @Volatile
    var isUnreachable = false

    /** Whether what is written gets lost without an error. */
    @Volatile
    var losesWrites = false

    /** The same for PDFs only. */
    @Volatile
    var losesPdfs = false

    /** Whether the location is lost at the moment a PDF is to get its name. */
    @Volatile
    var failsWhenNamingPdf = false

    /** How many more files can be opened for writing before the location is lost, or null. */
    @Volatile
    var writesLeft: Int? = null

    /** How the id of a file begins that loses the connection as soon as it is opened for writing. */
    var losesConnectionAt: String? = null

    /** Ids of files that cannot be opened for reading. */
    val unreadable = mutableSetOf<String>()

    /** How often the archive itself was listed. */
    @Volatile
    var rootListings = 0

    /** Called with its id whenever a file is opened for reading. */
    @Volatile
    var onRead: (id: String) -> Unit = {}

    /** Called whenever a file is opened for writing. */
    @Volatile
    var onWrite: () -> Unit = {}

    /**
     * Asked before each access whether it fails. A failing deletion pretends to succeed, as with CIFS
     * Documents Provider.
     */
    var fails: () -> Boolean = { false }

    /** Whether a failing access still takes effect, so that only its answer is lost. */
    var losesOnlyAnswers = false

    /** How often the answer gets lost after a folder was created. */
    var lostFolderAnswers = 0

    /** What happens when a folder is about to be created. */
    @Volatile
    var beforeCreatingFolder: () -> Unit = {}

    /** How often naming a PDF still fails, because the file is in use. */
    @Volatile
    var refusedNamings = 0

    /** Whether renaming answers with the old address, as if nothing had happened. */
    var answersWithOldId = false

    /** Whether deleting a file that is [undeletable] pretends to succeed. */
    var pretendsDeleting = false

    /** Ids of files that can be neither deleted, moved nor renamed, as while they are open on a PC. */
    val undeletable = mutableSetOf<String>()

    /** What happens with its id when a file is about to be deleted. */
    var beforeDeleting: (id: String) -> Unit = {}

    /** Whether the storage provider reports a failure after deleting a file. */
    var failsAfterDeleting = false

    /** Whether the storage provider reports a failure after creating a file. */
    var failsAfterCreating = false

    /** How many bytes more of an uploaded PDF are reported each time, or null to report its size at once. */
    var arrivingBytes: Long? = null
    val arrived = mutableMapOf<String, Long>()

    /** Whether the size of each file is reported too small, as while the end is still on its way to a network drive. */
    var isStillArriving = false

    /** Whether neither the size nor the date of a file is known. */
    var hidesVersions = false

    /** Whether renaming a file sets its date to now, as on the network drive. */
    var changesDateWhenRenaming = false

    /** Whether listings are sorted by name from A to Z instead of the other way round. */
    var listsAscending = false

    /** How often a file was opened for writing. */
    @Volatile
    var writes = 0

    /** Ids of folders whose content cannot be listed. The folders themselves can be queried. */
    val unlistable = mutableSetOf<String>()

    /** Ids of folders that cannot be listed the next time. */
    val unlistableOnce = mutableSetOf<String>()

    /** Ids of folders whose listing stops after one entry, with the extras that say why. */
    val listedInPart = mutableMapOf<String, Bundle>()

    /** The folder whose listing waits for [listingGate], if any. */
    @Volatile
    var slowFolder: String? = null

    @Volatile
    var listingGate = CountDownLatch(0)

    /** Whether a listing has reached [listingGate]. */
    @Volatile
    var isListingWaiting = false

    /** Ids of folders and documents that cannot be queried one by one. */
    val unqueryable = mutableSetOf<String>()

    /** Whether names that differ only in upper and lower case mean the same file, as on a phone and many network drives. */
    var ignoresCase = false

    /**
     * Whether the provider only pretends to change upper and lower case: it reports success and
     * answers with the new name when asked about the document, but the file stays as it is.
     */
    var pretendsCaseChanges = false

    /** Whether renaming reports a failure although the file has its new name. */
    var failsAfterRenaming = false

    /**
     * Whether a document keeps its id when it is renamed, as where ids do not contain the name.
     * If so, [keptIds] has the id of each renamed document by its path.
     */
    var keepsIds = false
    val keptIds = mutableMapOf<String, String>()

    fun keepId(id: String, newPath: String) {
        keptIds.values -= id
        keptIds[newPath] = id
    }

    /** What happens when a document is about to be moved. */
    var beforeMoving: () -> Unit = {}

    /** Whether moving reports a failure although the file is in its new folder. */
    var failsAfterMoving = false

    /** Whether moving reports success although the file stays where it is. */
    var pretendsMoving = false

    /** Whether moving a file sets its date to now. */
    var changesDateWhenMoving = false

    /** What happens when a document is about to be renamed. */
    var beforeRenaming: () -> Unit = {}

    /** Files that a folder is listed with, whatever it holds now, while it is still loading. */
    val outdatedListings = mutableMapOf<String, List<File>>()

    /** Whether renaming to this name fails. */
    var refusesRenameTo: (String) -> Boolean = { false }

    /**
     * Whether a new folder may be called like one that exists. Android lets a provider alter the
     * name to avoid that, but does not require it.
     */
    var allowsDuplicateNames = false
}

private class DirectoryDocumentsProvider(private val storage: SampleStorage) : DocumentsProvider() {
    private val directory get() = storage.directory

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(emptyArray())

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: COLUMNS).apply {
            failIf(documentId in storage.unqueryable)
            failIf(storage.fails())
            val file = existing(documentId)
            if (storage.pretendsCaseChanges) {
                addDocument(file, name = documentId.substringAfterLast('/'))
            } else {
                addDocument(file)
            }
        }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor = MatrixCursor(projection ?: COLUMNS).apply {
        failIf(storage.fails())
        if (parentDocumentId == SampleArchiveProvider.ROOT_ID) storage.rootListings++
        if (parentDocumentId == storage.slowFolder) {
            storage.isListingWaiting = true
            failIf(!storage.listingGate.await(30, TimeUnit.SECONDS))
        }
        failIf(parentDocumentId in storage.unlistable)
        failIf(storage.unlistableOnce.remove(parentDocumentId))
        val whyInPart = storage.listedInPart[parentDocumentId]
        whyInPart?.let { extras = it }
        storage.outdatedListings[parentDocumentId]?.let { files ->
            extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
            files.forEach { addDocument(it) }
            return@apply
        }
        existing(parentDocumentId).listFiles().orEmpty().sortedDescending()
            .let { if (storage.listsAscending) it.reversed() else it }
            .take(if (whyInPart != null) 1 else Int.MAX_VALUE)
            .forEach { addDocument(it) }
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val file = existing(documentId)
        failIf(storage.fails())
        val isWrite = 'w' in mode
        if (!isWrite) {
            storage.onRead(documentId)
            failIf(documentId in storage.unreadable)
        }
        if (isWrite) {
            if (storage.losesConnectionAt?.let(documentId::startsWith) == true) storage.isUnreachable = true
            failIf(storage.isUnreachable)
            storage.writes++
            storage.onWrite()
            storage.writesLeft?.let { left ->
                if (left == 0) storage.isUnreachable = true
                failIf(left == 0)
                storage.writesLeft = left - 1
            }
        }
        val target = if (isWrite && (storage.losesWrites || storage.losesPdfs && !file.isDataOrPage())) File("/dev/null") else file
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String
    ): String {
        val fails = storage.fails()
        failIf(fails && !storage.losesOnlyAnswers)
        if (mimeType == Document.MIME_TYPE_DIR) storage.beforeCreatingFolder()
        val parent = existing(parentDocumentId)
        val requested = File(parent, allowedName(displayName))
        val created =
            if (storage.allowsDuplicateNames && requested.isDirectory) {
                File(requested.path + SampleArchiveProvider.DUPLICATE_SUFFIX)
            } else {
                freeFile(parent, displayName)
            }
        val success =
            if (mimeType == Document.MIME_TYPE_DIR) created.mkdir() else created.createNewFile()
        check(success) { "Could not create $displayName" }
        failIf(mimeType == Document.MIME_TYPE_DIR && storage.lostFolderAnswers-- > 0)
        failIf(mimeType != Document.MIME_TYPE_DIR && storage.failsAfterCreating)
        failIf(fails)
        return idOf(created)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        if (storage.failsWhenNamingPdf && ".pdf" in displayName) storage.isUnreachable = true
        val fails = storage.fails()
        failIf(fails && !storage.losesOnlyAnswers)
        storage.beforeRenaming()
        check(".pdf" !in displayName || storage.refusedNamings-- <= 0) { "In use" }
        val source = existing(documentId)
        check(documentId !in storage.undeletable) { "In use" }
        check(!storage.refusesRenameTo(displayName)) { "Refused $displayName" }
        val renamed =
            if (storage.pretendsCaseChanges) File(source.parentFile, displayName)
            else freeFile(source.parentFile!!, displayName)
        if (sameFile(renamed) == source) return idOf(renamed)
        check(source.renameTo(renamed)) { "Could not rename $documentId" }
        if (storage.changesDateWhenRenaming) renamed.setLastModified(System.currentTimeMillis())
        if (storage.keepsIds) storage.keepId(documentId, pathOf(renamed))
        failIf(fails)
        check(!storage.failsAfterRenaming) { "Failed after renaming $documentId" }
        return if (storage.answersWithOldId) documentId else idOf(renamed)
    }

    override fun moveDocument(
        sourceDocumentId: String,
        sourceParentDocumentId: String,
        targetParentDocumentId: String
    ): String {
        val fails = storage.fails()
        failIf(fails && !storage.losesOnlyAnswers)
        storage.beforeMoving()
        val source = existing(sourceDocumentId)
        val target = File(existing(targetParentDocumentId), source.name)
        check(sourceDocumentId !in storage.undeletable) { "In use" }
        check(sameFile(target) == null) { "Exists" }
        if (storage.pretendsMoving) return idOf(target)
        check(source.renameTo(target)) { "Could not move $sourceDocumentId" }
        if (storage.changesDateWhenMoving) target.setLastModified(System.currentTimeMillis())
        failIf(fails)
        check(!storage.failsAfterMoving) { "Failed after moving $sourceDocumentId" }
        return idOf(target)
    }

    override fun deleteDocument(documentId: String) {
        storage.beforeDeleting(documentId)
        if (storage.fails() && !storage.losesOnlyAnswers) return
        if (storage.pretendsDeleting && documentId in storage.undeletable) return
        check(documentId !in storage.undeletable && existing(documentId).deleteRecursively()) { "Could not delete $documentId" }
        check(!storage.failsAfterDeleting) { "Failed after deleting $documentId" }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        parentDocumentId == SampleArchiveProvider.ROOT_ID || documentId.startsWith("$parentDocumentId/")

    /** [DocumentsProvider] turns this into a query without a result, as for any missing file. */
    private fun failIf(unreadable: Boolean) {
        if (unreadable) throw FileNotFoundException("Unreadable for a moment")
    }

    private fun existing(documentId: String): File {
        failIf(storage.isUnreachable)
        val file =
            if (documentId == SampleArchiveProvider.ROOT_ID) directory
            else File(directory, storage.keptIds.entries.find { it.value == documentId }?.key ?: documentId)
        return sameFile(file) ?: throw FileNotFoundException(documentId)
    }

    private fun File.isDataOrPage() = ".json" in name || ".html" in name

    private fun reportedSize(file: File): Long {
        if (storage.isStillArriving) return file.length() - 1
        val step = storage.arrivingBytes.takeIf { file.name.endsWith(BackupStorage.UNFINISHED) && !file.isDataOrPage() } ?: return file.length()
        return minOf(file.length(), storage.arrived.merge(file.path, step, Long::plus)!!)
    }

    /** Android's own storage provider replaces such characters too. */
    private fun allowedName(name: String) = name.replace(':', '_')

    /** The file on disk that [file] means, if there is one. */
    private fun sameFile(file: File): File? =
        if (file.exists()) file
        else file.parentFile?.listFiles().orEmpty()
            .firstOrNull { storage.ignoresCase && it.name.equals(file.name, ignoreCase = true) }

    /**
     * Android's own storage provider numbers a name that is taken. It does so too when the name is
     * taken only by the document that is being renamed.
     */
    private fun freeFile(parent: File, name: String): File {
        val wanted = File(parent, allowedName(name))
        val numbered = generateSequence(1) { it + 1 }.map { number ->
            val extension = wanted.extension.let { if (it.isEmpty()) "" else ".$it" }
            File(parent, "${wanted.nameWithoutExtension} ($number)$extension")
        }
        return (sequenceOf(wanted) + numbered).first { sameFile(it) == null }
    }

    private fun idOf(file: File) = pathOf(file).let { storage.keptIds[it] ?: it }

    private fun pathOf(file: File) = file.relativeTo(directory).invariantSeparatorsPath

    private fun MatrixCursor.addDocument(file: File, name: String = file.name) {
        val id = if (file == directory) SampleArchiveProvider.ROOT_ID else idOf(file)
        val row = columnNames.map { column ->
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> id
                Document.COLUMN_DISPLAY_NAME -> name.removeSuffix(SampleArchiveProvider.DUPLICATE_SUFFIX)
                Document.COLUMN_MIME_TYPE ->
                    if (file.isDirectory) Document.MIME_TYPE_DIR else "application/pdf"
                Document.COLUMN_LAST_MODIFIED -> file.lastModified().takeUnless { storage.hidesVersions }
                Document.COLUMN_SIZE -> reportedSize(file).takeUnless { storage.hidesVersions }
                Document.COLUMN_FLAGS -> FLAGS
                else -> null
            }
        }
        addRow(row)
    }

    private companion object {
        val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_SIZE,
            Document.COLUMN_FLAGS
        )
        const val FLAGS = Document.FLAG_SUPPORTS_WRITE or
            Document.FLAG_SUPPORTS_DELETE or
            Document.FLAG_SUPPORTS_RENAME or
            Document.FLAG_SUPPORTS_MOVE or
            Document.FLAG_DIR_SUPPORTS_CREATE
    }
}
