package com.quint.docscanner.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import androidx.annotation.StringRes
import com.quint.docscanner.R
import com.quint.docscanner.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A copy of a file the user wants to import. Its address is never used again. [originalName] is what others call it. */
class ImportedCopy(val uri: Uri, val originalName: String)

/** Why a file was not taken. */
enum class ImportProblem(@param:StringRes private val text: Int, @param:StringRes private val textForSeveral: Int) {
    NOT_FETCHED(R.string.import_not_fetched, R.string.imports_not_fetched),
    EMPTY(R.string.import_empty, R.string.imports_empty),
    NOT_A_PDF(R.string.import_not_a_pdf, R.string.imports_not_pdfs);

    /** Among many photos, for example, only the first ones are named. */
    fun messageFor(names: List<String>): UiText {
        if (names.size == 1) return UiText(text, names.single())
        val shown = names.take(MAX_NAMES).joinToString()
        val more = names.size - MAX_NAMES
        return UiText(textForSeveral, if (more > 0) UiText(R.string.names_and_more, shown, more.toString()) else shown)
    }

    private companion object {
        const val MAX_NAMES = 3
    }
}

class RefusedImport(val originalName: String, val problem: ImportProblem)

/** What became of the files that were to be imported, each in their order. */
class TakenImports(val copies: List<ImportedCopy>, val refused: List<RefusedImport>) {
    /** Says which were [refused], once for each reason. */
    val problems: List<UiText>
        get() = refused.groupBy({ it.problem }, { it.originalName }).map { (problem, names) -> problem.messageFor(names) }
}

/**
 * Keeps copies of the PDFs that are being imported, because access to the originals can end at any time. They
 * are where Android neither clears them nor takes them to a new phone.
 */
class ImportStore(
    context: Context,
    private val openForWriting: (File) -> FileOutputStream = ::FileOutputStream
) {
    private val directory = File(context.noBackupFilesDir, "imports")
    /** For the images of pages, which only exist while they are recognised. */
    private val pageDirectory = File(context.cacheDir, "import-pages")
    private val contentResolver = context.contentResolver

    /**
     * Copies the PDFs among the files at [sources]. If one cannot be stored, for example because there is no
     * room, this fails and none is taken. The copies stay until [discard], or until [release] and the next
     * [deleteLeftovers].
     */
    suspend fun take(sources: List<Uri>): TakenImports {
        val copies = mutableListOf<ImportedCopy>()
        val refused = mutableListOf<RefusedImport>()
        var isDone = false
        try {
            withContext(Dispatchers.IO) {
                val originals = sources.map(::describe)
                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the folder for imports")
                // Not only once the phone is full.
                if (originals.sumOf { it.size ?: 0 } > directory.usableSpace) throw noRoom()
                originals.forEach { original ->
                    try {
                        copies += copy(original, checkActive = { ensureActive() })
                    } catch (error: RefusedException) {
                        refused += RefusedImport(original.name, error.problem)
                    }
                }
            }
            isDone = true
            return TakenImports(copies, refused)
        } finally {
            // Also if the caller is gone by the time all of them have arrived.
            if (!isDone) copies.forEach { delete(it.uri) }
        }
    }

    /** Runs [read] on files with the [images] of pages of [copy], and deletes them again. */
    suspend fun <T> withPageImages(copy: Uri, images: List<Bitmap>, read: suspend (List<Uri>) -> T): T {
        val files = images.indices.map { File(pageDirectory, "${copy.id}.$it.jpg") }
        try {
            withContext(Dispatchers.IO) {
                if (!pageDirectory.isDirectory && !pageDirectory.mkdirs()) throw IOException("Could not create the folder for pages")
                files.zip(images).forEach { (file, image) ->
                    file.outputStream().use {
                        if (!image.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, it)) throw IOException("Could not write a page")
                    }
                }
            }
            return read(files.map(Uri::fromFile))
        } finally {
            files.forEach { it.delete() }
        }
    }

    suspend fun discard(copy: Uri) = withContext(Dispatchers.IO) { delete(copy) }

    /** Keeps [copy], which Android has kept the address of, from being deleted as a leftover. */
    fun hold(copy: Uri) {
        inUse += copy.id
    }

    /** Leaves [copy] to the next [deleteLeftovers]. */
    fun release(copy: Uri) {
        inUse -= copy.id
    }

    /** Deletes what the app has left behind when it was ended. */
    suspend fun deleteLeftovers() = withContext(Dispatchers.IO) {
        listOf(directory, pageDirectory).flatMap { it.listFiles().orEmpty().asList() }
            // Every name begins with the id of the copy.
            .filterNot { it.name.substringBefore('.') in inUse }
            .forEach { it.delete() }
    }

    private fun delete(copy: Uri) {
        File(directory, copy.id + FINISHED).delete()
        release(copy)
    }

    private class Original(val uri: Uri, val name: String, val size: Long?)

    /** Another app answers, so anything can be missing or wrong. */
    private fun describe(uri: Uri): Original {
        var name: String? = null
        var size: Long? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { i -> i >= 0 }?.let(it::getString)
                    size = it.getColumnIndex(OpenableColumns.SIZE).takeIf { i -> i >= 0 && !it.isNull(i) }?.let(it::getLong)
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not ask for the name of a file: ${error.javaClass.simpleName}")
        }
        return Original(
            uri,
            name = name?.takeIf(String::isNotBlank) ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "PDF" },
            size = size?.takeIf { it > 0 }
        )
    }

    /** The copy gets its final name only once all of it has arrived. Until then it is an unfinished file. */
    private fun copy(original: Original, checkActive: () -> Unit): ImportedCopy {
        val id = UUID.randomUUID().toString()
        val unfinished = File(directory, id + UNFINISHED)
        // Before there is a file, or it could be taken for a leftover.
        inUse += id
        var isDone = false
        try {
            fetch(original, unfinished, checkActive)
            checkContent(original, unfinished)
            val finished = File(directory, id + FINISHED)
            if (!unfinished.renameTo(finished)) throw IOException("Could not name a copy")
            isDone = true
            return ImportedCopy(Uri.fromFile(finished), original.name)
        } finally {
            if (!isDone) {
                unfinished.delete()
                inUse -= id
            }
        }
    }

    /** Only what the other app does wrong is about this one file. A failure to write concerns them all. */
    private fun fetch(original: Original, target: File, checkActive: () -> Unit) {
        // Another app could name a file that only this one may read.
        if (original.uri.scheme != ContentResolver.SCHEME_CONTENT) throw RefusedException(ImportProblem.NOT_FETCHED)
        val output = storing { openForWriting(target) }
        try {
            fetching { contentResolver.openInputStream(original.uri) ?: throw IOException("Nothing was opened") }.use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    checkActive()
                    val count = fetching { input.read(buffer) }
                    if (count < 0) break
                    storing { output.write(buffer, 0, count) }
                }
            }
            storing { output.fd.sync() }
        } finally {
            output.close()
        }
    }

    private fun checkContent(original: Original, copy: File) {
        val length = copy.length()
        if (original.size != null && length < original.size) throw RefusedException(ImportProblem.NOT_FETCHED)
        if (length == 0L) throw RefusedException(ImportProblem.EMPTY)
        // Readers accept something in front of it, within these limits.
        val start = copy.inputStream().use { it.readUpTo(PDF_MARK_WITHIN) }
        if ("%PDF-" !in start) throw RefusedException(ImportProblem.NOT_A_PDF)
        if (original.size == null) {
            // Nothing else shows whether the end is missing.
            val end = copy.inputStream().use {
                it.channel.position((length - PDF_MARK_WITHIN).coerceAtLeast(0))
                it.readUpTo(PDF_MARK_WITHIN)
            }
            if ("%%EOF" !in end) throw RefusedException(ImportProblem.NOT_FETCHED)
        }
    }

    private fun InputStream.readUpTo(limit: Int) = String(readNBytes(limit), Charsets.ISO_8859_1)

    private inline fun <T> fetching(block: () -> T): T = try {
        block()
    } catch (error: Exception) {
        Log.w(TAG, "Could not fetch a file: ${error.javaClass.simpleName}")
        throw RefusedException(ImportProblem.NOT_FETCHED)
    }

    private inline fun <T> storing(block: () -> T): T = try {
        block()
    } catch (error: IOException) {
        val errno = (error.cause as? ErrnoException)?.errno
        throw if (errno == OsConstants.ENOSPC || errno == OsConstants.EDQUOT) noRoom() else error
    }

    private fun noRoom() = ArchiveException(R.string.cause_no_room)

    private class RefusedException(val problem: ImportProblem) : Exception()

    private val Uri.id get() = File(path.orEmpty()).nameWithoutExtension

    private companion object {
        const val TAG = "ImportStore"
        const val UNFINISHED = ".part"
        const val FINISHED = ".pdf"
        const val IMAGE_QUALITY = 95
        const val BUFFER_SIZE = 64 * 1024
        const val PDF_MARK_WITHIN = 1024

        /** The ids of copies that are arriving or belong to an import. Another window of the app may have one too. */
        val inUse: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}
