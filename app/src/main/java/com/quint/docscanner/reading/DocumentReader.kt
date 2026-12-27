package com.quint.docscanner.reading

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import com.quint.docscanner.data.ArchiveDatabase
import com.quint.docscanner.data.ArchiveRepository
import com.quint.docscanner.data.FileVersion
import com.quint.docscanner.data.UnreadDocument
import com.quint.docscanner.data.entryAt
import com.quint.docscanner.data.rootOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Reads the text of the documents that are waiting for it and stores it page by page. It only reads
 * the archive: listing it would interfere with the renames and loads of the app.
 */
class DocumentReader(context: Context, private val pdfs: PdfTextReader) {
    private val resolver = context.contentResolver
    private val archiveRootUri = ArchiveRepository(context).archiveRootUri
    private val texts = ArchiveDatabase.getInstance(context).documentTextDao()
    private val copies = File(context.cacheDir, "reading")

    /**
     * Returns whether nothing is left that this run could read. Otherwise another one may succeed later.
     * Without [isOnFreeNetwork], there may be no network or one with a data limit. The run then leaves
     * an archive alone that is not on the phone, as when the user has chosen it after the run was
     * planned. Loading that archive plans another run.
     */
    suspend fun run(isOnFreeNetwork: Boolean): Boolean = withContext(Dispatchers.IO) {
        oneAtATime.withLock {
            // Left over if the app was killed.
            copies.deleteRecursively()
            readAll(isOnFreeNetwork)
        }
    }

    private suspend fun readAll(isOnFreeNetwork: Boolean): Boolean {
        // With its address, because a document that is renamed meanwhile deserves another try.
        val failed = mutableSetOf<UnreadDocument>()
        while (true) {
            // Asked anew each time: the user may have saved a scan or chosen another archive.
            val archiveUri = archiveRootUri.first() ?: return true
            if (!isOnFreeNetwork && !archiveUri.isOnPhone) return true
            val unread = texts.unreadDocuments(archiveUri.toString())
            val next = unread.firstOrNull { it !in failed } ?: return unread.isEmpty()
            if (!read(next)) {
                failed += next
                // Without the archive, each of thousands of documents would have to time out.
                if (!isReachable(archiveUri)) return false
            }
        }
    }

    private fun isReachable(archive: Uri): Boolean = try {
        resolver.entryAt(rootOf(archive))
        true
    } catch (error: Exception) {
        Log.w(TAG, "The archive is unavailable: ${error.javaClass.simpleName}")
        false
    }

    /** Returns whether it is settled, and not to be tried again later. */
    private suspend fun read(document: UnreadDocument): Boolean {
        try {
            readPages(document)
            return true
        } catch (error: CancellationException) {
            throw error
        } catch (error: UnreadablePdfException) {
            Log.w(TAG, "A PDF cannot be read: ${error.cause?.javaClass?.simpleName}")
            texts.markUnreadable(document.documentId)
            return true
        } catch (error: Exception) {
            // Only the type, because a message can contain the name of the document.
            Log.w(TAG, "Could not read a document now: ${error.javaClass.simpleName}")
            return false
        }
    }

    private suspend fun readPages(document: UnreadDocument) {
        val uri = document.documentUri.toUri()
        val version = versionOf(uri)
        copies.mkdirs()
        val copy = File.createTempFile("document", ".pdf", copies)
        try {
            copy(uri, copy)
            // Not the PDF's fault: it is still arriving at the network drive, or was just changed.
            val isWhole = version.size == null || version.size == copy.length()
            if (!isWhole || versionOf(uri) != version) throw IOException("The PDF has changed meanwhile")

            // Null, as below, if the document was deleted meanwhile.
            val stored = texts.beginReading(document.documentId, version) ?: return
            pdfs.open(copy).use { pages ->
                for (number in stored + 1..pages.count) {
                    currentCoroutineContext().ensureActive()
                    if (!texts.storePage(document.documentId, number, pages.read(number))) return
                }
            }
            texts.finishReading(document.documentId)
        } finally {
            copy.delete()
        }
    }

    private fun versionOf(document: Uri): FileVersion = resolver.entryAt(document).version

    private suspend fun copy(document: Uri, target: File) {
        val input = resolver.openInputStream(document) ?: throw IOException("The storage provider returned no content")
        input.use {
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        }
    }

    private companion object {
        const val TAG = "DocumentReader"

        /** A run that was replaced can still be busy with a page when the next one starts. */
        val oneAtATime = Mutex()
    }
}
