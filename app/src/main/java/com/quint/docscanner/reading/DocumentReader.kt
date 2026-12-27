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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** How a run ended, and with that when the next one is worth it. */
sealed interface ReadingResult {
    /** Nothing is left that this run could read. */
    data object Done : ReadingResult

    /** The run has used up its time and the next one can go on at once. */
    data object OutOfTime : ReadingResult

    /**
     * The archive was unavailable, the phone is almost full, or a document could not be read now. It may
     * work a little later.
     */
    data class Failed(val hasRead: Boolean) : ReadingResult

    /** What is left is not to be tried before this time. */
    data class Waiting(val until: Long) : ReadingResult
}

/**
 * Reads the text of the unread documents and stores it page by page. It only reads
 * the archive: listing it would interfere with the renames and loads of the app.
 *
 * [wasOutOfTime] tells, once a run is stopped, whether Android did so because it took too long.
 */
class DocumentReader(
    context: Context,
    private val pdfs: PdfTextReader,
    private val wasOutOfTime: () -> Boolean = { false },
    private val freeSpace: () -> Long = { context.cacheDir.usableSpace },
    private val currentTimeMillis: () -> Long = System::currentTimeMillis
) {
    private val resolver = context.contentResolver
    private val archiveRootUri = ArchiveRepository(context).archiveRootUri
    private val texts = ArchiveDatabase.getInstance(context).documentTextDao()
    private val copies = File(context.cacheDir, "reading")

    /** When the current document was begun, or brought its last page. */
    private var lastProgressAt = 0L

    /**
     * Without [isOnFreeNetwork], there may be no network or one with a data limit. The run then leaves
     * an archive alone that is not on the phone, as when the user has chosen it after the run was
     * planned. Loading that archive plans another run.
     */
    suspend fun run(isOnFreeNetwork: Boolean): ReadingResult = withContext(Dispatchers.IO) {
        // Android counts the time in which this waits for another run too.
        val endsAt = currentTimeMillis() + RUN_MILLIS
        oneAtATime.withLock {
            // Left over if the app was killed.
            copies.deleteRecursively()
            texts.noteInterruptedTries()
            readAll(isOnFreeNetwork, endsAt)
        }
    }

    private suspend fun readAll(isOnFreeNetwork: Boolean, endsAt: Long): ReadingResult {
        // With its address, because a document that is renamed meanwhile deserves another try.
        val tried = mutableSetOf<Pair<Long, String>>()
        var copyFailuresSinceSettled = 0
        var hasRead = false
        while (true) {
            // Asked anew each time: the user may have saved a scan or chosen another archive.
            val archiveUri = archiveRootUri.first() ?: return ReadingResult.Done
            if (!isOnFreeNetwork && !archiveUri.isOnPhone) return ReadingResult.Done
            val unread = texts.unreadDocuments(archiveUri.toString())
            if (unread.isEmpty()) return ReadingResult.Done
            val now = currentTimeMillis()
            if (now >= endsAt) return ReadingResult.OutOfTime
            // Neither the copies nor the text would find room.
            if (freeSpace() < SPACE_TO_LEAVE) return ReadingResult.Failed(hasRead)

            // Whatever stops one document after the other would otherwise have the whole archive copied
            // in vain, or end the app again and again. One try from time to time shows whether it is over.
            val failures = texts.failuresInARow(now)
            val isPaused = failures.size >= FAILURES_IN_A_ROW
            if (isPaused) {
                val pauseEndsAt = (failures.filter { it <= now }.maxOrNull() ?: 0) + PAUSE_MILLIS
                if (now < pauseEndsAt) return ReadingResult.Waiting(pauseEndsAt)
            }
            val candidates = unread.filter { it.dueAt(now) <= now && it.key !in tried }
            val next = when {
                // Another one each time, or a few bad ones could keep all others waiting.
                isPaused -> candidates.minByOrNull { it.triedAt ?: 0 }
                copyFailuresSinceSettled > 0 -> candidates.minByOrNull { it.failedCopies }
                else -> candidates.firstOrNull()
            }
            if (next == null) {
                val dueAt = unread.minOf { it.dueAt(now) }
                return if (dueAt <= now) ReadingResult.Failed(hasRead) else ReadingResult.Waiting(dueAt)
            }
            tried += next.key
            when (read(next, endsAt)) {
                Ending.SETTLED -> {
                    hasRead = true
                    copyFailuresSinceSettled = 0
                    continue
                }
                Ending.OUT_OF_TIME -> return ReadingResult.OutOfTime
                Ending.FAILED -> Unit
                Ending.NOT_COPIED -> copyFailuresSinceSettled++
            }
            // Without the archive, each of thousands of documents would have to time out.
            val isArchiveGone = !isReachable(archiveUri)
            // Or it was not found under its address because the app has renamed it.
            val hasMoved = texts.inReading(next.documentId)?.documentUri != next.documentUri
            if (isArchiveGone || hasMoved) texts.endTryUncounted(next.documentId)
            else texts.noteFailure(next.documentId, currentTimeMillis())
            if (isArchiveGone) return ReadingResult.Failed(hasRead)
            // The connection is too bad, though it answers. Copying takes most of the time and data.
            if (copyFailuresSinceSettled >= FAILURES_IN_A_ROW) return ReadingResult.Failed(hasRead)
        }
    }

    private val UnreadDocument.key get() = documentId to documentUri

    private fun isReachable(archive: Uri): Boolean = try {
        resolver.entryAt(rootOf(archive))
        true
    } catch (error: Exception) {
        Log.w(TAG, "The archive is unavailable: ${error.javaClass.simpleName}")
        false
    }

    private enum class Ending {
        /** It is read, unreadable as far as this run can tell, or gone. */
        SETTLED,

        /** Its pages so far are stored, and the next run goes on with it. */
        OUT_OF_TIME,

        /** The try is not noted as failed yet, because the reason may lie outside the document. */
        FAILED,

        /** The same, and the archive has the PDF, but the app could not copy it completely. */
        NOT_COPIED
    }

    private class NotCopiedException(cause: Throwable) : Exception(cause)

    private suspend fun read(document: UnreadDocument, endsAt: Long): Ending {
        val id = document.documentId
        lastProgressAt = currentTimeMillis()
        try {
            if (!texts.beginTry(id, lastProgressAt) || readPages(document, endsAt)) return Ending.SETTLED
            texts.endTryUncounted(id)
            return Ending.OUT_OF_TIME
        } catch (error: CancellationException) {
            // The connection, the battery or the user has stopped it, unless it got nowhere for too long.
            val now = currentTimeMillis()
            val gotNowhere = wasOutOfTime() && now - lastProgressAt >= PATIENCE_MILLIS
            withContext(NonCancellable) { if (gotNowhere) texts.noteFailure(id, now) else texts.endTryUncounted(id) }
            throw error
        } catch (error: UnreadablePdfException) {
            Log.w(TAG, "A PDF cannot be read: ${error.cause?.javaClass?.simpleName}")
            texts.noteUnreadable(id, currentTimeMillis())
            return Ending.SETTLED
        } catch (error: Throwable) {
            // Also if the memory is not enough for it. Only the type, because a message can contain the
            // name of the document.
            Log.w(TAG, "Could not read a document now: ${(error.cause ?: error).javaClass.simpleName}")
            return if (error is NotCopiedException) Ending.NOT_COPIED else Ending.FAILED
        }
    }

    /** Returns false if the run has used up its time before the last page. */
    private suspend fun readPages(document: UnreadDocument, endsAt: Long): Boolean {
        val id = document.documentId
        val uri = document.documentUri.toUri()
        val version = versionOf(uri)
        // Null, as below, if the document was deleted meanwhile. Before the copy, so that another version
        // of the file is not blamed for the tries of this one.
        val stored = texts.beginReading(id, version) ?: return true
        val copy = File(copies, "document.pdf")
        try {
            try {
                copies.mkdirs()
                copyWhole(uri, version, copy)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                throw NotCopiedException(error)
            }
            texts.noteOpening(id)
            pdfs.open(copy).use { pages ->
                for (number in stored + 1..pages.count) {
                    currentCoroutineContext().ensureActive()
                    if (!texts.storePage(id, number, pages.read(number))) return true
                    lastProgressAt = currentTimeMillis()
                    if (number < pages.count && lastProgressAt >= endsAt) return false
                }
            }
        } finally {
            copy.delete()
        }
        // The copy may be outdated by now, and the document may have been renamed meanwhile.
        val current = texts.inReading(id) ?: return true
        if (!versionOf(current.documentUri.toUri()).canBe(current.version)) {
            throw IOException("The PDF has changed meanwhile")
        }
        texts.finishReading(id, currentTimeMillis())
        return true
    }

    private suspend fun copyWhole(uri: Uri, version: FileVersion, target: File) {
        if ((version.size ?: 0) > freeSpace() - SPACE_TO_LEAVE) throw IOException("The PDF does not fit on the phone")
        copy(uri, target)
        // Not the PDF's fault: it is still arriving at the network drive, or was just changed.
        val isWhole = version.size == null || version.size == target.length()
        if (!isWhole || versionOf(uri) != version) throw IOException("The PDF has changed meanwhile")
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

        /** Android stops a run after 10 minutes, and one that ends by itself can plan the next at once. */
        const val RUN_MILLIS = 8 * 60 * 1000L

        /** A document that brings no page for so long is to blame if the time runs out. */
        const val PATIENCE_MILLIS = 5 * 60 * 1000L

        /** After so many it is no longer likely that the documents are the reason. */
        const val FAILURES_IN_A_ROW = 3

        const val PAUSE_MILLIS = 60 * 60 * 1000L

        /** For the database and everything else on the phone. */
        const val SPACE_TO_LEAVE = 50 * 1024 * 1024L

        /** A run that was replaced can still be busy with a page when the next one starts. */
        val oneAtATime = Mutex()
    }
}
