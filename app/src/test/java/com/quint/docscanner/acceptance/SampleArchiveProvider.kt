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

        /** Whether names that differ only in upper and lower case mean the same file, as on a phone. */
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
            val file = existing(documentId)
            if (SampleArchiveProvider.pretendsCaseChanges) {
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
        if (parentDocumentId == SampleArchiveProvider.slowFolder) {
            SampleArchiveProvider.isListingWaiting = true
            failIf(!SampleArchiveProvider.listingGate.await(30, TimeUnit.SECONDS))
        }
        failIf(parentDocumentId in SampleArchiveProvider.unlistable)
        val whyInPart = SampleArchiveProvider.listedInPart[parentDocumentId]
        whyInPart?.let { extras = it }
        SampleArchiveProvider.outdatedListings[parentDocumentId]?.let { files ->
            extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
            files.forEach { addDocument(it) }
            return@apply
        }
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
        val parent = existing(parentDocumentId)
        val requested = File(parent, allowedName(displayName))
        val created =
            if (SampleArchiveProvider.allowsDuplicateNames && requested.isDirectory) {
                File(requested.path + SampleArchiveProvider.DUPLICATE_SUFFIX)
            } else {
                freeFile(parent, displayName)
            }
        val success =
            if (mimeType == Document.MIME_TYPE_DIR) created.mkdir() else created.createNewFile()
        check(success) { "Could not create $displayName" }
        return idOf(created)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        SampleArchiveProvider.beforeRenaming()
        val source = existing(documentId)
        check(!SampleArchiveProvider.refusesRenameTo(displayName)) { "Refused $displayName" }
        val renamed =
            if (SampleArchiveProvider.pretendsCaseChanges) File(source.parentFile, displayName)
            else freeFile(source.parentFile!!, displayName)
        if (sameFile(renamed) == source) return idOf(renamed)
        check(source.renameTo(renamed)) { "Could not rename $documentId" }
        if (SampleArchiveProvider.keepsIds) SampleArchiveProvider.keepId(documentId, pathOf(renamed))
        check(!SampleArchiveProvider.failsAfterRenaming) { "Failed after renaming $documentId" }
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
            else File(directory, SampleArchiveProvider.keptIds.entries.find { it.value == documentId }?.key ?: documentId)
        return sameFile(file) ?: throw FileNotFoundException(documentId)
    }

    /** Android's own storage provider replaces such characters too. */
    private fun allowedName(name: String) = name.replace(':', '_')

    /** The file on disk that [file] means, if there is one. */
    private fun sameFile(file: File): File? =
        if (file.exists()) file
        else file.parentFile?.listFiles().orEmpty()
            .firstOrNull { SampleArchiveProvider.ignoresCase && it.name.equals(file.name, ignoreCase = true) }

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

    private fun idOf(file: File) = pathOf(file).let { SampleArchiveProvider.keptIds[it] ?: it }

    private fun pathOf(file: File) = file.relativeTo(directory).invariantSeparatorsPath

    private fun MatrixCursor.addDocument(file: File, name: String = file.name) {
        val id = if (file == directory) SampleArchiveProvider.ROOT_ID else idOf(file)
        val row = columnNames.map { column ->
            when (column) {
                Document.COLUMN_DOCUMENT_ID -> id
                Document.COLUMN_DISPLAY_NAME -> name.removeSuffix(SampleArchiveProvider.DUPLICATE_SUFFIX)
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
