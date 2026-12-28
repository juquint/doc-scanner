package com.quint.docscanner.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A file or folder as the storage provider lists it. */
internal data class ListedEntry(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    /** Null if the storage provider does not know it. */
    val lastModified: Long?,
    /** Null if the storage provider does not know it. */
    val size: Long?
) {
    val isDirectory get() = mimeType == Document.MIME_TYPE_DIR
    val version get() = FileVersion(size, lastModified)
}

/**
 * Lists what is directly in [folder], a document in a tree the user has picked.
 *
 * `DocumentFile.listFiles()` returns an empty or shortened list when the query fails, and its
 * entries lose their name and type when a later query fails. This throws instead, so that a
 * file or folder missing from a complete listing is really gone.
 */
internal fun ContentResolver.listEntriesIn(folder: Uri): Listing<ListedEntry> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(
        folder,
        DocumentsContract.getDocumentId(folder)
    )
    val cursor = query(children, LISTED_COLUMNS, null, null, null)
        ?: throw IOException("The storage provider returned no listing")
    return cursor.use {
        cursor.extras?.getString(DocumentsContract.EXTRA_ERROR)?.let { throw IOException(it) }
        val entries = buildList {
            while (cursor.moveToNext()) {
                add(cursor.readEntry(folder))
            }
        }
        val isLoading = cursor.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true
        Listing(entries, isComplete = !isLoading)
    }
}

/** Like [listEntriesIn], but waits for the rest if the storage provider is still loading. Fails without it. */
internal suspend fun ContentResolver.listAllEntriesIn(folder: Uri): List<ListedEntry> {
    repeat(LISTING_ATTEMPTS) { attempt ->
        if (attempt > 0) delay(LISTING_DELAY_MILLIS)
        val listing = listEntriesIn(folder)
        if (listing.isComplete) return listing.entries
    }
    throw IOException("The storage provider is still loading")
}

private const val LISTING_ATTEMPTS = 10
private const val LISTING_DELAY_MILLIS = 300L

/** Reads both until they differ. Fails if one of them cannot be read. */
internal suspend fun ContentResolver.haveSameContent(first: Uri, second: Uri): Boolean =
    open(first).use { one ->
        open(second).use { other -> one.hasSameBytes(other) }
    }

private fun ContentResolver.open(file: Uri): InputStream =
    openInputStream(file) ?: throw IOException("The storage provider did not open a file")

private suspend fun InputStream.hasSameBytes(other: InputStream): Boolean {
    val a = ByteArray(BLOCK)
    val b = ByteArray(BLOCK)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = readNBytes(a, 0, BLOCK)
        if (count != other.readNBytes(b, 0, BLOCK) || !a.contentEquals(b)) return false
        if (count == 0) return true
    }
}

private const val BLOCK = 64 * 1024

/** The directory itself, for a [tree] the user has picked. */
internal fun rootOf(tree: Uri): Uri =
    DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

/** Whether the app may still read and write in [tree], also after a restart. */
internal fun ContentResolver.hasLastingAccess(tree: Uri) =
    persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission }

/** Asks about just [document], which is in a tree the user has picked. */
internal fun ContentResolver.entryAt(document: Uri): ListedEntry {
    val cursor = query(document, LISTED_COLUMNS, null, null, null)
        ?: throw IOException("The storage provider returned nothing about the document")
    return cursor.use {
        if (!cursor.moveToFirst()) throw IOException("The storage provider does not know the document")
        cursor.readEntry(document)
    }
}

/**
 * Copies the content of [document], which has this [version]. Fails if it does not arrive completely: a
 * lost connection can look like the end of the file, and the PDF then like a damaged one. Fails also if
 * the file changes meanwhile.
 */
internal suspend fun ContentResolver.copyWhole(document: Uri, version: FileVersion, output: OutputStream) {
    val input = openInputStream(document) ?: throw IOException("The storage provider returned no content")
    var copied = 0L
    input.use {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            copied += count
        }
    }
    val isWhole = version.size == null || version.size == copied
    if (!isWhole || entryAt(document).version != version) throw IOException("The PDF has changed meanwhile")
}

/** [tree] is any document of the same tree. */
private fun Cursor.readEntry(tree: Uri): ListedEntry {
    val id = getString(0)
    val name = getString(1)
    val mimeType = getString(2)
    if (id == null || name == null || mimeType == null) {
        throw IOException("The storage provider returned an incomplete entry")
    }
    return ListedEntry(
        uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
        name = name,
        mimeType = mimeType,
        lastModified = getLong(3).takeIf { it > 0L },
        size = if (isNull(4)) null else getLong(4)
    )
}

private val LISTED_COLUMNS = arrayOf(
    Document.COLUMN_DOCUMENT_ID,
    Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_MIME_TYPE,
    Document.COLUMN_LAST_MODIFIED,
    Document.COLUMN_SIZE
)
