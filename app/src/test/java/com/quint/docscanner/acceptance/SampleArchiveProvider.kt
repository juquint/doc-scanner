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
    private val documents = DirectoryDocumentsProvider()

    override fun attachInfo(context: Context?, info: ProviderInfo?) {
        super.attachInfo(context, info)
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
        lateinit var directory: File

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

        /** Ends the name on disk of such a second folder, which a directory cannot hold otherwise. */
        const val DUPLICATE_SUFFIX = "~2"
    }
}

private class DirectoryDocumentsProvider : DocumentsProvider() {
    private val directory get() = SampleArchiveProvider.directory

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(emptyArray())

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: COLUMNS).apply {
            failIf(documentId in SampleArchiveProvider.unqueryable)
            addDocument(existing(documentId))
        }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor = MatrixCursor(projection ?: COLUMNS).apply {
        if (parentDocumentId == SampleArchiveProvider.slowFolder) {
            SampleArchiveProvider.isListingWaiting = true
            failIf(!SampleArchiveProvider.listingGate.await(30, TimeUnit.SECONDS))
        }
        failIf(parentDocumentId in SampleArchiveProvider.unlistable)
        val whyInPart = SampleArchiveProvider.listedInPart[parentDocumentId]
        whyInPart?.let { extras = it }
        existing(parentDocumentId).listFiles().orEmpty().sortedDescending()
            .take(if (whyInPart != null) 1 else Int.MAX_VALUE)
            .forEach { addDocument(it) }
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor =
        ParcelFileDescriptor.open(existing(documentId), ParcelFileDescriptor.parseMode(mode))

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String
    ): String {
        // Android's own storage provider replaces such characters too.
        val requested = File(existing(parentDocumentId), displayName.replace(':', '_'))
        val created =
            if (SampleArchiveProvider.allowsDuplicateNames && requested.isDirectory) {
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
        val source = existing(documentId)
        val renamed = File(source.parentFile, displayName)
        check(source.renameTo(renamed)) { "Could not rename $documentId" }
        return idOf(renamed)
    }

    override fun deleteDocument(documentId: String) {
        check(existing(documentId).deleteRecursively()) { "Could not delete $documentId" }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String) = true

    /** [DocumentsProvider] turns this into a query without a result, as for any missing file. */
    private fun failIf(unreadable: Boolean) {
        if (unreadable) throw FileNotFoundException("Unreadable for a moment")
    }

    private fun existing(documentId: String): File {
        val file =
            if (documentId == SampleArchiveProvider.ROOT_ID) directory
            else File(directory, documentId)
        if (!file.exists()) throw FileNotFoundException(documentId)
        return file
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
                Document.COLUMN_SIZE -> file.length()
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
