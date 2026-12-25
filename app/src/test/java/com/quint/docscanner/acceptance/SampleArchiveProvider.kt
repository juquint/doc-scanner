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

    /** Called whenever a file is opened for writing. */
    @Volatile
    var onWrite: () -> Unit = {}

    /** Ids of files that cannot be deleted. */
    val undeletable = mutableSetOf<String>()

    /** Whether names that differ only in case mean the same file, as on many network drives. */
    var ignoresCase = false

    /** How many bytes more of an uploaded PDF are reported each time, or null to report its size at once. */
    var arrivingBytes: Long? = null
    val arrived = mutableMapOf<String, Long>()

    /** How often a file was opened for writing. */
    @Volatile
    var writes = 0

    /** Ids of folders whose content cannot be listed. The folders themselves can be queried. */
    val unlistable = mutableSetOf<String>()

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
            addDocument(existing(documentId))
        }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor = MatrixCursor(projection ?: COLUMNS).apply {
        if (parentDocumentId == storage.slowFolder) {
            storage.isListingWaiting = true
            failIf(!storage.listingGate.await(30, TimeUnit.SECONDS))
        }
        failIf(parentDocumentId in storage.unlistable)
        val whyInPart = storage.listedInPart[parentDocumentId]
        whyInPart?.let { extras = it }
        existing(parentDocumentId).listFiles().orEmpty().sortedDescending()
            .take(if (whyInPart != null) 1 else Int.MAX_VALUE)
            .forEach { addDocument(it) }
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val file = existing(documentId)
        val isWrite = 'w' in mode
        if (isWrite) {
            storage.writes++
            storage.onWrite()
            storage.writesLeft?.let { left ->
                if (left == 0) storage.isUnreachable = true
                failIf(left == 0)
                storage.writesLeft = left - 1
            }
        }
        val target = if (isWrite && (storage.losesWrites || storage.losesPdfs && ".json" !in file.name)) File("/dev/null") else file
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String
    ): String {
        // Android's own storage provider replaces such characters too.
        val requested = File(existing(parentDocumentId), displayName.replace(':', '_'))
        val created =
            if (storage.allowsDuplicateNames && requested.isDirectory) {
                File(requested.path + SampleArchiveProvider.DUPLICATE_SUFFIX)
            } else {
                requested
            }
        val success =
            if (mimeType == Document.MIME_TYPE_DIR) created.mkdir() else created.createNewFile()
        check(success) { "Could not create $displayName" }
        return idOf(created)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        if (storage.failsWhenNamingPdf && ".pdf" in displayName) storage.isUnreachable = true
        val source = existing(documentId)
        val renamed = File(source.parentFile, displayName)
        val siblings = source.parentFile?.list().orEmpty().filter { it != source.name }
        check(siblings.none { it.equals(displayName, storage.ignoresCase) }) { "$displayName exists" }
        check(source.renameTo(renamed)) { "Could not rename $documentId" }
        return idOf(renamed)
    }

    override fun deleteDocument(documentId: String) {
        check(documentId !in storage.undeletable && existing(documentId).deleteRecursively()) { "Could not delete $documentId" }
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
            else File(directory, documentId)
        if (!file.exists()) throw FileNotFoundException(documentId)
        return file
    }

    private fun reportedSize(file: File): Long {
        val step = storage.arrivingBytes.takeIf { file.name.endsWith(BackupStorage.UNFINISHED) && ".json" !in file.name } ?: return file.length()
        return minOf(file.length(), storage.arrived.merge(file.path, step, Long::plus)!!)
    }

    private fun idOf(file: File) = file.relativeTo(directory).invariantSeparatorsPath

    private fun MatrixCursor.addDocument(file: File) {
        val id = if (file == directory) SampleArchiveProvider.ROOT_ID else idOf(file)
        val row = columnNames.map { column ->
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> id
                Document.COLUMN_DISPLAY_NAME ->
                    file.name.removeSuffix(SampleArchiveProvider.DUPLICATE_SUFFIX)
                Document.COLUMN_MIME_TYPE ->
                    if (file.isDirectory) Document.MIME_TYPE_DIR else "application/pdf"
                Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                Document.COLUMN_SIZE -> reportedSize(file)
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
            Document.FLAG_DIR_SUPPORTS_CREATE
    }
}
